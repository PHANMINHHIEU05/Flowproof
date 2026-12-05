package io.flowproof.analysis;

import io.flowproof.analysis.AnalysisReport.Call;
import io.flowproof.analysis.AnalysisReport.Method;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class CallerExplorer {
    private final List<Method> methods;
    private final Map<String, List<Call>> incoming;
    private final Map<String, List<String>> interfacesByImplementation = new LinkedHashMap<>();
    private final Map<String, List<String>> endpointsByHandler = new LinkedHashMap<>();

    public CallerExplorer(AnalysisReport report) {
        methods = report.methods;
        // Đảo cạnh đã phân giải: method đích -> các vị trí gọi tới nó.
        incoming = report.calls.stream().filter(Call::resolved)
                .collect(Collectors.groupingBy(Call::target, LinkedHashMap::new, Collectors.toList()));
        report.implementations.forEach(i -> interfacesByImplementation
                .computeIfAbsent(i.method(), key -> new ArrayList<>()).add(i.declaration()));
        report.endpoints.forEach(e -> endpointsByHandler
                .computeIfAbsent(e.handler(), key -> new ArrayList<>()).add(e.verb() + " " + e.path()));
    }

    public List<Method> select(String query) {
        String key = query.strip().toLowerCase(Locale.ROOT);
        var exact = methods.stream().filter(m -> m.signature().equalsIgnoreCase(query.strip())).distinct().toList();
        if (!exact.isEmpty()) return exact;
        if (!key.contains("(")) {
            // Tên method chính xác được ưu tiên: sendMessage không bị lẫn với sendMessageBlocking.
            var named = methods.stream().filter(m -> {
                String name = m.signature().substring(0, m.signature().indexOf('(')).toLowerCase(Locale.ROOT);
                return name.equals(key) || name.endsWith("." + key);
            }).distinct().toList();
            if (!named.isEmpty()) return named;
        }
        return methods.stream().filter(m -> m.signature().toLowerCase(Locale.ROOT).contains(key)).distinct().toList();
    }

    public String describe(Method method) {
        return method.signature() + "  [declaration: " + method.location() + "]";
    }

    /**
     * Caller của implementation có thể gọi qua interface.
     * Giữ riêng chữ ký interface để renderer ghi rõ đây là potential dispatch.
     */
    public Set<String> possibleTargets(String method) {
        var targets = new LinkedHashSet<String>();
        targets.add(method);
        targets.addAll(interfacesByImplementation.getOrDefault(method, List.of()));
        return targets;
    }

    public String tree(Method method, int depth) {
        return tree(method, depth, TreeDisplay.full());
    }

    public String tree(Method method, int depth, TreeDisplay display) {
        if (depth < 1 || depth > 10) throw new IllegalArgumentException("Độ sâu phải từ 1 đến 10.");
        var result = new StringBuilder(display.signature(method.signature())
                + "  [declaration: " + method.location() + "]");
        if (incomingCalls(method.signature()).isEmpty()) {
            result.append("\nChưa tìm thấy caller đã phân giải trong source đã chọn.");
        } else {
            expand(method.signature(), depth, "  ", new HashSet<>(), result, display);
        }
        return result.toString();
    }

    private List<Call> incomingCalls(String method) {
        var calls = new ArrayList<Call>();
        for (String target : possibleTargets(method)) calls.addAll(incoming.getOrDefault(target, List.of()));
        return calls;
    }

    private void expand(String method, int remaining, String indent, Set<String> ancestors,
                        StringBuilder result, TreeDisplay display) {
        ancestors.add(method);
        int hidden = 0;
        for (Call call : incomingCalls(method)) {
            if (!visibleCaller(call.caller(), remaining, new HashSet<>(ancestors), display)) {
                hidden++;
                continue;
            }
            result.append('\n').append(indent).append("<- ").append(display.signature(call.caller()))
                    .append("  [call: ").append(call.location()).append(']');
            if (!display.includes(call.caller())) result.append(" [bridge outside package]");
            if (!call.target().equals(method)) {
                result.append(" [via interface: ").append(display.signature(call.target())).append("; potential dispatch]");
            }
            for (String endpoint : endpointsByHandler.getOrDefault(call.caller(), List.of())) {
                result.append(" [endpoint: ").append(endpoint).append(']');
            }
            if (!call.contexts().isEmpty()) {
                result.append(" [context: ").append(call.contexts().stream()
                        .map(context -> context.description() + " @" + context.location())
                        .collect(Collectors.joining(" > "))).append(']');
            }
            // Một method có thể xuất hiện trên nhiều nhánh độc lập; chỉ chặn vòng lặp trong nhánh hiện tại.
            if (ancestors.contains(call.caller())) result.append(" [cycle]");
            else if (remaining == 1) result.append(" [depth limit]");
            else expand(call.caller(), remaining - 1, indent + "  ", ancestors, result, display);
        }
        if (hidden > 0) result.append('\n').append(indent).append("[ẩn ").append(hidden)
                .append(" lời gọi ngoài package tại cấp này]");
        ancestors.remove(method);
    }

    private boolean visibleCaller(String method, int remaining, Set<String> ancestors, TreeDisplay display) {
        if (display.includes(method)) return true;
        if (remaining <= 1 || !ancestors.add(method)) return false;
        try {
            return incomingCalls(method).stream()
                    .anyMatch(call -> visibleCaller(call.caller(), remaining - 1, ancestors, display));
        } finally {
            ancestors.remove(method);
        }
    }
}
