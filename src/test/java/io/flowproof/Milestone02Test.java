package io.flowproof;

import io.flowproof.analysis.*;
import io.flowproof.cli.QueryOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;
import java.util.logging.*;

import static org.junit.jupiter.api.Assertions.*;

class Milestone02Test {
    @TempDir Path root;

    private void fixture() throws Exception {
        Path source = Files.createDirectories(root.resolve("src/main/java/app"));
        Files.writeString(source.resolve("App.java"), """
                package app;
                import org.springframework.web.bind.annotation.*;
                @RestController class Controller {
                    Service service;
                    @PostMapping("/create") public String create(boolean blocked) { return service.create(blocked); }
                }
                class Service {
                    Store store;
                    String create(boolean blocked) {
                        if (blocked) return null;
                        return store.save();
                    }
                    String create(int count) { return "number"; }
                }
                interface Store { String save(); }
                class StoreImpl implements Store {
                    public String save() { MissingLibrary.send(); return "ok"; }
                }
                """);
    }

    @Test void followsMethodOverloadForwardAndBackThroughInterface() throws Exception {
        fixture();
        var analyzer = new ProjectAnalyzer();
        var report = analyzer.analyzeFlow(root, List.of(), List.of(), "app.Service.create(boolean)", 3);
        var explorer = new FlowExplorer(report);
        var start = explorer.selectStarts("app.Service.create(boolean)").getFirst();
        assertEquals("", start.prefix());
        String tree = explorer.tree(start, 3, TreeDisplay.compact(report, "app"));
        assertTrue(tree.contains("return null;"));
        assertTrue(tree.contains("potential implementation: StoreImpl.save()"));
        assertTrue(tree.contains("unresolved: MissingLibrary.send()"));
        assertFalse(tree.contains("return \"number\";"));
        assertEquals(2, explorer.selectStarts("Service.create").size());

        var reverse = analyzer.analyzeCallers(root, List.of(), List.of(), "StoreImpl.save", 3);
        var callers = new CallerExplorer(reverse);
        String backwards = callers.tree(callers.select("StoreImpl.save").getFirst(), 3);
        assertTrue(backwards.contains("potential dispatch"));
        assertTrue(backwards.contains("[endpoint: POST /create]"));
    }

    @Test void cliAcceptsMethodTargetsAndExposesDetailedWarnings() throws Exception {
        fixture();
        // File lỗi không ngăn các file hợp lệ được lập chỉ mục.
        Files.writeString(root.resolve("src/main/java/app/Broken.java"), "class Broken {");
        var messages = new StringBuilder();
        Logger logger = Logger.getLogger(Main.class.getName());
        boolean parent = logger.getUseParentHandlers();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { messages.append(record.getMessage()).append('\n'); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        logger.addHandler(capture);
        logger.setUseParentHandlers(false);
        try {
            assertEquals(0, Main.run(new String[]{"flow", root.toString(), "app.Service.create(boolean)",
                    "--diagnostics", "--package", "app", "--depth", "3"}));
            assertTrue(messages.toString().contains("Broken.java"));
            assertTrue(messages.toString().contains("unresolved: MissingLibrary.send()"));
            assertTrue(messages.toString().contains("Service.create(boolean)"));
            assertEquals(2, Main.run(new String[]{"flow", root.toString(), "Service.create"}));
            assertTrue(messages.toString().contains("app.Service.create(int)"));
            assertEquals(1, Main.run(new String[]{"flow", root.toString(), "NoSuch.method"}));
            assertEquals(0, Main.run(new String[]{"--help"}));
            assertTrue(messages.toString().contains("--diagnostics"));
        } finally {
            logger.removeHandler(capture);
            logger.setUseParentHandlers(parent);
        }
    }

    @Test void parsesDiagnosticsFlagInAnyPositionAndRejectsMissingValues() throws Exception {
        var options = QueryOptions.parse(new String[]{"flow", root.toString(), "Service.create",
                "--diagnostics", "--depth", "2"});
        assertTrue(options.diagnostics());
        assertEquals(2, options.depth());
        assertThrows(IllegalArgumentException.class, () -> QueryOptions.parse(new String[]{
                "flow", root.toString(), "Service.create", "--package", "--diagnostics"}));
        assertThrows(IllegalArgumentException.class, () -> QueryOptions.parse(new String[]{
                "flow", root.toString(), "Service.create", "--diagnostics", "--diagnostics"}));
    }
}
