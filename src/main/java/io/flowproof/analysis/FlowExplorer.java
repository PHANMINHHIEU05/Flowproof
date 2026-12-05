package io.flowproof.analysis;

import io.flowproof.analysis.AnalysisReport.Call;
import io.flowproof.analysis.AnalysisReport.Endpoint;
import java.util.*;
import java.util.stream.Collectors;

public final class FlowExplorer {
    public record Start(String method, String prefix, String location) {}
    private final AnalysisReport report;
    private final List<Endpoint> endpoints;
    private final Map<String, List<Call>> outgoing;
    private final Map<String, String> declarations = new HashMap<>();
    private final Map<String, List<String>> implementations;
    private final Set<String> methodsWithCalls;
    private final Set<String> methodsWithExits;
    private final Map<String, List<AnalysisReport.FlowStep>> steps;

    public FlowExplorer(AnalysisReport report) {
        this.report = report;
        endpoints = report.endpoints;
        methodsWithCalls = report.methodsWithCalls;
        methodsWithExits = report.methodsWithExits;
        List<? extends AnalysisReport.FlowStep> flowSteps = report.flowSteps.isEmpty() ? report.calls : report.flowSteps;
        steps = flowSteps.stream().collect(Collectors.groupingBy(AnalysisReport.FlowStep::caller));
        outgoing = report.calls.stream().collect(Collectors.groupingBy(Call::caller));
        implementations = report.implementations.stream().collect(Collectors.groupingBy(
                AnalysisReport.Implementation::declaration, LinkedHashMap::new,
                Collectors.mapping(AnalysisReport.Implementation::method, Collectors.toList())));
        report.methods.forEach(m -> declarations.put(m.signature(), m.location()));
    }

    public List<Endpoint> search(String query) {
        String key = query.strip().toLowerCase(Locale.ROOT);
        return endpoints.stream().filter(e -> (e.verb() + " " + e.path() + " " + e.handler())
                .toLowerCase(Locale.ROOT).contains(key)).distinct().toList();
    }

    public String describe(Endpoint e) {
        return e.verb() + " " + e.path() + " -> " + e.handler() + "  " + declarations.get(e.handler());
    }

    public List<Endpoint> select(String query) {
        var matches = search(query);
        var exact = matches.stream().filter(e -> e.handler().equals(query)
                || (e.verb() + " " + e.path()).equalsIgnoreCase(query)).toList();
        return exact.isEmpty() ? matches : exact;
    }

    public List<Start> selectStarts(String query) {
        var endpoints = select(query);
        // Ưu tiên endpoint theo hành vi cũ, sau đó tìm method cùng quy tắc chọn với callers.
        if (!endpoints.isEmpty()) return endpoints.stream().map(e ->
                new Start(e.handler(), e.verb() + " " + e.path() + " -> ", declarations.get(e.handler()))).toList();
        return new CallerExplorer(report).select(query).stream()
                .map(m -> new Start(m.signature(), "", m.location())).toList();
    }

    public String describe(Start start) {
        return start.prefix() + start.method() + "  [declaration: " + start.location() + "]";
    }

    public String tree(Endpoint endpoint, int depth) {
        return tree(endpoint, depth, TreeDisplay.full());
    }

    public String tree(Endpoint endpoint, int depth, TreeDisplay display) {
        return tree(new Start(endpoint.handler(), endpoint.verb() + " " + endpoint.path() + " -> ",
                declarations.get(endpoint.handler())), depth, display);
    }

    public String tree(Start start, int depth, TreeDisplay display) {
        if (depth < 1 || depth > 10) throw new IllegalArgumentException("Độ sâu phải từ 1 đến 10.");
        var result = new StringBuilder(start.prefix() + display.signature(start.method())
                + "  [declaration: " + start.location() + "]");
        expand(start.method(), depth, "  ", new HashSet<>(), result, display);
        return result.toString();
    }

    private void expand(String method, int remaining, String indent, Set<String> ancestors,
                        StringBuilder result, TreeDisplay display) {
        ancestors.add(method);
        var lines = new ContextLines(indent, result);
        for (var step : steps.getOrDefault(method, List.of())) {
            if (step instanceof AnalysisReport.Exit exit) {
                var frames = new ArrayList<>(exit.contexts());
                frames.add(exit.frame());
                lines.select(frames);
                continue;
            }
            Call call = (Call) step;
            String callIndent = lines.select(call.contexts());
            if (!visibleCall(call, remaining, new HashSet<>(ancestors), display)) {
                lines.hidden++;
                continue;
            }
            result.append('\n').append(callIndent).append("-> ")
                    .append(call.resolved() ? display.signature(call.target()) : "unresolved: " + call.expression())
                    .append("  [").append(call.location()).append(']');
            if (!call.resolved()) {
                if (call.reason() != null) result.append(" (").append(call.reason()).append(')');
                continue;
            }
            if (!display.includes(call.target())) result.append(" [bridge outside package]");
            appendTarget(call.target(), remaining, callIndent, ancestors, result, display);
            int hiddenImplementations = 0;
            for (String implementation : implementations.getOrDefault(call.target(), List.of()).stream().distinct().sorted().toList()) {
                if (!visibleTarget(implementation, remaining, new HashSet<>(ancestors), display)) {
                    hiddenImplementations++;
                    continue;
                }
                // Mở các implementation có quan hệ override đã xác định; chưa chọn Bean theo cấu hình Spring.
                result.append('\n').append(callIndent).append("  => potential implementation: ")
                        .append(display.signature(implementation));
                if (!display.includes(implementation)) result.append(" [bridge outside package]");
                appendTarget(implementation, remaining, callIndent + "  ", ancestors, result, display);
            }
            if (hiddenImplementations > 0) result.append('\n').append(callIndent)
                    .append("  [ẩn ").append(hiddenImplementations).append(" implementation ngoài package]");
        }
        lines.flushHidden();
        ancestors.remove(method);
    }

    /** Gộp prefix ngữ cảnh chung, giữ branch/return ngay cả khi mọi lời gọi trong đó bị ẩn. */
    private static final class ContextLines {
        private final String indent;
        private final StringBuilder result;
        private List<AnalysisReport.CallContext> current = List.of();
        private int hidden;

        private ContextLines(String indent, StringBuilder result) {
            this.indent = indent;
            this.result = result;
        }

        private String select(List<AnalysisReport.CallContext> next) {
            int common = 0;
            while (common < current.size() && common < next.size() && current.get(common).equals(next.get(common))) common++;
            if (common != current.size() || common != next.size()) {
                flushHidden();
                for (int i = common; i < next.size(); i++) {
                    var context = next.get(i);
                    result.append('\n').append(indent).append("  ".repeat(i))
                            .append(context.description()).append(" [").append(context.location()).append(']');
                }
                current = next;
            }
            return indent + "  ".repeat(current.size());
        }

        private void flushHidden() {
            if (hidden > 0) result.append('\n').append(indent).append("  ".repeat(current.size()))
                    .append("[ẩn ").append(hidden).append(" lời gọi ngoài package tại cấp này]");
            hidden = 0;
        }
    }

    private boolean visibleCall(Call call, int remaining, Set<String> ancestors, TreeDisplay display) {
        // Không đủ thông tin package của unresolved nên luôn giữ lại, kể cả dưới nhánh thư viện.
        if (!call.resolved() || visibleTarget(call.target(), remaining, ancestors, display)) return true;
        return implementations.getOrDefault(call.target(), List.of()).stream()
                .anyMatch(method -> visibleTarget(method, remaining, ancestors, display));
    }

    private boolean visibleTarget(String target, int remaining, Set<String> ancestors, TreeDisplay display) {
        if (display.includes(target)) return true;
        if (remaining <= 1 || !ancestors.add(target)) return false;
        try {
            // Giữ node ngoài package làm cầu nối nếu bên dưới còn code được chọn hoặc unresolved.
            return outgoing.getOrDefault(target, List.of()).stream()
                    .anyMatch(call -> visibleCall(call, remaining - 1, ancestors, display));
        } finally {
            ancestors.remove(target);
        }
    }

    private void appendTarget(String target, int remaining, String indent, Set<String> ancestors,
                              StringBuilder result, TreeDisplay display) {
        // Chỉ đánh dấu vòng lặp trên nhánh hiện tại: hai nhánh độc lập có thể gọi cùng method.
        boolean cycle = ancestors.contains(target);
        if (cycle) result.append(" [cycle]");
        if (declarations.containsKey(target)) result.append(" [declaration: ").append(declarations.get(target)).append(']');
        else result.append(" [source chưa được lập chỉ mục]");
        if (cycle) return;
        if (remaining > 1) expand(target, remaining - 1, indent + "  ", ancestors, result, display);
        else if (outgoing.containsKey(target) || methodsWithCalls.contains(target) || methodsWithExits.contains(target)) result.append(" […]");
    }
}
