package io.flowproof.runtime;

import io.flowproof.analysis.AnalysisReport;
import java.util.*;
import java.util.stream.Collectors;

/** Mỗi kết luận giữ lại loại bằng chứng, một span để tra ngược và vị trí source nếu có. */
final class BehaviorRules {
    enum Status { OBSERVED, POTENTIAL, NOT_EXECUTED, NOT_OBSERVED, INFERRED, UNKNOWN }
    record Evidence(String rule, Status status, long trace, long exampleSpan, String source, String detail) {
        @Override public String toString() {
            return status + " " + rule + " | trace=" + trace + " span=" + exampleSpan + " | " + detail
                    + (source == null ? "" : " | source=" + source);
        }
    }

    private static Evidence finding(String rule, Status status, TraceRecording.Span span, String source, String detail) {
        return new Evidence(rule, status, span.trace, span.id, source, detail);
    }

    static List<Evidence> evaluate(TraceRecording recording, List<TraceRecording.Span> spans,
                                   AnalysisReport report, Map<String, String> locations) {
        var findings = new ArrayList<Evidence>();
        var calls = report.calls.stream().collect(Collectors.groupingBy(c -> normalize(c.caller())));
        var edges = new HashMap<String, Set<String>>();
        for (var span : spans) {
            var parent = recording.spans.get(span.parent);
            if (parent != null && parent.trace == span.trace && parent.threadId == span.threadId)
                edges.computeIfAbsent(normalize(parent.method), ignored -> new HashSet<>()).add(normalize(span.method));
        }
        var methods = spans.stream().collect(Collectors.groupingBy(s -> s.method, TreeMap::new, Collectors.toList()));
        if (!recording.branchProbes) findings.add(finding("BRANCH", Status.UNKNOWN, spans.getFirst(), null,
                "Recording has no conditional-jump probes; record with branches=true"));
        for (var method : methods.entrySet()) {
            var entries = method.getValue();
            var example = entries.getFirst();
            String signature = normalize(example.method);
            String source = locations.get(signature);
            branches(recording, entries, source, findings);

            // Một exit có exception chỉ chứng minh lỗi thoát khỏi method này.
            var failures = entries.stream().filter(s -> s.exception != null)
                    .collect(Collectors.groupingBy(s -> s.exception, TreeMap::new, Collectors.toList()));
            failures.forEach((exception, exits) -> {
                var exit = exits.getFirst();
                findings.add(finding("EXCEPTION_EXIT", Status.OBSERVED, exit, source,
                        example.method + " threw " + exception + " | exits=" + exits.size()));
                var parent = recording.spans.get(exit.parent);
                if (recording.complete() && parent != null && parent.duration != null && parent.exception == null)
                    findings.add(finding("EXCEPTION_CONTAINED", Status.INFERRED, exit, source,
                            "Parent span " + parent.id + " exited normally after exceptional child exit"));
            });
            if (source == null) continue;
            for (var call : calls.getOrDefault(signature, List.of())) {
                if (call.resolved() && locations.containsKey(normalize(call.target()))
                        && !edges.getOrDefault(signature, Set.of()).contains(normalize(call.target())))
                    findings.add(finding("STATIC_CALL", Status.NOT_OBSERVED, example, call.location(),
                            signature + " -> " + call.target() + " | exact method pair absent in selected trace"));
            }
            for (var boundary : report.springBoundaries.getOrDefault(signature, List.of())) {
                String detail = boundary.annotation().endsWith(".Async")
                        ? "executor dispatch and cross-thread continuation unverified"
                        : "transaction start, commit and rollback unverified";
                findings.add(finding("SPRING_BOUNDARY", Status.POTENTIAL, example, boundary.location(),
                        signature + " @" + boundary.annotation() + " | " + detail));
            }
        }
        return findings;
    }

    private static String normalize(String signature) { return signature.replace('$', '.'); }

    private static void branches(TraceRecording recording, List<TraceRecording.Span> entries,
                                 String source, List<Evidence> findings) {
        var totals = new LinkedHashMap<TraceRecording.BranchSite, long[]>();
        var examples = new HashMap<TraceRecording.BranchSite, TraceRecording.Span>();
        for (var span : entries) span.branches.forEach((site, counts) -> {
            examples.putIfAbsent(site, span);
            long[] total = totals.computeIfAbsent(site, ignored -> new long[2]);
            total[0] += counts[0];
            total[1] += counts[1];
        });
        totals.forEach((site, counts) -> {
            var example = examples.get(site);
            String decision = example.method + " | IF site=" + site.ordinal() + " bytecodeLine=" + site.line();
            findings.add(finding("BRANCH", Status.OBSERVED, example, source,
                    decision + " | jump=" + counts[1] + " fallthrough=" + counts[0]));
            if (counts[0] == 0 || counts[1] == 0) {
                var status = recording.complete() ? Status.NOT_EXECUTED : Status.NOT_OBSERVED;
                findings.add(finding("BRANCH_ARM", status, example, source, decision
                        + " | " + (counts[0] == 0 ? "fallthrough" : "jump") + " in selected trace"));
            }
        });
    }
}
