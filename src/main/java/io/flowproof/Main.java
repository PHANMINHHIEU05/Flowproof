package io.flowproof;

import io.flowproof.analysis.ProjectAnalyzer;
import io.flowproof.analysis.FlowExplorer;
import io.flowproof.analysis.CallerExplorer;
import io.flowproof.analysis.AnalysisReport;
import io.flowproof.analysis.TreeDisplay;
import io.flowproof.cli.QueryOptions;
import io.flowproof.runtime.TraceCommand;
import io.flowproof.change.ChangeCommand;
import java.io.IOException;
import java.nio.file.Path;
import java.util.logging.Logger;

public class Main {
    private static final Logger LOGGER = Logger.getLogger(Main.class.getName());

    public static void main(String[] args) {
        try {
            int status = run(args);
            if (status != 0) System.exit(status);
        } catch (IOException | IllegalArgumentException failure) {
            LOGGER.severe(failure.getMessage());
            System.exit(2);
        }
    }

    static int run(String[] args) throws IOException {
        if (args.length > 0 && args[0].equals("web-source"))
            return WebSource.run(args);
        if (args.length > 0 && args[0].equals("endpoint-view"))
            return io.flowproof.runtime.EndpointView.run(args);
        if (args.length > 0 && args[0].equals("view")) {
            if (args.length != 3) throw new IllegalArgumentException("view <trace.jsonl> <new.html>");
            return io.flowproof.runtime.TraceView.export(Path.of(args[1]), Path.of(args[2]));
        }
        if (args.length > 0 && args[0].equals("mcp")) {
            if (args.length != 2) throw new IllegalArgumentException("mcp <workspace>");
            new io.flowproof.mcp.McpServer(Path.of(args[1])).serve(System.in, System.out);
            return 0;
        }
        if (args.length > 0 && args[0].equals("scenario")) return io.flowproof.scenario.ScenarioRunner.run(args);
        if (args.length > 0 && ChangeCommand.supports(args[0])) return ChangeCommand.run(args);
        if (args.length > 0 && (args[0].equals("trace") || args[0].equals("behavior"))) return TraceCommand.run(args);
        if (args.length == 1 && (args[0].equals("--help") || args[0].equals("-h"))) {
            LOGGER.info(USAGE);
            return 0;
        }
        if (args.length >= 2) {
            return query(args);
        }
        if (args.length == 0) {
            LOGGER.warning(USAGE);
            return 2;
        }
        var report = new ProjectAnalyzer().analyze(Path.of(args[0]));
        report.types.forEach(t -> LOGGER.info(t.kind() + " " + t.name() + " " + t.location()
                + " annotations=" + t.annotations() + " parents=" + t.parents() + " fields=" + t.fields()));
        report.methods.forEach(m -> LOGGER.info("METHOD " + m.signature() + " : " + m.returnType()
                + " " + m.location() + " " + m.annotations()));
        report.endpoints.forEach(e -> LOGGER.info(e.verb() + " " + e.path() + " -> " + e.handler()));
        report.calls.forEach(c -> LOGGER.info("CALL " + c.caller() + " -> "
                + (c.resolved() ? c.target() : "unresolved: " + c.expression()) + " " + c.location()));
        report.diagnostics.forEach(LOGGER::warning);
        LOGGER.info("Types=" + report.types.size() + ", methods=" + report.methods.size()
                + ", endpoints=" + report.endpoints.size() + ", calls=" + report.calls.size());
        return 0;
    }

    private static final String USAGE = "Main <project> | endpoints <project> [--filter <text>] "
            + "| flow <project> <method hoặc HTTP path> | callers <project> <method> [--depth 1..10] "
            + "[--source-root <src/main/java>]... [--classpath-file <file>] [--package <prefix>] [--diagnostics]"
            + " | trace <file.jsonl> [--id <traceId>] [--project <module>]"
            + " | behavior <file.jsonl> --project <module> [--id <traceId>] | " + ChangeCommand.USAGE + " | " + io.flowproof.scenario.ScenarioRunner.USAGE + " | mcp <workspace> | view <trace.jsonl> <new.html> | " + io.flowproof.runtime.EndpointView.USAGE;

    private static int query(String[] args) throws IOException {
        QueryOptions options = QueryOptions.parse(args);
        String filter = options.filter();
        boolean list = options.endpoints();
        AnalysisReport report = io.flowproof.analysis.ProjectIndex.open(options.root(), options.sources(), options.jars());
        long started = System.nanoTime();
        try {
            return render(options, filter, list, report);
        } finally { LOGGER.info("Graph query+render: " + (System.nanoTime()-started)/1_000_000 + " ms"); }
    }

    private static int render(QueryOptions options,String filter,boolean list,AnalysisReport report) {
        if (!report.diagnostics.isEmpty()) {
            LOGGER.warning("Có " + report.diagnostics.size() + " cảnh báo phân tích. "
                    + "Cây có thể thiếu method hoặc quan hệ. Thêm --diagnostics để xem chi tiết.");
        }
        if (options.diagnostics()) {
            report.diagnostics.forEach(LOGGER::warning);
            report.calls.stream().filter(call -> !call.resolved()).forEach(call ->
                    LOGGER.warning(call.location() + " unresolved: " + call.expression() + " (" + call.reason() + ")"));
        }
        if (options.callers()) return printCallers(report, filter, options.depth(), options.packagePrefix());
        var explorer = new FlowExplorer(report);
        if (list) {
            var endpoints = explorer.search(filter);
            endpoints.forEach(endpoint -> LOGGER.info(explorer.describe(endpoint)));
            if (endpoints.isEmpty()) LOGGER.info("Không tìm thấy endpoint: " + filter);
            return endpoints.isEmpty() ? 1 : 0;
        }
        var matches = explorer.selectStarts(filter);
        if (matches.isEmpty()) {
            LOGGER.info("Không tìm thấy endpoint hoặc method: " + filter);
            return 1;
        }
        if (matches.size() > 1) {
            matches.forEach(e -> LOGGER.info(explorer.describe(e)));
            LOGGER.warning("Nhiều kết quả khớp. Hãy chọn HTTP method và path hoặc chữ ký method đầy đủ.");
            return 2;
        }
        LOGGER.info(explorer.tree(matches.getFirst(), options.depth(), TreeDisplay.compact(report, options.packagePrefix())));
        return 0;
    }

    private static int printCallers(AnalysisReport report, String filter, int depth, String packagePrefix) {
        var explorer = new CallerExplorer(report);
        var matches = explorer.select(filter);
        if (matches.isEmpty()) {
            LOGGER.info("Không tìm thấy method trong source đã chọn: " + filter);
            return 1;
        }
        if (matches.size() > 1) {
            matches.forEach(method -> LOGGER.info(explorer.describe(method)));
            LOGGER.warning("Nhiều method khớp. Hãy dùng chữ ký đầy đủ gồm kiểu tham số.");
            return 2;
        }
        LOGGER.info(explorer.tree(matches.getFirst(), depth, TreeDisplay.compact(report, packagePrefix)));
        long unresolved = report.calls.stream().filter(call -> !call.resolved()).count();
        if (unresolved > 0) {
            LOGGER.warning("Có " + unresolved + " vị trí gọi trong chỉ mục chưa phân giải được. "
                    + "Kết quả có thể thiếu caller.");
        }
        return 0;
    }
}
