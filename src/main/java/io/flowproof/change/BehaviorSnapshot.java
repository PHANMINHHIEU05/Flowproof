package io.flowproof.change;

import com.fasterxml.jackson.databind.*;
import io.flowproof.runtime.TraceRecording;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public record BehaviorSnapshot(int version, String session, long trace, String scenario, String root, String scope,
                        boolean complete, boolean branches, List<String> order, Map<String, Long> counts,
                        Map<String, Long> inclusiveNanos) {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);

    public BehaviorSnapshot {
        if (version != 1 || session == null || trace < 1 || root == null || order == null || order.isEmpty()
                || counts == null || inclusiveNanos == null) throw new IllegalArgumentException("Invalid behavior snapshot");
        order = List.copyOf(order);
        counts = Collections.unmodifiableMap(new TreeMap<>(counts));
        inclusiveNanos = Collections.unmodifiableMap(new TreeMap<>(inclusiveNanos));
        if (counts.values().stream().anyMatch(n -> n == null || n < 0)
                || inclusiveNanos.values().stream().anyMatch(n -> n == null || n < 0))
            throw new IllegalArgumentException("Invalid snapshot counts");
    }

    static BehaviorSnapshot capture(Path file, long id, String scenario) throws IOException {
        return capture(TraceRecording.read(file), id, scenario);
    }

    public static BehaviorSnapshot capture(TraceRecording recording, long id, String scenario) {

        var spans = recording.spans.values().stream().filter(s -> s.trace == id).toList();
        if (spans.isEmpty()) throw new IllegalArgumentException("Trace not found: " + id);
        var order = new ArrayList<String>();
        var ordinals = new HashMap<Long, Integer>();
        var counts = new TreeMap<String, Long>();
        var durations = new TreeMap<String, Long>();
        for (var span : spans) {
            // ID toàn session thay đổi giữa các lần chạy; dùng chỉ số parent trong trace này.
            ordinals.put(span.id, ordinals.size() + 1);
            order.add((span.parent == 0 ? 0 : ordinals.getOrDefault(span.parent, -1)) + " " + span.method);
            counts.merge("METHOD " + span.method, 1L, Long::sum);
            var parent = recording.spans.get(span.parent);
            if (parent != null && parent.trace == id)
                counts.merge("EDGE " + parent.method + " -> " + span.method, 1L, Long::sum);
            if (span.exception != null) counts.merge("THROWS " + span.method + " " + span.exception, 1L, Long::sum);
            if (span.duration != null) durations.merge(span.method, span.duration, Long::sum);
            span.branches.forEach((site, outcomes) -> {
                String key = "BRANCH " + span.method + " line=" + site.line() + " site=" + site.ordinal();
                counts.merge(key + " fallthrough", outcomes[0], Long::sum);
                counts.merge(key + " jump", outcomes[1], Long::sum);
            });
        }
        var root = recording.spans.get(id);
        return new BehaviorSnapshot(1, recording.sessionId, id, scenario, root == null ? "<missing root>" : root.method,
                recording.includedPackage, recording.complete(), recording.branchProbes, order, counts, durations);
    }

    public void save(Path file) throws IOException {
        byte[] data = JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(this);
        Files.write(file, data, StandardOpenOption.CREATE_NEW);
    }

    public static BehaviorSnapshot load(Path file) throws IOException { return JSON.readValue(file.toFile(), BehaviorSnapshot.class); }

    public static String compare(BehaviorSnapshot before, BehaviorSnapshot after) {
        if (!before.root.equals(after.root) || !Objects.equals(before.scope, after.scope)
                || !Objects.equals(before.scenario, after.scenario))
            throw new IllegalArgumentException("Comparison requires matching root method, include scope and scenario label");
        var out = new StringBuilder("Behavior diff | ").append(before.session).append('/').append(before.trace)
                .append(" -> ").append(after.session).append('/').append(after.trace)
                .append(" | root=").append(before.root).append(" | scenario=").append(Objects.toString(before.scenario, "unspecified"))
                .append("\nInputs, build identity and environment equivalence are unverified.");
        if (!before.complete || !after.complete) out.append("\nINCOMPLETE: comparing recorded events only; missing data may explain differences.");
        if (before.scope == null) out.append("\nRecording scope unknown.");
        if (before.branches != after.branches) out.append("\nBranch probes differ; branch comparison unavailable.");
        else if (before.branches) out.append("\nBranch sites matched by method, bytecode line and ordinal; cross-build identity unverified.");
        var keys = new TreeSet<>(before.counts.keySet());
        keys.addAll(after.counts.keySet());
        int changes = 0;
        for (String key : keys) {
            if (key.startsWith("BRANCH ") && before.branches != after.branches) continue;
            long left = before.counts.getOrDefault(key, 0L), right = after.counts.getOrDefault(key, 0L);
            if (left != right) {
                out.append('\n').append(key).append(" | ").append(left).append(" -> ").append(right);
                changes++;
            }
        }
        if (!before.order.equals(after.order)) {
            int first = 0, common = Math.min(before.order.size(), after.order.size());
            while (first < common && before.order.get(first).equals(after.order.get(first))) first++;
            out.append("\nENTRY ORDER first difference #").append(first + 1).append(" | ")
                    .append(first < before.order.size() ? before.order.get(first) : "<end>").append(" -> ")
                    .append(first < after.order.size() ? after.order.get(first) : "<end>");
            changes++;
        }
        if (changes == 0) out.append("\nNo differences in comparable recorded counts or method entry order.");
        return out.toString();
    }
}
