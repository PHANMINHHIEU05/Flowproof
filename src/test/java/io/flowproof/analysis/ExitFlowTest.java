package io.flowproof.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ExitFlowTest {
    @TempDir Path root;

    private AnalysisReport analyze(String body, int depth) throws Exception {
        Path source = Files.createDirectories(root.resolve("src/main/java/app"));
        Files.writeString(source.resolve("Controller.java"), """
                package app;
                import org.springframework.web.bind.annotation.*;
                @RestController class Controller {
                    @GetMapping("/run")
                """ + body + "}");
        return new ProjectAnalyzer().analyzeFlow(root, List.of(), List.of(), "GET /run", depth);
    }

    private String tree(AnalysisReport report, int depth) {
        var explorer = new FlowExplorer(report);
        return explorer.tree(explorer.select("GET /run").getFirst(), depth, TreeDisplay.compact(report, "app"));
    }

    @Test void rendersLiteralVoidAndThrowExitsWithoutAnyMethodCall() throws Exception {
        var report = analyze("""
                public Object run(boolean a, boolean b) {
                    if (a) return null;
                    if (b) throw new IllegalArgumentException("bad");
                    return 42;
                }
                """, 3);
        String tree = tree(report, 3);
        assertTrue(report.calls.isEmpty());
        assertEquals(3, report.flowSteps.size());
        assertTrue(tree.contains("if (a) [then]"));
        assertTrue(tree.contains("return null;"));
        assertTrue(tree.contains("throw new IllegalArgumentException(\"bad\");"));
        assertTrue(tree.contains("return 42;"));
        assertTrue(tree.indexOf("return null;") < tree.indexOf("throw new IllegalArgumentException"));
        assertTrue(tree.contains("then ends with throw"));

        var voidReport = analyze("public void run() { return; }", 1);
        assertTrue(tree(voidReport, 1).contains("return;"));
    }

    @Test void keepsReturnInLambdaScopedToCallbackAndExcludesLocalClassMethods() throws Exception {
        var report = analyze("""
                public void run() {
                    Runnable callback = () -> { return; };
                    class Local { Object unrelated() { return "local"; } }
                    return;
                }
                """, 3);
        String tree = tree(report, 3);
        assertEquals(2, report.flowSteps.size());
        assertTrue(tree.contains("lambda (), invocation unknown"));
        assertFalse(tree.contains("local"));
        assertFalse(tree.contains("no normal continuation"));
    }

    @Test void preservesReturnOnlyMethodAtDepthLimitAndAvoidsDuplicateExitHeaders() throws Exception {
        var report = analyze("""
                public Object run() { return value(); }
                Object value() { return null; }
                """, 2);
        String tree = tree(report, 2);
        assertTrue(tree.contains("return expression"));
        assertTrue(tree.contains("return null;"));
        assertEquals(1, tree.split("return expression", -1).length - 1);
        var shallow = analyze("""
                public Object run() { return value(); }
                Object value() { return null; }
                """, 1);
        assertTrue(tree(shallow, 1).contains("[…]"));
        assertFalse(tree(shallow, 1).contains("return null;"));
    }

    @Test void preservesThrowsInsideTryAndReturnInFinallyAsSyntax() throws Exception {
        var report = analyze("""
                public Object run() {
                    try { throw new RuntimeException(); }
                    catch (RuntimeException error) { return null; }
                    finally { return "finally"; }
                }
                """, 1);
        String tree = tree(report, 1);
        assertTrue(tree.contains("try body"));
        assertTrue(tree.contains("throw new RuntimeException();"));
        assertTrue(tree.contains("catch (RuntimeException error)"));
        assertTrue(tree.contains("finally"));
        assertTrue(tree.contains("return \"finally\";"));
    }
}
