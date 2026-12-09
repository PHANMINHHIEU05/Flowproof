package io.flowproof.change;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ChangeAnalysisTest {
    @TempDir Path repo;

    private void git(String... args) throws Exception {
        var command = new ArrayList<>(List.of("git", "-C", repo.toString()));
        command.addAll(List.of(args));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String log = new String(process.getInputStream().readAllBytes());
        assertEquals(0, process.waitFor(), log);
    }

    @Test void mapsNestedModuleWorkingTreeAndKeepsRemovedCallerEvidence() throws Exception {
        Path module = repo.resolve("child module");
        Path source = Files.createDirectories(module.resolve("src/main/java/app"));
        Path file = source.resolve("Sample.java");
        Files.writeString(file, "package app; class Sample { int a(){return b();} int b(){return 1;} }");
        Files.writeString(source.resolve("Api.java"), """
                package app;
                import org.springframework.web.bind.annotation.*;
                @RestController class Api {
                    @GetMapping("/sample") int get() { return new Sample().a(); }
                }
                """);
        git("init", "-q");
        git("add", ".");
        git("-c", "user.name=sample", "-c", "user.email=sample@example.invalid", "-c", "commit.gpgsign=false", "commit", "-qm", "baseline");
        assertTrue(ImpactAnalysis.compare(module, "HEAD", null).contains("No Java source changes"));
        Files.writeString(file, "package app; class Sample { int a(){return 2;} }");
        Files.writeString(source.resolve("Other.java"), "package app; class Other { void go(){} }");
        String report = ImpactAnalysis.compare(module, "HEAD", null);
        assertTrue(report.contains("REMOVED app.Sample.b()"), report);
        assertTrue(report.contains("MODIFIED app.Sample.a()"), report);
        assertTrue(report.contains("ADDED app.Other.go()"), report);
        assertTrue(report.contains("POTENTIAL [base] app.Sample.a() -> app.Sample.b()"), report);
        assertTrue(report.contains("RERUN candidate: GET /sample [working]"), report);
        Files.writeString(file, "package app; class Sample { int flag; int a(){return b();} int b(){return 1;} }");
        String context = ImpactAnalysis.compare(module, "HEAD", null);
        assertTrue(context.contains("TYPE CONTEXT app.Sample"), context);
        assertFalse(context.contains("MODIFIED app.Sample.a()"), context);
        assertTrue(context.contains("RERUN candidate: GET /sample [working]"), context);
    }

    @Test void persistsComparableEvidenceAndSeparatesCoverageFromBehavior() throws Exception {
        var a = new BehaviorSnapshot(1, "a", 1, "checkout", "app.Main.run()", "app", true, true,
                List.of("0 app.Main.run()"), Map.of("METHOD app.Main.run()", 1L, "BRANCH site jump", 2L), Map.of());
        Path file = repo.resolve("snapshot.json");
        a.save(file);
        assertEquals(a, BehaviorSnapshot.load(file));
        assertThrows(FileAlreadyExistsException.class, () -> a.save(file));
        var b = new BehaviorSnapshot(1, "b", 42, "checkout", a.root(), "app", false, false,
                List.of("0 app.Main.run()", "1 app.Main.run()"), Map.of("METHOD app.Main.run()", 2L), Map.of());
        String diff = BehaviorSnapshot.compare(a, b);
        assertTrue(diff.contains("INCOMPLETE"));
        assertTrue(diff.contains("branch comparison unavailable"));
        assertFalse(diff.contains("BRANCH site jump |"));
        assertTrue(diff.contains("METHOD app.Main.run() | 1 -> 2"));
        assertTrue(diff.contains("ENTRY ORDER first difference #2"));
        var other = new BehaviorSnapshot(1, "c", 1, "another", a.root(), "app", true, true, a.order(), a.counts(), Map.of());
        assertThrows(IllegalArgumentException.class, () -> BehaviorSnapshot.compare(a, other));
    }
}
