package io.flowproof.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.tools.ToolProvider;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class AgentIntegrationIT {
    @TempDir Path directory;

    @Test void packagedAgentPreservesBehaviorAndCapturesThreadsOverloadsRecursionAndException() throws Exception {
        Path classes = compile();
        String baseline = execute(classes, null);
        Path recording = directory.resolve("trace.jsonl");
        String observed = execute(classes, "include=sample;output=" + recording);
        assertEquals(baseline, observed);
        assertTrue(observed.contains("APPLICATION_OK"));
        String json = Files.readString(recording);
        assertTrue(json.contains("\"type\":\"enter\""));
        assertTrue(json.contains("\"type\":\"exit\""));
        assertTrue(json.contains("\"descriptor\":\"(II)I\""));
        assertTrue(json.contains("\"descriptor\":\"(Ljava/lang/String;)Ljava/lang/String;\""));
        assertTrue(json.contains("\"exception\":\"java.lang.IllegalStateException\""));
        assertFalse(json.contains("expected"));
        assertTrue(json.contains("worker-one"));
        assertTrue(json.contains("worker-two"));
        assertTrue(json.contains("\"dropped\":0"));
        assertTrue(json.contains("\"activeSpans\":0"));
        assertTrue(json.contains("\"errors\":0"));
        assertFalse(Files.readString(directory.resolve("stderr.txt")).contains("Cannot instrument"));
    }

    @Test void recordsActualConditionalJumpsAndRetainsApplicationBehavior() throws Exception {
        Path classes = compile();
        Path recording = directory.resolve("branches.jsonl");
        assertEquals(execute(classes, null), execute(classes, "include=sample;branches=true;output=" + recording));
        var rows = Files.readAllLines(recording);
        assertTrue(rows.get(0).contains("\"version\":2"));
        var decisions = rows.stream().filter(row -> row.contains("\"type\":\"branch\"")
                && row.contains("\"line\":22,")).collect(java.util.stream.Collectors.toList());
        assertEquals(4, decisions.size());
        assertEquals(3, decisions.stream().filter(row -> row.contains("\"taken\":true")).count());
        assertTrue(rows.get(rows.size() - 1).contains("\"errors\":0"));
    }

    @Test void eventBudgetAndDepthLimitMakeLossVisible() throws Exception {
        Path classes = compile();
        Path recording = directory.resolve("limited.jsonl");
        assertTrue(execute(classes, "include=sample;output=" + recording + ";maxEvents=3;maxDepth=2")
                .contains("APPLICATION_OK"));
        String json = Files.readString(recording);
        assertFalse(json.contains("\"dropped\":0"));
        assertFalse(json.contains("\"depthSkipped\":0"));
        assertTrue(json.contains("\"type\":\"summary\""));
    }

    @Test void invalidConfigurationAndExistingOutputDoNotBreakApplication() throws Exception {
        Path classes = compile();
        assertTrue(execute(classes, "include=java;output=" + directory.resolve("bad.jsonl")).contains("APPLICATION_OK"));
        Path existing = directory.resolve("existing.jsonl");
        Files.writeString(existing, "KEEP");
        assertTrue(execute(classes, "include=sample;output=" + existing).contains("APPLICATION_OK"));
        assertEquals("KEEP", Files.readString(existing));
    }

    private Path compile() throws Exception {
        Path classes = Files.createDirectories(directory.resolve("classes"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "--release", "11", "-d", classes.toString(),
                "src/test/resources/sample-project/src/main/java/sample/Scenario.java"));
        return classes;
    }

    private String execute(Path classes, String options) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (options != null) command.add("-javaagent:" + Path.of("target/flowproof-agent.jar").toAbsolutePath() + "=" + options);
        command.addAll(List.of("-cp", classes.toString(), "sample.Scenario"));
        Path stdout = directory.resolve("stdout.txt");
        Process process = new ProcessBuilder(command).redirectOutput(stdout.toFile())
                .redirectError(directory.resolve("stderr.txt").toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) { process.destroyForcibly(); fail("JVM timeout"); }
        assertEquals(0, process.exitValue(), Files.readString(directory.resolve("stderr.txt")));
        return Files.readString(stdout);
    }
}
