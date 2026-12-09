package io.flowproof.agent;

import java.nio.file.Path;
import java.util.*;
import javax.lang.model.SourceVersion;

/** Cấu hình tường minh để giới hạn overhead và tránh instrument chính agent/JDK. */
public final class AgentOptions {
    public final String include;
    public final Path output;
    public final boolean branches;
    public final int capacity;
    public final int maxDepth;
    public final long maxEvents;

    private AgentOptions(String include, Path output, int capacity, int maxDepth, long maxEvents, boolean branches) {
        this.include = include;
        this.branches = branches;
        this.output = output;
        this.capacity = capacity;
        this.maxDepth = maxDepth;
        this.maxEvents = maxEvents;
    }

    public static AgentOptions parse(String text) {
        var values = new HashMap<String, String>();
        for (String part : (text == null ? "" : text).split(";")) {
            int separator = part.indexOf('=');
            if (separator < 1) throw new IllegalArgumentException("Agent options: include=app.package;output=/path/trace.jsonl");
            String key = part.substring(0, separator);
            if (!Set.of("include", "output", "capacity", "maxDepth", "maxEvents", "branches").contains(key)
                    || values.putIfAbsent(key, part.substring(separator + 1)) != null) {
                throw new IllegalArgumentException("Unknown/duplicate agent option: " + key);
            }
        }
        String include = values.getOrDefault("include", "");
        if (!SourceVersion.isName(include) || List.of("java", "javax", "jdk", "sun", "io.flowproof.agent")
                .stream().anyMatch(p -> include.equals(p) || include.startsWith(p + "."))) {
            throw new IllegalArgumentException("include must be an application package");
        }
        String output = values.getOrDefault("output", "");
        if (output.isBlank()) throw new IllegalArgumentException("output is required");
        int capacity = bounded(values, "capacity", 8192, 1, 1_000_000);
        int maxDepth = bounded(values, "maxDepth", 256, 1, 1024);
        long maxEvents = Long.parseLong(values.getOrDefault("maxEvents", "100000"));
        if (maxEvents < 1 || maxEvents > 100_000_000) throw new IllegalArgumentException("maxEvents out of range");
        String branches = values.getOrDefault("branches", "false");
        if (!Set.of("true", "false").contains(branches)) throw new IllegalArgumentException("branches must be true or false");
        return new AgentOptions(include, Path.of(output).toAbsolutePath(), capacity, maxDepth, maxEvents, Boolean.parseBoolean(branches));
    }

    private static int bounded(Map<String, String> values, String name, int fallback, int min, int max) {
        int value = Integer.parseInt(values.getOrDefault(name, Integer.toString(fallback)));
        if (value < min || value > max) throw new IllegalArgumentException(name + " out of range");
        return value;
    }
}
