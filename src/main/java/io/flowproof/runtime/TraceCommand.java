package io.flowproof.runtime;

import io.flowproof.analysis.ProjectAnalyzer;
import io.flowproof.cli.QueryOptions;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;
import java.util.stream.Collectors;

public final class TraceCommand {
    private static final Logger LOGGER = Logger.getLogger(TraceCommand.class.getName());

    public static int run(String[] args) throws IOException {
        boolean behavior = args.length > 0 && args[0].equals("behavior");
        if (behavior && args.length < 2) throw new IllegalArgumentException("behavior <file.jsonl> --project <module> [--id <traceId>]");
        if (args.length < 2) throw new IllegalArgumentException(
                "trace <file.jsonl> [--id <traceId>] [--project <module>] [--source-root <path>] [--classpath-file <file>]");
        Long selected = null;
        Path project = null;
        var analysisArgs = new ArrayList<String>();
        var seen = new HashSet<String>();
        for (int i = 2; i < args.length; i += 2) {
            String key = args[i];
            if (i + 1 == args.length) throw new IllegalArgumentException("Missing value: " + key);
            if (!key.equals("--source-root") && !seen.add(key)) throw new IllegalArgumentException("Duplicate option: " + key);
            switch (key) {
                case "--id" -> selected = Long.parseLong(args[i + 1]);
                case "--project" -> project = Path.of(args[i + 1]);
                case "--source-root", "--classpath-file" -> {
                    analysisArgs.add(key); analysisArgs.add(args[i + 1]);
                }
                default -> throw new IllegalArgumentException("Unknown trace option: " + key);
            }
        }
        if (selected != null && selected < 1) throw new IllegalArgumentException("traceId must be positive");
        if (behavior && project == null) throw new IllegalArgumentException("behavior requires --project");
        if (project == null && !analysisArgs.isEmpty()) throw new IllegalArgumentException("Source options require --project");
        QueryOptions sourceOptions = null;
        if (project != null) {
            var optionsArgs = new ArrayList<>(List.of("endpoints", project.toString()));
            optionsArgs.addAll(analysisArgs);
            sourceOptions = QueryOptions.parse(optionsArgs.toArray(String[]::new));
        }
        var recording = TraceRecording.read(Path.of(args[1]));
        LOGGER.info("Session " + recording.sessionId + " | observed spans=" + recording.spans.size()
                + " | " + (recording.complete() ? "COMPLETE within configured same-thread scope" : "INCOMPLETE"));
        recording.problems.stream().limit(20).forEach(LOGGER::warning);
        if (recording.problems.size() > 20) LOGGER.warning("Additional problems: " + (recording.problems.size() - 20));
        var traces = recording.spans.values().stream().collect(Collectors.groupingBy(
                span -> span.trace, LinkedHashMap::new, Collectors.toList()));
        if (selected == null && traces.size() == 1) selected = traces.keySet().iterator().next();
        if (selected == null) {
            traces.entrySet().stream().limit(50).forEach(entry ->
                    LOGGER.info("Trace " + entry.getKey() + " | spans=" + entry.getValue().size()
                            + " | first=" + entry.getValue().getFirst().method));
            LOGGER.info(traces.isEmpty() ? "No observed methods in recording scope."
                    : "Choose a trace with --id. Traces total: " + traces.size() + " (listing first 50).");
            return recording.complete() ? 0 : 3;
        }
        var spans = traces.get(selected);
        if (spans == null) { LOGGER.warning("Trace not found: " + selected); return 1; }

        var locations = new HashMap<String, String>();
        io.flowproof.analysis.AnalysisReport report = null;
        if (project != null) {
            var analyzer = new ProjectAnalyzer();
            var observed = spans.stream().map(span -> span.method.replace('$', '.')).collect(Collectors.toSet());
            report = behavior ? analyzer.analyzeBehavior(sourceOptions.root(), sourceOptions.sources(), sourceOptions.jars(), observed)
                    : analyzer.analyzeEndpoints(sourceOptions.root(), sourceOptions.sources(), sourceOptions.jars());
            var declarations = report.methods.stream().collect(Collectors.groupingBy(m -> m.signature().replace('$', '.')));
            declarations.forEach((signature, methods) -> {
                if (methods.size() == 1) locations.put(signature, methods.getFirst().location());
            });
            LOGGER.info("Source links match current source by signature; source version at recording time is unverified.");
            if (!report.diagnostics.isEmpty()) LOGGER.warning("Source analysis warnings: " + report.diagnostics.size());
        }

        if (behavior) {
            LOGGER.info(BehaviorReport.render(selected, spans, locations));
            for (var finding : BehaviorRules.evaluate(recording, spans, report, locations)) LOGGER.info(finding.toString());
            return recording.complete() ? 0 : 3;
        }

        var result = new StringBuilder("TRACE " + selected + " [observed, same-thread context]");
        var depths = new HashMap<Long, Integer>();
        for (var span : spans) {
            int depth = span.parent == 0 ? 0 : depths.getOrDefault(span.parent, -1) + 1;
            depths.put(span.id, depth);
            result.append('\n').append("  ".repeat(Math.min(depth, 64))).append(span.method)
                    .append(" [span=").append(span.id).append(", parent=").append(span.parent).append(']')
                    .append(" [t+").append(millis(span.start)).append("ms]")
                    .append(" [").append(span.duration == null ? "exit missing" : millis(span.duration) + "ms inclusive").append(']')
                    .append(" [thread=").append(span.threadId).append(' ').append(span.threadName).append(']');
            if (span.exception != null) result.append(" [throws ").append(span.exception).append(']');
            if (depth > 64) result.append(" [depth=").append(depth).append(']');
            // Chuẩn hóa tên member class chỉ khi tìm source; giữ binary name thật trong phần runtime.
            if (project != null) result.append(" [source: ").append(locations.getOrDefault(span.method.replace('$', '.'), "unknown")).append(']');
        }
        LOGGER.info(result.toString());
        return recording.complete() ? 0 : 3;
    }

    private static String millis(long nanos) {
        return String.format(Locale.ROOT, "%.3f", nanos / 1_000_000.0);
    }
}
