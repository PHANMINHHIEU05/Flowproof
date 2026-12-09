package io.flowproof;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.AssignExpr;
import io.flowproof.analysis.*;
import io.flowproof.cli.QueryOptions;
import io.flowproof.runtime.TraceRecording;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Machine-readable bridge for the loopback web server. */
final class WebSource {
    static int run(String[] args) throws IOException {
        var json = new ObjectMapper();
        if (args.length == 2 && args[1].endsWith(".jsonl")) {
            var recording = TraceRecording.read(Path.of(args[1]));
            var spans = recording.spans.values().stream().map(s -> Map.of(
                    "id", Long.toString(s.id), "parent", Long.toString(s.parent),
                    "trace", Long.toString(s.trace), "method", s.method.replace('$','.'))).toList();
            json.writeValue(System.out, Map.of("session",recording.sessionId,"complete",recording.complete(),"spans",spans));
            return 0;
        }
        String selection = args[1];
        var cli = Arrays.copyOfRange(args, 1, args.length);
        cli[0] = "endpoints";
        var options = QueryOptions.parse(cli);
        var report = ProjectIndex.open(options.root(), options.sources(), options.jars());
        if (selection.equals("--list")) {
            json.writeValue(System.out, Map.of("endpoints", report.endpoints, "methods",
                    report.methods.stream().map(AnalysisReport.Method::signature).toList()));
            return 0;
        }
        var byCaller = new HashMap<String,List<AnalysisReport.FlowStep>>();
        for (var step : report.flowSteps)
            byCaller.computeIfAbsent(step.caller(), ignored -> new ArrayList<>()).add(step);
        var impl = new HashMap<String,List<String>>();
        for (var edge : report.implementations)
            impl.computeIfAbsent(edge.declaration(), ignored -> new ArrayList<>()).add(edge.method());
        var methods = new HashMap<String,AnalysisReport.Method>();
        report.methods.forEach(m -> methods.put(m.signature(),m));
        var root = methods.get(selection);
        if (root == null) throw new IllegalArgumentException("Handler missing from current source");
        var graph = new LinkedHashMap<String,List<AnalysisReport.FlowStep>>();
        var dispatch = new HashMap<String,List<String>>();
        var queue = new ArrayDeque<String>();
        queue.add(selection);
        while (!queue.isEmpty()) {
            var owner = queue.remove();
            if (graph.containsKey(owner)) continue;
            var steps = byCaller.getOrDefault(owner,List.of());
            graph.put(owner,steps);
            for (var step : steps) {
                if (!(step instanceof AnalysisReport.Call c) || c.target() == null) continue;
                if (methods.containsKey(c.target())) queue.add(c.target());
                if (impl.containsKey(c.target())) {
                    dispatch.put(c.target(),impl.get(c.target()));
                    queue.addAll(impl.get(c.target()));
                }
            }
        }
        json.writeValue(System.out, Map.of("root",root,"graph",graph,"dispatch",dispatch,
                "assignments",assignments(options.root(),root),"warnings",report.diagnostics.size()));
        return 0;
    }

    // Assignments can be the only meaningful steps inside a response branch.
    private static List<Object> assignments(Path module, AnalysisReport.Method root) throws IOException {
        var result = new ArrayList<Object>();
        int split = root.location().lastIndexOf(':');
        Path file = Path.of(root.location().substring(0,split));
        int line = Integer.parseInt(root.location().substring(split+1));
        var parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));
        var unit = parser.parse(module.resolve(file)).getResult();
        if (unit.isEmpty()) return result;
        for (var method : unit.get().findAll(MethodDeclaration.class)) {
            if (method.getBegin().orElseThrow().line != line) continue;
            var statusVariables = new HashSet<String>();
            for (var call : method.findAll(com.github.javaparser.ast.expr.MethodCallExpr.class)) {
                if (call.getNameAsString().equals("sendResponseHeaders") && call.getArguments().size() == 2)
                    statusVariables.add(call.getArgument(0).toString());
            }
            for (var assign : method.findAll(AssignExpr.class)) {
                result.add(Map.of("caller",root.signature(),"assignment",assign.toString(),
                        "httpStatus",statusVariables.contains(assign.getTarget().toString()) ? assign.getValue().toString() : "",
                        "location",file+":"+assign.getBegin().orElseThrow().line,
                        "contexts",new CallContextAnalyzer().describeNode(assign,file)));
            }
        }
        return result;
    }
}
