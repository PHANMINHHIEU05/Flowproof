package io.flowproof.scenario;

import io.flowproof.change.BehaviorSnapshot;
import io.flowproof.runtime.TraceRecording;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;

public final class ScenarioRunner {
    public static final String USAGE = "scenario <plan|verify> <scenario.json> [--agent <jar>] [--out <parent>] [--baseline <previous-run>]";
    private static final Logger LOG = Logger.getLogger(ScenarioRunner.class.getName());
    record Response(int status, String body, String error) {}

    public static int run(String[] args) throws IOException {
        if (args.length < 3 || (args.length - 3) % 2 != 0 || !Set.of("plan","verify").contains(args[1]))
            throw new IllegalArgumentException(USAGE);
        var opts = new HashMap<String,String>();
        for (int i = 3; i < args.length; i += 2)
            if (!Set.of("--agent","--out","--baseline").contains(args[i]) || opts.putIfAbsent(args[i],args[i+1]) != null)
                throw new IllegalArgumentException(USAGE);
        Path file = Path.of(args[2]).toAbsolutePath();
        var model = HttpScenario.load(file);
        if (args[1].equals("plan")) {
            if (!opts.isEmpty()) throw new IllegalArgumentException("plan takes only a scenario file");
            for (var c : model.cases()) LOG.info("EXPECTED " + c.id() + " | " + model.method() + " " + model.path()
                    + " -> HTTP " + c.expectedStatus() + " body=" + c.expectedBody() + " methods=" + c.expectedMethods());
            return 0;
        }
        Path agent = Path.of(opts.getOrDefault("--agent","agent/target/flowproof-agent.jar")).toRealPath();
        Path classes = file.resolveSibling(model.classpath()).toRealPath();
        Path baseline = opts.containsKey("--baseline") ? Path.of(opts.get("--baseline")).toRealPath() : null;
        Path parent = Files.createDirectories(Path.of(opts.getOrDefault("--out","target/scenario-runs")).toAbsolutePath());
        Path run = Files.createTempDirectory(parent, "run-");
        LOG.info("Scenario " + model.name() + " | artifacts=" + run);
        Path trace = run.resolve("trace.jsonl"), ready = run.resolve("port");
        if (trace.toString().contains(";")) throw new IllegalArgumentException("Agent output path contains ';'");
        Process host = new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-javaagent:" + agent + "=include=" + model.include() + ";branches=true;output=" + trace,
                "-cp", classes + File.pathSeparator + System.getProperty("java.class.path"), ScenarioHost.class.getName(),
                model.handler(), ready.toString(), String.valueOf(model.concurrency()))
                .redirectErrorStream(true).redirectOutput(run.resolve("host.log").toFile()).start();
        try {
            Map<String,Response> responses;
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(model.timeoutSeconds());
                while (!Files.exists(ready)) {
                    if (!host.isAlive() || System.nanoTime() >= deadline)
                        throw new IOException("Handler did not start; see " + run.resolve("host.log"));
                    Thread.sleep(25);
                }
                URI uri = URI.create("http://127.0.0.1:" + Files.readString(ready) + model.path());
                responses = requestAll(model, uri);
            } finally {
                host.getOutputStream().close();
            }
            if (!host.waitFor(10, TimeUnit.SECONDS) || host.exitValue() != 0)
                throw new IOException("Handler did not exit cleanly; see " + run.resolve("host.log"));
            return evaluate(model, responses, TraceRecording.read(trace), run, baseline);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Scenario interrupted", interrupted);
        } finally {
            if (host.isAlive()) host.destroyForcibly();
        }
    }

    private static Map<String,Response> requestAll(HttpScenario model, URI uri) throws InterruptedException, IOException {
        Duration timeout = Duration.ofSeconds(model.timeoutSeconds());
        try (var client = HttpClient.newBuilder().connectTimeout(timeout).version(HttpClient.Version.HTTP_1_1).build();
             var pool = Executors.newFixedThreadPool(model.concurrency())) {
            var tasks = new LinkedHashMap<String,Future<Response>>();
            for (var c : model.cases()) tasks.put(c.id(), pool.submit(() -> {
                var request = HttpRequest.newBuilder(uri).timeout(timeout).header("X-FlowProof-Case",c.id())
                        .header("Content-Type","application/json").method(model.method(),
                                HttpRequest.BodyPublishers.ofString(c.body())).build();
                var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
                try {
                    // Chặn cả trường hợp server trả header nhưng giữ body chưa hoàn tất.
                    var response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                    return new Response(response.statusCode(), response.body(), null);
                } catch (TimeoutException | ExecutionException failure) {
                    pending.cancel(true);
                    return new Response(0, null, failure.toString());
                }
            }));
            var results = new LinkedHashMap<String,Response>();
            for (var task : tasks.entrySet()) {
                try { results.put(task.getKey(),task.getValue().get()); }
                catch (ExecutionException failure) { throw new IOException("Request failed", failure.getCause()); }
            }
            return results;
        }
    }

    static int evaluate(HttpScenario model, Map<String,Response> responses, TraceRecording recording,
                                Path run, Path baseline) throws IOException {
        boolean complete = recording.complete(), success = true;
        var report = new StringBuilder("Session ").append(recording.sessionId).append('\n');
        var cards = new ArrayList<Map<String,Object>>();
        for (var problem : recording.problems) report.append("INCOMPLETE ").append(problem).append('\n');
        for (var c : model.cases()) {
            Response r = responses.get(c.id());
            boolean matched = r.error == null && r.status == c.expectedStatus() && c.expectedBody().equals(r.body);
            success &= matched;
            var card = new LinkedHashMap<String,Object>();
            cards.add(card);
            card.put("id", c.id());
            card.put("response", r);
            card.put("expectedStatus", c.expectedStatus());
            card.put("expectedBody", c.expectedBody());
            card.put("expectedMethods", c.expectedMethods());
            card.put("status", matched ? "UNKNOWN" : "FAIL");
            report.append(matched ? "PASS " : "FAIL ").append(c.id()).append(" HTTP expected=")
                    .append(c.expectedStatus()).append('/').append(c.expectedBody()).append(" actual=")
                    .append(r.status).append('/').append(r.error == null ? r.body : r.error).append('\n');
            var roots = recording.spans.values().stream().filter(s -> s.parent == 0
                    && s.threadName.equals("flowproof-case-" + c.id())).toList();
            if (roots.size() != 1) {
                report.append("UNKNOWN ").append(c.id()).append(" | matching roots=").append(roots.size()).append('\n');
                complete = false;
                continue;
            }
            var snapshot = BehaviorSnapshot.capture(recording, roots.getFirst().id, model.name() + "/" + c.id());
            card.put("trace", Long.toString(snapshot.trace()));
            card.put("counts", snapshot.counts());
            boolean methodsMatch = true;
            String name = c.id() + ".snapshot.json";
            snapshot.save(run.resolve(name));
            report.append("TRACE ").append(c.id()).append(" id=").append(snapshot.trace()).append('\n');
            for (var expected : c.expectedMethods().entrySet()) {
                long actual = snapshot.counts().getOrDefault("METHOD " + expected.getKey(), 0L);
                boolean match = actual == expected.getValue();
                success &= match;
                methodsMatch &= match;
                report.append(!recording.complete() ? "UNKNOWN " : match ? "PASS " : "FAIL ").append(expected.getKey())
                        .append(" expected=").append(expected.getValue()).append(" observed=").append(actual).append('\n');
            }
            card.put("status", !matched ? "FAIL" : !recording.complete() ? "UNKNOWN" : methodsMatch ? "PASS" : "FAIL");
            if (baseline != null) {
                var previous = BehaviorSnapshot.load(baseline.resolve(name));
                complete &= previous.complete();
                report.append(BehaviorSnapshot.compare(previous, snapshot)).append('\n');
            }
        }
        Files.writeString(run.resolve("report.txt"),report);
        ScenarioPage.write(run, model, recording, cards);
        LOG.info(report.toString() + "Báo cáo trực quan: " + run.resolve("report.html"));
        return !complete ? 3 : success ? 0 : 1;
    }
}
