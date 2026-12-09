package io.flowproof.change;

import io.flowproof.analysis.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class ImpactAnalysis {
    public static String compare(Path module, String base, BehaviorSnapshot snapshot) throws IOException {
        try (var git = new GitSources(module, base)) {
            var changed = git.changed();
            var output = new StringBuilder("POTENTIAL impact | base=").append(git.commit).append(" -> working tree");
            if (changed.isEmpty()) return output.append("\nNo Java source changes in src/main/java").toString();
            git.materialize();
            var analyzer = new ProjectAnalyzer();
            var before = analyzer.analyzeImpact(git.baseline);
            var after = Files.notExists(git.module.resolve("src/main/java")) ? new AnalysisReport() : analyzer.analyzeImpact(git.module);
            var oldMethods = declarations(before, changed);
            var newMethods = declarations(after, changed);
            var signatures = new TreeSet<>(oldMethods.keySet());
            signatures.addAll(newMethods.keySet());
            changed.forEach(path -> output.append("\nFILE ").append(path));
            var oldSeeds = new TreeSet<String>();
            var newSeeds = new TreeSet<String>();
            for (String signature : signatures) {
                var old = oldMethods.get(signature);
                var current = newMethods.get(signature);
                if (old != null && current != null && Objects.equals(before.methodDefinitions.get(signature),
                        after.methodDefinitions.get(signature)) && file(old).equals(file(current))) continue;
                String status = old == null ? "ADDED" : current == null ? "REMOVED" : "MODIFIED";
                output.append('\n').append(status).append(' ').append(signature);
                if (old != null) { oldSeeds.add(signature); output.append(" | base=").append(old.location()); }
                if (current != null) { newSeeds.add(signature); output.append(" | working=").append(current.location()); }
            }
            addTypeChanges(before, after, changed, oldSeeds, newSeeds, output);
            if (oldSeeds.isEmpty() && newSeeds.isEmpty()) output.append("\nNo direct method declaration/body changes identified");
            var rerun = new TreeSet<String>();
            impact("base", before, oldSeeds, rerun, output);
            impact("working", after, newSeeds, rerun, output);
            if (snapshot != null) {
                var candidates = new TreeSet<>(oldSeeds);
                candidates.addAll(newSeeds);
                var observed = new HashSet<String>();
                snapshot.counts().forEach((key, count) -> {
                    if (key.startsWith("METHOD ") && count > 0) observed.add(key.substring(7).replace('$', '.'));
                });
                for (String method : candidates) {
                    if (observed.contains(method.replace('$', '.'))) rerun.add(Objects.toString(snapshot.scenario(), snapshot.root())
                            + " [observed " + method + " in " + snapshot.session() + "/" + snapshot.trace() + "]");
                }
            }
            for (String scenario : rerun) output.append("\nRERUN candidate: ").append(scenario);
            return output.toString();
        }
    }

    private static void addTypeChanges(AnalysisReport before, AnalysisReport after, Set<String> changed,
                                       Set<String> oldSeeds, Set<String> newSeeds, StringBuilder output) {
        var types = new TreeSet<String>();
        for (var report : List.of(before, after)) {
            for (var type : report.types) {
                String location = type.location();
                if (changed.contains(location.substring(0, location.lastIndexOf(':')))) types.add(type.name());
            }
        }
        var changedOwners = new HashSet<String>();
        for (String owner : types) {
            if (Objects.equals(before.typeContexts.get(owner), after.typeContexts.get(owner))) continue;
            changedOwners.add(owner);
            output.append("\nTYPE CONTEXT ").append(owner).append(" | declared methods potentially affected");
        }
        addDeclaredMethods(before, changedOwners, oldSeeds);
        addDeclaredMethods(after, changedOwners, newSeeds);
    }

    private static void addDeclaredMethods(AnalysisReport report, Set<String> owners, Set<String> seeds) {
        for (var method : report.methods) {
            String signature = method.signature();
            int separator = signature.lastIndexOf('.', signature.indexOf('('));
            if (separator > 0 && owners.contains(signature.substring(0, separator))) seeds.add(signature);
        }
    }

    private static String file(AnalysisReport.Method method) {
        return method.location().substring(0, method.location().lastIndexOf(':'));
    }

    private static Map<String, AnalysisReport.Method> declarations(AnalysisReport report, Set<String> paths) {
        var result = new HashMap<String, AnalysisReport.Method>();
        for (var method : report.methods) if (paths.contains(file(method))) result.put(method.signature(), method);
        return result;
    }

    private static void impact(String side, AnalysisReport report, Set<String> seeds,
                               Set<String> rerun, StringBuilder output) {
        var explorer = new CallerExplorer(report);
        var reached = new HashSet<>(seeds);
        var queue = new ArrayDeque<>(seeds);
        // Chặn vòng lặp theo method, vẫn giữ cạnh gọi qua interface trong kết quả.
        while (!queue.isEmpty()) {
            String target = queue.remove();
            for (var call : explorer.incomingCalls(target)) {
                output.append("\nPOTENTIAL [").append(side).append("] ").append(call.caller())
                        .append(" -> ").append(target).append(" @ ").append(call.location());
                if (!target.equals(call.target())) output.append(" via ").append(call.target());
                if (reached.add(call.caller())) queue.add(call.caller());
            }
        }
        var endpoints = report.endpoints.stream().filter(e -> reached.contains(e.handler())).toList();
        endpoints.forEach(e -> rerun.add(e.verb() + " " + e.path() + " [" + side + "]"));
        if (endpoints.isEmpty()) seeds.forEach(s -> rerun.add("scenario exercising " + s + " [" + side + "]"));
        long unresolved = report.calls.stream().filter(c -> !c.resolved()).count();
        if (unresolved > 0 || !report.diagnostics.isEmpty()) output.append("\n[").append(side)
                .append("] partial static graph | unresolved calls=").append(unresolved)
                .append(" diagnostics=").append(report.diagnostics.size());
    }
}
