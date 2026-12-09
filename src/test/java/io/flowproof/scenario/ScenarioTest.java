package io.flowproof.scenario;

import io.flowproof.runtime.TraceRecording;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ScenarioTest {
    @TempDir Path directory;

    @Test void loadsRelativeDataAndRejectsAmbiguousCaseIds() throws Exception {
        Path definition = directory.resolve("scenario.json");
        Files.writeString(directory.resolve("input.txt"), "3");
        String data = Files.readString(Path.of("demo/scenarios/recursive.json")).replace("depth.txt","input.txt");
        Files.writeString(definition, data);
        assertEquals("3", HttpScenario.load(definition).cases().getFirst().body());
        Files.writeString(definition, data.replace("dependency-down","depth-three"));
        assertThrows(IllegalArgumentException.class, () -> HttpScenario.load(definition));
    }

    @Test void selectsCaseByThreadReportsFailuresAndRejectsPartialEvidence() throws Exception {
        String data = """
                {"type":"session","version":1,"sessionId":"test","include":"sample"}
                {"type":"enter","spanId":9,"traceId":9,"parentId":0,"timeNanos":0,"threadId":7,"threadName":"flowproof-case-one","owner":"sample.Handler","method":"run","descriptor":"()V"}
                {"type":"exit","spanId":9,"traceId":9,"parentId":0,"timeNanos":1,"durationNanos":1,"threadId":7,"owner":"sample.Handler","method":"run","descriptor":"()V"}
                """;
        String end = """
                {"type":"summary","attempted":2,"written":2,"dropped":0,"depthSkipped":0,"activeSpans":0,"errors":0}
                """;
        var model = new HttpScenario("test","sample.Handler","sample",".","GET","/",1,1,List.of(
                new HttpScenario.Case("one","",null,200,"ok",Map.of("sample.Handler.run()",1L))));
        Path trace = directory.resolve("trace.jsonl");
        Files.writeString(trace,data + end);
        var recording = TraceRecording.read(trace);
        var ok = Map.of("one",new ScenarioRunner.Response(200,"ok",null));
        Path baseline = Files.createDirectory(directory.resolve("before"));
        assertEquals(0, ScenarioRunner.evaluate(model,ok,recording,baseline,null));
        assertTrue(Files.readString(baseline.resolve("report.txt")).contains("TRACE one id=9"));
        var bad = Map.of("one",new ScenarioRunner.Response(500,"oops",null));
        assertEquals(1, ScenarioRunner.evaluate(model,bad,recording,Files.createDirectory(directory.resolve("bad")),baseline));
        Files.writeString(trace,data);
        assertEquals(3, ScenarioRunner.evaluate(model,ok,TraceRecording.read(trace),
                Files.createDirectory(directory.resolve("partial")),null));
    }
}
