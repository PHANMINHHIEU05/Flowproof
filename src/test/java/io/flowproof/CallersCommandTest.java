package io.flowproof;

import io.flowproof.analysis.CallerExplorer;
import io.flowproof.analysis.ProjectAnalyzer;
import io.flowproof.cli.QueryOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;
import java.util.logging.*;
import static org.junit.jupiter.api.Assertions.*;

class CallersCommandTest {
    @TempDir Path root;

    private void createProject() throws Exception {
        Path source = Files.createDirectories(root.resolve("src/main/java/example"));
        Files.writeString(source.resolve("Sample.java"), """
                package example;
                import org.springframework.web.bind.annotation.*;
                interface Sender { void send(String value); void send(int value); }
                class SenderImpl implements Sender {
                    public void send(String value) {}
                    public void send(int value) {}
                }
                class Service {
                    Sender sender;
                    void create() { sender.send("ok"); sender.send(1); Unknown.send("unknown"); loop(); }
                    void loop() { create(); }
                    void stringsOnly() { sender.send("repeat"); sender.send("repeat"); }
                    void numbersOnly() { sender.send(2); }
                    void unrelated() { OtherSender.send("other"); }
                }
                class OtherSender { static void send(String value) {} }
                @RestController class Controller {
                    Service service;
                    @PostMapping("/create") public void create() { String.valueOf(1); service.create(); }
                }
                """);
    }

    @Test void resolvesExactOverloadAndRetainsDistinctSitesWhileWalkingBackToEndpoint() throws Exception {
        createProject();
        var report = new ProjectAnalyzer().analyzeCallers(root, List.of(), List.of(),
                "example.SenderImpl.send(java.lang.String)", 4);
        var explorer = new CallerExplorer(report);
        String tree = explorer.tree(explorer.select("example.SenderImpl.send(java.lang.String)").getFirst(), 4);
        assertTrue(tree.contains("example.Service.create()"));
        assertTrue(tree.contains("example.Service.stringsOnly()"));
        assertTrue(tree.contains("[via interface: example.Sender.send(java.lang.String); potential dispatch]"));
        assertTrue(tree.contains("[endpoint: POST /create]"));
        assertTrue(tree.contains("[cycle]"));
        assertFalse(tree.contains("numbersOnly"));
        assertFalse(tree.contains("unrelated"));
        assertEquals(2, report.calls.stream().filter(c -> c.caller().equals("example.Service.stringsOnly()")).count());
        assertTrue(report.calls.stream().anyMatch(c -> !c.resolved() && c.reason() != null));

        var direct = new ProjectAnalyzer().analyzeCallers(root, List.of(), List.of(), "OtherSender.send", 1);
        var directExplorer = new CallerExplorer(direct);
        String directTree = directExplorer.tree(directExplorer.select("OtherSender.send").getFirst(), 1);
        assertTrue(directTree.contains("example.Service.unrelated()"));
        assertFalse(directTree.contains("potential dispatch"));
        assertFalse(directTree.contains("example.Service.create()"));
    }

    @Test void cliReturnsCandidatesForAmbiguityAndUsesExactSignatureForQuery() throws Exception {
        createProject();
        var logs = new StringBuilder();
        Logger logger = Logger.getLogger(Main.class.getName());
        boolean parentHandlers = logger.getUseParentHandlers();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { logs.append(record.getMessage()).append('\n'); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        logger.setUseParentHandlers(false);
        logger.addHandler(capture);
        try {
            assertEquals(2, Main.run(new String[]{"callers", root.toString(), "SenderImpl.send"}));
            assertTrue(logs.toString().contains("example.SenderImpl.send(java.lang.String)"));
            assertTrue(logs.toString().contains("example.SenderImpl.send(int)"));
            logs.setLength(0);
            assertEquals(0, Main.run(new String[]{"callers", root.toString(),
                    "example.SenderImpl.send(java.lang.String)", "--depth", "3"}));
            assertTrue(logs.toString().contains("[endpoint: POST /create]"));
            assertTrue(logs.toString().contains("Kết quả có thể thiếu caller."));
            assertEquals(1, Main.run(new String[]{"callers", root.toString(), "Missing.nope"}));
            logs.setLength(0);
            assertEquals(0, Main.run(new String[]{"flow", root.toString(), "POST /create", "--package", "example"}));
            assertTrue(logs.toString().contains("Controller.create()"));
            assertFalse(logs.toString().contains("example.Controller.create()"));
            assertFalse(logs.toString().contains("String.valueOf"));
            assertTrue(logs.toString().contains("[ẩn 1 lời gọi ngoài package tại cấp này]"));
            assertTrue(logs.toString().contains("unresolved: Unknown.send"));
        } finally {
            logger.removeHandler(capture);
            logger.setUseParentHandlers(parentHandlers);
        }
    }

    @Test void rejectsMissingTargetsInvalidDepthAndEndpointFilters() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> QueryOptions.parse(new String[]{"callers", root.toString()}));
        assertThrows(IllegalArgumentException.class,
                () -> QueryOptions.parse(new String[]{"callers", root.toString(), "send", "--depth", "11"}));
        assertThrows(IllegalArgumentException.class,
                () -> QueryOptions.parse(new String[]{"callers", root.toString(), "send", "--filter", "foo"}));
        assertThrows(IllegalArgumentException.class,
                () -> QueryOptions.parse(new String[]{"flow", root.toString(), "POST /create", "--package", "vn.alert.*"}));
        assertThrows(IllegalArgumentException.class,
                () -> QueryOptions.parse(new String[]{"endpoints", root.toString(), "--package", "example"}));
        assertEquals("vn.alert", QueryOptions.parse(new String[]{"callers", root.toString(), "send",
                "--package", "vn.alert"}).packagePrefix());
    }
}
