package io.flowproof.agent;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

public final class TraceRecorder {
    private static volatile Session session;

    private TraceRecorder() {}

    public static void start(AgentOptions options) throws IOException {
        if (session != null) throw new IllegalStateException("Recorder already started");
        Session created = new Session(options);
        session = created;
        created.worker.start();
        Runtime.getRuntime().addShutdownHook(new Thread(created::close, "flowproof-shutdown"));
    }

    // Advice suppresses telemetry failures; application exceptions and return values pass through unchanged.
    public static Frame enter(String owner, String method, String descriptor) {
        Session current = session;
        return current == null ? null : current.enter(owner, method, descriptor);
    }

    public static void exit(Frame frame, Throwable thrown) {
        Session current = session;
        if (current != null) current.exit(frame, thrown);
    }

    public static void branch(int site, int line, boolean taken) {
        try {
            Session current = session;
            if (current != null) current.branch(site, line, taken);
        } catch (Throwable telemetryFailure) {
            transformationError();
        }
    }

    public static void transformationError() {
        Session current = session;
        if (current != null) current.transformationError();
    }

    public static final class Frame {
        final long id, trace, parent, start;
        final String owner, method, descriptor;
        Frame caller;
        final int depth;
        Frame(long id, long trace, Frame caller, long start, String owner, String method, String descriptor) {
            this.id = id; this.trace = trace; this.caller = caller; this.parent = caller == null ? 0 : caller.id;
            this.depth = caller == null ? 1 : caller.depth + 1; this.start = start;
            this.owner = owner; this.method = method; this.descriptor = descriptor;
        }
    }

    private static final class Event {
        final String type, threadName, exception;
        final Frame frame;
        final long time, threadId, duration;
        Event(String type, Frame frame, long time, long duration, Throwable thrown) {
            this.type = type; this.frame = frame; this.time = time; this.duration = duration;
            this.threadId = Thread.currentThread().getId();
            String name = Thread.currentThread().getName();
            this.threadName = name.substring(0, Math.min(name.length(), 256));
            this.exception = thrown == null ? null : thrown.getClass().getName();
        }
        int site, line;
        boolean taken;

        String json() {
            if (site > 0) return "{\"type\":\"branch\",\"spanId\":" + frame.id + ",\"site\":" + site
                    + ",\"line\":" + line + ",\"taken\":" + taken + "}";
            return "{\"type\":" + Json.quote(type) + ",\"spanId\":" + frame.id + ",\"traceId\":" + frame.trace
                    + ",\"parentId\":" + frame.parent + ",\"timeNanos\":" + time + ",\"durationNanos\":" + duration
                    + ",\"threadId\":" + threadId + ",\"threadName\":" + Json.quote(threadName)
                    + ",\"owner\":" + Json.quote(frame.owner) + ",\"method\":" + Json.quote(frame.method)
                    + ",\"descriptor\":" + Json.quote(frame.descriptor) + ",\"exception\":" + Json.quote(exception) + "}";
        }
    }

    static final class Session {
        private final AgentOptions options;
        private final ArrayBlockingQueue<Event> queue;
        private final BufferedWriter output;
        private final ThreadLocal<Frame> top = new ThreadLocal<>();
        private final ThreadLocal<Integer> skipped = new ThreadLocal<>();
        private final long origin = System.nanoTime();
        final Thread worker;
        private volatile boolean accepting = true;
        private long nextId, attempted, dropped, depthSkipped, active, errors;
        private long written;

        Session(AgentOptions options) throws IOException {
            this.options = options;
            queue = new ArrayBlockingQueue<>(options.capacity);
            // CREATE_NEW giữ trace cũ nguyên vẹn khi người dùng vô tình dùng lại đường dẫn.
            output = Files.newBufferedWriter(options.output, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            output.write("{\"type\":\"session\",\"version\":" + (options.branches ? 2 : 1) + ",\"sessionId\":" + Json.quote(UUID.randomUUID().toString())
                    + ",\"startedAtMillis\":" + System.currentTimeMillis() + ",\"include\":" + Json.quote(options.include)
                    + ",\"context\":\"same-thread\"}\n");
            output.flush();
            worker = new Thread(this::writeLoop, "flowproof-writer");
            worker.setDaemon(true);
        }

        synchronized Frame enter(String owner, String method, String descriptor) {
            if (!accepting) return null;
            Frame parent = top.get();
            if (parent != null && parent.depth >= options.maxDepth) {
                depthSkipped++;
                if (options.branches) skipped.set(skipped.get() == null ? 1 : skipped.get() + 1);
                return null;
            }
            long id = ++nextId;
            Frame frame = new Frame(id, parent == null ? id : parent.trace, parent,
                    System.nanoTime() - origin, owner, method, descriptor);
            top.set(frame);
            active++;
            offer(new Event("enter", frame, frame.start, 0, null));
            return frame;
        }

        synchronized void branch(int site, int line, boolean taken) {
            if (!accepting || skipped.get() != null) return;
            Frame frame = top.get();
            if (frame == null) return;
            Event event = new Event("branch", frame, 0, 0, null);
            event.site = site;
            event.line = line;
            event.taken = taken;
            offer(event);
        }

        synchronized void exit(Frame frame, Throwable thrown) {
            if (frame == null) {
                Integer count = skipped.get();
                if (count != null && count > 1) skipped.set(count - 1);
                else skipped.remove();
                return;
            }
            if (top.get() != frame) { errors++; return; }
            if (frame.caller == null) top.remove();
            else top.set(frame.caller);
            // Event trong queue giữ frame cho tới khi ghi xong; cắt liên kết tới tổ tiên.
            frame.caller = null;
            active--;
            if (!accepting) return;
            long time = System.nanoTime() - origin;
            offer(new Event("exit", frame, time, time - frame.start, thrown));
        }

        private void offer(Event event) {
            attempted++;
            // offer không chờ disk I/O. Mọi event bị bỏ đều được đếm trong summary.
            if (attempted > options.maxEvents || !queue.offer(event)) dropped++;
        }

        synchronized void transformationError() { errors++; }

        private void writeLoop() {
            try (BufferedWriter writer = output) {
                while (accepting || !queue.isEmpty()) {
                    Event event = queue.poll(100, TimeUnit.MILLISECONDS);
                    if (event != null) { writer.write(event.json()); writer.newLine(); written++; }
                    if (event == null || queue.isEmpty()) writer.flush();
                }
                synchronized (this) {
                    writer.write("{\"type\":\"summary\",\"attempted\":" + attempted + ",\"written\":" + written
                            + ",\"dropped\":" + dropped + ",\"depthSkipped\":" + depthSkipped + ",\"activeSpans\":" + active
                            + ",\"errors\":" + errors + "}\n");
                }
            } catch (IOException | InterruptedException failure) {
                accepting = false;
                Logger.getLogger(TraceRecorder.class.getName()).severe("Trace writer failed: " + failure);
                // Không có summary hợp lệ => CLI đánh dấu recording incomplete.
            }
        }

        void close() {
            synchronized (this) { accepting = false; }
            try { worker.join(5000); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            if (worker.isAlive()) Logger.getLogger(TraceRecorder.class.getName()).warning("Trace drain timeout; recording may be incomplete");
        }
    }
}
