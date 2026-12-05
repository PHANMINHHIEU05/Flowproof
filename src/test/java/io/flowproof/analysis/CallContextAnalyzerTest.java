package io.flowproof.analysis;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.expr.MethodCallExpr;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CallContextAnalyzerTest {
    private List<AnalysisReport.CallContext> contexts(String source, String callName) {
        var unit = StaticJavaParser.parse("class Sample { " + source + " }");
        var call = unit.findAll(MethodCallExpr.class).stream()
                .filter(c -> c.getNameAsString().equals(callName)).findFirst().orElseThrow();
        return new CallContextAnalyzer().describe(call, Path.of("Sample.java"));
    }

    private List<String> descriptions(List<AnalysisReport.CallContext> contexts) {
        return contexts.stream().map(AnalysisReport.CallContext::description).toList();
    }

    @Test void distinguishesBranchesAndEarlyReturnWithoutInventingGuardForPartialExit() {
        String source = """
                void run(boolean blocked, boolean ready) {
                    if (blocked) { reject(); return; }
                    proceed();
                    if (ready) yes(); else no();
                    if (ready) { if (blocked) return; }
                    later();
                }
                """;
        assertEquals(List.of("if (blocked) [then]"), descriptions(contexts(source, "reject")));
        assertTrue(descriptions(contexts(source, "proceed"))
                .contains("continue via else of if (blocked); then ends with return"));
        assertTrue(descriptions(contexts(source, "yes")).contains("if (ready) [then]"));
        assertTrue(descriptions(contexts(source, "no")).contains("if (ready) [else]"));
        assertEquals(1, contexts(source, "later").stream().filter(c -> c.kind().equals("guard")).count());
    }

    @Test void recordsThrowAndCatchWithoutPropagatingHandledExitOutsideTry() {
        String source = """
                void run(boolean bad) {
                    try {
                        if (bad) throw new IllegalArgumentException(message());
                        guarded();
                    } catch (Exception failure) { recovered(); }
                    afterTry();
                    if (bad) { try { throw new RuntimeException(); } catch (Exception failure) {} }
                    afterHandled();
                }
                """;
        assertTrue(descriptions(contexts(source, "message")).contains("throw expression"));
        assertTrue(descriptions(contexts(source, "guarded"))
                .contains("continue via else of if (bad); then ends with throw"));
        assertTrue(descriptions(contexts(source, "recovered")).contains("catch (Exception failure)"));
        assertTrue(contexts(source, "afterTry").isEmpty());
        assertTrue(contexts(source, "afterHandled").isEmpty());
    }

    @Test void separatesCallbackExitFromOuterMethodAndKeepsNestedCallbackFrames() {
        String source = """
                void run(boolean stop) {
                    if (stop) return;
                    source.flatMap(id -> {
                        if (id == null) return failed();
                        return worker.apply(id).flatMap(result -> {
                            if (result != null) return publish();
                            return fallback();
                        });
                    });
                    afterRegistration();
                }
                """;
        var publish = contexts(source, "publish");
        assertEquals(List.of("callback flatMap(id), argument 1", "callback flatMap(result), argument 1"),
                publish.stream().filter(c -> c.kind().equals("callback")).map(AnalysisReport.CallContext::description).toList());
        assertTrue(descriptions(publish).contains("if (result != null) [then]"));
        assertTrue(descriptions(publish).contains("continue via else of if (id == null); then ends with return"));
        assertEquals(List.of("continue via else of if (stop); then ends with return"),
                descriptions(contexts(source, "afterRegistration")));
        var afterIf = contexts(source, "fallback");
        assertTrue(descriptions(afterIf).contains("continue via else of if (result != null); then ends with return"));
    }

    @Test void labelsShortCircuitTernaryAndLambdaWithUnknownInvocation() {
        String source = """
                Object run(boolean enabled) {
                    if (enabled && check()) yes();
                    if (enabled || backup()) other();
                    Runnable task = () -> deferred();
                    return enabled ? positive() : negative();
                }
                """;
        assertTrue(descriptions(contexts(source, "check")).contains("if (enabled && check()) [condition]"));
        assertTrue(descriptions(contexts(source, "check")).contains("RHS of && when (enabled) is true"));
        assertTrue(descriptions(contexts(source, "backup")).contains("RHS of || when (enabled) is false"));
        assertTrue(descriptions(contexts(source, "deferred")).contains("lambda (), invocation unknown"));
        assertTrue(descriptions(contexts(source, "positive")).contains("ternary (enabled) [then]"));
        assertTrue(descriptions(contexts(source, "negative")).contains("ternary (enabled) [else]"));
    }

    @Test void marksNoNormalContinuationAfterBothBranchesExitAndHandlesElseExit() {
        String source = """
                void run(boolean bad) {
                    if (bad) { before(); } else { throw new RuntimeException(); }
                    continued();
                    if (bad) return; else throw new RuntimeException();
                    unreachable();
                }
                """;
        assertTrue(descriptions(contexts(source, "continued"))
                .contains("continue via then of if (bad); else ends with throw"));
        assertTrue(contexts(source, "unreachable").stream().anyMatch(c -> c.kind().equals("unreachable")));
    }

    @Test void describesLoopAndSwitchRegionsWithoutAssumingIterationOrFallThrough() {
        String source = """
                void run(int count) {
                    while (count > 0) { insideWhile(); count--; }
                    for (int i = 0; i < count; i++) insideFor();
                    do insideDo(); while (count > 0);
                    switch (count) { case 1: first(); case 2: second(); break; default: other(); }
                }
                """;
        assertTrue(descriptions(contexts(source, "insideWhile")).contains("while (count > 0) body"));
        assertTrue(descriptions(contexts(source, "insideFor")).contains("for (i < count) body"));
        assertTrue(descriptions(contexts(source, "insideDo")).contains("do body; condition checked afterwards: count > 0"));
        assertTrue(descriptions(contexts(source, "second")).contains("switch entry [2] (fall-through may apply)"));
    }
}
