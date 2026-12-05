package io.flowproof.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ContextFlowTest {
    @TempDir Path root;

    @Test void exposesBranchAndCallbackGroupsThroughAnalyzerAndBothTreeDirections() throws Exception {
        Path source = Files.createDirectories(root.resolve("src/main/java/app"));
        Files.writeString(source.resolve("Controller.java"), """
                package app;
                import org.springframework.web.bind.annotation.*;
                @RestController class Controller {
                    Worker worker;
                    @PostMapping("/create") public Object create(boolean blocked) {
                        if (blocked) return java.util.List.of();
                        return worker.work().flatMap(id -> {
                            if (id != null) return worker.send(id);
                            return Chain.error();
                        });
                    }
                }
                class Chain {
                    Chain flatMap(java.util.function.Function<String, Chain> callback) { return this; }
                    static Chain error() { return new Chain(); }
                }
                class Worker {
                    Chain work() { return new Chain(); }
                    Chain send(String value) { return new Chain(); }
                }
                """);
        var analyzer = new ProjectAnalyzer();
        var report = analyzer.analyzeFlow(root, List.of(), List.of(), "POST /create", 3);
        var explorer = new FlowExplorer(report);
        String tree = explorer.tree(explorer.select("POST /create").getFirst(), 3, TreeDisplay.compact(report, "app"));
        assertTrue(tree.contains("if (blocked) [then]"));
        assertTrue(tree.contains("return expression"));
        assertTrue(tree.contains("[ẩn 1 lời gọi ngoài package tại cấp này]"));
        assertFalse(tree.contains("List.of"));
        assertTrue(tree.contains("continue via else of if (blocked); then ends with return"));
        assertTrue(tree.contains("callback flatMap(id), argument 1"));
        assertTrue(tree.contains("if (id != null) [then]"));
        assertTrue(tree.contains("Worker.send(String)"));
        var call = report.calls.stream().filter(c -> "app.Worker.send(java.lang.String)".equals(c.target())).findFirst().orElseThrow();
        assertTrue(call.contexts().stream().anyMatch(c -> c.kind().equals("callback")));
        assertTrue(call.contexts().stream().allMatch(c -> c.location().startsWith("src/main/java/app/Controller.java:")));

        var reverse = analyzer.analyzeCallers(root, List.of(), List.of(), "Worker.send", 1);
        var callers = new CallerExplorer(reverse);
        String backwards = callers.tree(callers.select("Worker.send").getFirst(), 1, TreeDisplay.compact(reverse, "app"));
        assertTrue(backwards.contains("[context: "));
        assertTrue(backwards.contains("callback flatMap(id), argument 1"));
        assertTrue(backwards.contains("if (id != null) [then]"));
    }
}
