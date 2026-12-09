package io.flowproof.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class RecorderTest {
    @TempDir Path directory;

    @Test void queueOverflowIsCountedAndDrainedAtShutdown() throws Exception {
        Path output = directory.resolve("queue.jsonl");
        var session = new TraceRecorder.Session(AgentOptions.parse("include=sample;output=" + output + ";capacity=1"));
        // Chưa start consumer: queue capacity 1 bảo đảm event thứ hai bị bỏ.
        var frame = session.enter("sample.Type", "run", "()V");
        session.exit(frame, null);
        session.worker.start();
        session.close();
        String json = Files.readString(output);
        assertTrue(json.contains("\"attempted\":2"));
        assertTrue(json.contains("\"written\":1"));
        assertTrue(json.contains("\"dropped\":1"));
    }

    @Test void optionsAndJsonEncodingAreExplicit() {
        assertThrows(IllegalArgumentException.class, () -> AgentOptions.parse("include=sample"));
        assertThrows(IllegalArgumentException.class, () -> AgentOptions.parse("include=sample;output=x;capacity=0"));
        assertThrows(IllegalArgumentException.class, () -> AgentOptions.parse("include=sample;output=x;unknown=1"));
        assertEquals("\"a\\u000a\\\"\\\\\\u0000\"", Json.quote("a\n\"\\\0"));
    }
}
