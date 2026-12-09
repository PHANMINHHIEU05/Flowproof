package io.flowproof.runtime;

import com.fasterxml.jackson.core.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Đọc tuần tự JSONL và kiểm tra bằng chứng trước khi cho phép ghi nhãn complete. */
public final class TraceRecording {
    public record BranchSite(int ordinal, int line) {}
    public static final class Span {
        public final long id, trace, parent, threadId, start;
        public final String threadName, method;
        public final Map<BranchSite, long[]> branches = new LinkedHashMap<>();
        public Long duration;
        public String exception;
        Span(Map<String, String> row) throws IOException {
            id = number(row, "spanId"); trace = number(row, "traceId"); parent = number(row, "parentId");
            threadId = number(row, "threadId"); start = number(row, "timeNanos");
            threadName = required(row, "threadName");
            method = MethodIdentity.signature(required(row, "owner"), required(row, "method"), required(row, "descriptor"));
            if (id < 1 || trace < 1 || parent < 0 || threadId < 1 || start < 0 || (parent == 0 && trace != id))
                throw new IOException("Invalid span metadata");
        }
    }

    public final Map<Long, Span> spans = new LinkedHashMap<>();
    public final List<String> problems = new ArrayList<>();
    public String sessionId;
    public String includedPackage;
    public boolean branchProbes;
    private int distinctSpanSites;
    private boolean summary;
    private long events;

    public boolean complete() { return summary && problems.isEmpty(); }

    public static TraceRecording read(Path path) throws IOException {
        var recording = new TraceRecording();
        var factory = new JsonFactory().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        try (var reader = Files.newBufferedReader(path)) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.length() > 65536) { recording.problems.add("Line too large: " + lineNumber); break; }
                try {
                    Map<String, String> row = row(factory, line);
                    recording.accept(row);
                } catch (IOException | IllegalArgumentException failure) {
                    recording.problems.add("Line " + lineNumber + ": " + failure.getMessage());
                    break;
                }
            }
        }
        if (recording.sessionId == null) throw new IOException("Missing session header");
        if (!recording.summary) recording.problems.add("Missing final summary (running, truncated or unclean shutdown)");
        for (Span span : recording.spans.values()) {
            if (span.duration == null) recording.problems.add("Missing exit for span " + span.id);
            Span parent = recording.spans.get(span.parent);
            if (span.parent != 0 && (parent == null || parent.trace != span.trace || parent.threadId != span.threadId
                    || parent.id >= span.id || parent.start > span.start
                    || parent.duration != null && span.duration != null
                    && parent.start + parent.duration < span.start + span.duration)) {
                recording.problems.add("Missing/inconsistent parent for span " + span.id);
            }
        }
        return recording;
    }

    private void accept(Map<String, String> row) throws IOException {
        String type = required(row, "type");
        if (sessionId == null) {
            long version = number(row, "version");
            branchProbes = version == 2;
            if (!type.equals("session") || version != 1 && !branchProbes) throw new IOException("Unsupported trace format");
            includedPackage = row.get("include");
            sessionId = required(row, "sessionId");
            return;
        }
        if (summary) throw new IOException("Data after summary");
        switch (type) {
            case "enter" -> {
                if (spans.size() >= 100_000) throw new IOException("Reader limit: 100000 spans; narrow recording scope");
                Span span = new Span(row);
                if (spans.putIfAbsent(span.id, span) != null) throw new IOException("Duplicate span " + span.id);
                events++;
            }
            case "branch" -> {
                Span span = spans.get(number(row, "spanId"));
                long site = number(row, "site"), line = number(row, "line");
                String taken = required(row, "taken");
                if (!branchProbes || span == null || span.duration != null || site < 1 || site > 65535
                        || line < -1 || line > 65535 || !(taken.equals("true") || taken.equals("false")))
                    throw new IOException("Invalid branch event");
                var key = new BranchSite((int) site, (int) line);
                if (!span.branches.containsKey(key) && ++distinctSpanSites > 500_000)
                    throw new IOException("Reader limit: branch sites per recording");
                span.branches.computeIfAbsent(key, ignored -> new long[2])[Boolean.parseBoolean(taken) ? 1 : 0]++;
                events++;
            }
            case "exit" -> {
                long id = number(row, "spanId");
                Span span = spans.get(id);
                if (span == null) { problems.add("Exit without entry: " + id); events++; return; }
                String method = MethodIdentity.signature(required(row, "owner"), required(row, "method"), required(row, "descriptor"));
                long duration = number(row, "durationNanos");
                if (span.duration != null || span.trace != number(row, "traceId") || span.parent != number(row, "parentId")
                        || span.threadId != number(row, "threadId") || !span.method.equals(method)
                        || duration < 0 || number(row, "timeNanos") - span.start != duration) {
                    throw new IOException("Inconsistent exit: " + id);
                }
                span.duration = duration;
                span.exception = row.get("exception");
                events++;
            }
            case "summary" -> {
                summary = true;
                long written = number(row, "written");
                long dropped = number(row, "dropped");
                if (written != events || number(row, "attempted") != written + dropped) problems.add("Event counts mismatch");
                for (String metric : List.of("dropped", "depthSkipped", "activeSpans", "errors")) {
                    long value = number(row, metric);
                    if (value != 0) problems.add(metric + "=" + value);
                }
            }
            default -> throw new IOException("Unknown event type: " + type);
        }
    }

    private static Map<String, String> row(JsonFactory factory, String line) throws IOException {
        try (JsonParser parser = factory.createParser(line)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) throw new IOException("Expected JSON object");
            Map<String, String> row = new HashMap<>();
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (parser.currentToken() != JsonToken.FIELD_NAME) throw new IOException("Expected field");
                String key = parser.currentName();
                JsonToken value = parser.nextToken();
                if (value == null || !value.isScalarValue()) throw new IOException("Expected scalar value");
                row.put(key, value == JsonToken.VALUE_NULL ? null : parser.getValueAsString());
            }
            if (parser.nextToken() != null) throw new IOException("Trailing JSON");
            return row;
        }
    }

    private static String required(Map<String, String> row, String key) throws IOException {
        String value = row.get(key);
        if (value == null) throw new IOException("Missing field: " + key);
        return value;
    }

    private static long number(Map<String, String> row, String key) throws IOException {
        try { return Long.parseLong(required(row, key)); }
        catch (NumberFormatException failure) { throw new IOException("Invalid number: " + key); }
    }
}
