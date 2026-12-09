package io.flowproof.runtime;

import io.flowproof.analysis.ProjectAnalyzer;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BehaviorRulesTest {
    @TempDir Path directory;

    @Test void distinguishesObservedMissingAndPotentialEvidence() throws Exception {
        Path file = directory.resolve("src/main/java/app/Example.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                package app;
                import org.springframework.scheduling.annotation.Async;
                @org.springframework.transaction.annotation.Transactional
                class Example {
                    @Async void act(boolean enabled) { if (enabled) publish(); }
                    void publish() {}
                }
                """);
        String method = "app.Example.act(boolean)";
        var report = new ProjectAnalyzer().analyzeBehavior(directory, List.of(), List.of(), Set.of(method));
        Path json = directory.resolve("trace.jsonl");
        String rows = """
                {"type":"session","version":2,"sessionId":"test"}
                {"type":"enter","spanId":1,"traceId":1,"parentId":0,"timeNanos":0,"threadId":1,"threadName":"main","owner":"app.Example","method":"act","descriptor":"(Z)V"}
                {"type":"branch","spanId":1,"site":1,"line":5,"taken":true}
                {"type":"exit","spanId":1,"traceId":1,"parentId":0,"timeNanos":10,"durationNanos":10,"threadId":1,"owner":"app.Example","method":"act","descriptor":"(Z)V"}
                """;
        String summary = """
                {"type":"summary","attempted":3,"written":3,"dropped":0,"depthSkipped":0,"activeSpans":0,"errors":0}
                """;
        Files.writeString(json, rows + summary);
        var recording = TraceRecording.read(json);
        var locations = Map.of(method, "Example.java:5", "app.Example.publish()", "Example.java:6");
        var evidence = BehaviorRules.evaluate(recording, List.copyOf(recording.spans.values()), report, locations);
        assertTrue(evidence.stream().anyMatch(e -> e.status() == BehaviorRules.Status.NOT_EXECUTED && e.rule().equals("BRANCH_ARM")));
        assertTrue(evidence.stream().anyMatch(e -> e.status() == BehaviorRules.Status.NOT_OBSERVED && e.detail().contains("publish")));
        assertEquals(2, evidence.stream().filter(e -> e.status() == BehaviorRules.Status.POTENTIAL && e.source() != null).count());
        Files.writeString(json, rows);
        var partial = TraceRecording.read(json);
        assertTrue(BehaviorRules.evaluate(partial, List.copyOf(partial.spans.values()), report, locations)
                .stream().noneMatch(e -> e.status() == BehaviorRules.Status.NOT_EXECUTED));
        Files.writeString(json, rows.replace("\"site\":1", "\"site\":0") + summary);
        assertFalse(TraceRecording.read(json).complete());
    }
}
