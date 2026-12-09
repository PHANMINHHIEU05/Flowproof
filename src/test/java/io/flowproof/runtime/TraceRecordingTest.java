package io.flowproof.runtime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class TraceRecordingTest {
    @TempDir Path directory;
    private static final String HEADER = "{\"type\":\"session\",\"version\":1,\"sessionId\":\"test\"}\n";
    private static final String ENTER = """
            {"type":"enter","spanId":1,"traceId":1,"parentId":0,"timeNanos":10,"threadId":1,"threadName":"worker","owner":"app.Service","method":"run","descriptor":"(I[Ljava/lang/String;)V"}
            """;
    private static final String EXIT = """
            {"type":"exit","spanId":1,"traceId":1,"parentId":0,"timeNanos":40,"durationNanos":30,"threadId":1,"threadName":"worker","owner":"app.Service","method":"run","descriptor":"(I[Ljava/lang/String;)V","exception":"java.lang.IllegalStateException"}
            """;
    private static final String SUMMARY = """
            {"type":"summary","attempted":2,"written":2,"dropped":0,"depthSkipped":0,"activeSpans":0,"errors":0}
            """;

    private TraceRecording read(String data) throws Exception {
        Path path = directory.resolve("recording.jsonl");
        Files.writeString(path, data);
        return TraceRecording.read(path);
    }

    @Test void acceptsCompleteRecordingAndPreservesRuntimeIdentity() throws Exception {
        var recording = read(HEADER + ENTER + EXIT + SUMMARY);
        assertTrue(recording.complete(), recording.problems.toString());
        var span = recording.spans.get(1L);
        assertEquals("app.Service.run(int, java.lang.String[])", span.method);
        assertEquals(30L, span.duration);
        assertEquals("java.lang.IllegalStateException", span.exception);
    }

    @Test void refusesToClaimCompletenessForTruncationLossOrInconsistentEvents() throws Exception {
        assertFalse(read(HEADER + ENTER).complete());
        assertFalse(read(HEADER + ENTER + EXIT).complete());
        assertFalse(read(HEADER + ENTER + EXIT + SUMMARY.replace("\"dropped\":0", "\"dropped\":1")).complete());
        assertFalse(read(HEADER + ENTER + EXIT + SUMMARY.replace("\"depthSkipped\":0", "\"depthSkipped\":2")).complete());
        assertFalse(read(HEADER + ENTER + EXIT.replace("\"threadId\":1", "\"threadId\":2") + SUMMARY).complete());
        assertFalse(read(HEADER + ENTER + EXIT + SUMMARY + ENTER).complete());
        assertFalse(read(HEADER + ENTER + ENTER + EXIT + SUMMARY).complete());
        assertFalse(read(HEADER + ENTER.replace("\"parentId\":0", "\"parentId\":99") + EXIT + SUMMARY).complete());
        assertFalse(read(HEADER + "{incomplete").complete());
    }

    @Test void rejectsUnknownProtocolAndInvalidMethodDescriptors() {
        assertThrows(java.io.IOException.class, () -> read(HEADER.replace("\"version\":1", "\"version\":3")));
        assertEquals("app.Outer$Inner.run(int[][], boolean)", MethodIdentity.signature("app.Outer$Inner", "run", "([[IZ)Ljava/lang/String;"));
        assertThrows(IllegalArgumentException.class, () -> MethodIdentity.signature("app.Type", "run", "(V)V"));
        assertThrows(IllegalArgumentException.class, () -> MethodIdentity.signature("app.Type", "run", "()"));
    }
}
