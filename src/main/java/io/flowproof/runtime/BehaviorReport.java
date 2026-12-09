package io.flowproof.runtime;

import java.util.*;
import java.util.stream.Collectors;

final class BehaviorReport {
    static String render(long traceId, List<TraceRecording.Span> spans, Map<String, String> locations) {
        var result = new StringBuilder("BEHAVIOR ").append(traceId).append(" [observed, same-thread context]");
        var methods = spans.stream().collect(Collectors.groupingBy(s -> s.method, TreeMap::new, Collectors.toList()));
        var unseen = new TreeSet<>(locations.keySet());
        var owners = new HashSet<String>();
        for (var entry : methods.entrySet()) {
            String signature = entry.getKey().replace('$', '.');
            unseen.remove(signature);
            owners.add(owner(signature));
            var calls = entry.getValue();
            result.append("\n").append(entry.getKey()).append(" | entries=").append(calls.size())
                    .append(" | source=").append(locations.getOrDefault(signature, "unknown"));
            var exceptions = calls.stream().filter(s -> s.exception != null)
                    .collect(Collectors.groupingBy(s -> s.exception, TreeMap::new, Collectors.counting()));
            exceptions.forEach((type, count) -> result.append(" | throws ").append(type).append(" x").append(count));
        }

        // parentId thuộc một lần gọi cụ thể. Ghép theo ID trước khi gộp cạnh để giữ cả đệ quy.
        var byId = spans.stream().collect(Collectors.toMap(s -> s.id, s -> s));
        var edges = new TreeMap<String, Integer>();
        for (var span : spans) {
            var parent = byId.get(span.parent);
            if (parent != null) edges.merge(parent.method + " -> " + span.method, 1, Integer::sum);
        }
        edges.forEach((edge, count) -> result.append("\nobserved edge: ").append(edge).append(" x").append(count));

        // Chỉ so với các khai báo ghép được duy nhất, trong lớp xuất hiện ở trace đang chọn.
        for (String signature : unseen) {
            if (owners.contains(owner(signature))) result.append("\nnot observed in selected trace: ")
                    .append(signature).append(" | source=").append(locations.get(signature));
        }
        return result.toString();
    }

    private static String owner(String signature) {
        int parameters = signature.indexOf('(');
        int separator = signature.lastIndexOf('.', parameters);
        return separator < 0 ? "" : signature.substring(0, separator);
    }
}
