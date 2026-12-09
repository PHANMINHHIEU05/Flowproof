package io.flowproof.runtime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.logging.*;
import static org.junit.jupiter.api.Assertions.*;

class TraceCommandTest {
    @TempDir Path directory;

    @Test void printsObservedTreeLinksExactOverloadsAndReturnsIncompleteStatus() throws Exception {
        Path source = Files.createDirectories(directory.resolve("project/src/main/java/app"));
        Files.writeString(source.resolve("Service.java"), """
                package app;
                class Service {
                    void run(int value) {}
                    void run(String value) {}
                }
                """);
        Path recording = directory.resolve("trace.jsonl");
        String rows = """
                {"type":"session","version":1,"sessionId":"test"}
                {"type":"enter","spanId":1,"traceId":1,"parentId":0,"timeNanos":0,"threadId":1,"threadName":"test","owner":"app.Service","method":"run","descriptor":"(I)V"}
                {"type":"exit","spanId":1,"traceId":1,"parentId":0,"timeNanos":100,"durationNanos":100,"threadId":1,"owner":"app.Service","method":"run","descriptor":"(I)V","exception":null}
                {"type":"summary","attempted":2,"written":2,"dropped":0,"depthSkipped":0,"activeSpans":0,"errors":0}
                """;
        Files.writeString(recording, rows);
        StringBuilder logs = new StringBuilder();
        Logger logger = Logger.getLogger(TraceCommand.class.getName());
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { logs.append(record.getMessage()).append('\n'); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        boolean parent = logger.getUseParentHandlers();
        logger.addHandler(capture);
        logger.setUseParentHandlers(false);
        try {
            assertEquals(0, TraceCommand.run(new String[]{"trace", recording.toString(), "--project",
                    directory.resolve("project").toString()}));
            assertTrue(logs.toString().contains("COMPLETE within configured same-thread scope"));
            assertTrue(logs.toString().contains("app.Service.run(int)"));
            assertTrue(logs.toString().contains("Service.java:3"));
            assertFalse(logs.toString().contains("Service.java:4"));
            Files.writeString(recording, rows.substring(0, rows.indexOf("{\"type\":\"summary\"")));
            logs.setLength(0);
            assertEquals(3, TraceCommand.run(new String[]{"trace", recording.toString()}));
            assertTrue(logs.toString().contains("INCOMPLETE"));
            assertEquals(1, TraceCommand.run(new String[]{"trace", recording.toString(), "--id", "999"}));
        } finally {
            logger.removeHandler(capture);
            logger.setUseParentHandlers(parent);
        }
    }

    @Test void validatesOptionsBeforeOpeningRecording() {
        assertThrows(IllegalArgumentException.class,
                () -> TraceCommand.run(new String[]{"trace", "missing", "--source-root", "source"}));
        assertThrows(IllegalArgumentException.class,
                () -> TraceCommand.run(new String[]{"trace", "missing", "--id", "-1"}));
        assertThrows(IllegalArgumentException.class,
                () -> TraceCommand.run(new String[]{"trace", "missing", "--id"}));
    }
}
