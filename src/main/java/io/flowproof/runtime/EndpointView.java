package io.flowproof.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.flowproof.analysis.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

public final class EndpointView {
    public static final String USAGE = "endpoint-view <module> <trace.jsonl> <new.html> [--scenario <scenario.json>]";
    public static int run(String[] args) throws IOException {
        if (!(args.length == 4 || args.length == 6 && args[4].equals("--scenario")))
            throw new IllegalArgumentException(USAGE);
        var mapper = new ObjectMapper();
        var report = new ProjectAnalyzer().analyze(Path.of(args[1]));
        var endpoints = new ArrayList<>(report.endpoints);
        if (args.length == 6) {
            var config = mapper.readTree(Path.of(args[5]).toFile());
            String handler = config.path("handler").asText() + ".handle(com.sun.net.httpserver.HttpExchange)";
            if (report.methods.stream().noneMatch(m -> m.signature().equals(handler)))
                throw new IllegalArgumentException("Scenario handler not found in module: " + handler);
            endpoints.add(new AnalysisReport.Endpoint(config.required("method").asText(), config.required("path").asText(), handler));
        }
        if (endpoints.isEmpty()) throw new IllegalArgumentException("No endpoint found in module");
        var recording = TraceRecording.read(Path.of(args[2]));
        record Span(String id, String parent, String trace, String method, String thread) {}
        var spans = recording.spans.values().stream().map(s -> new Span(""+s.id,""+s.parent,""+s.trace,
                s.method.replace('$','.'),s.threadName)).toList();
        var payload = Map.of("endpoints",endpoints,"calls",report.calls,"implementations",report.implementations,
                "spans",spans,"session",recording.sessionId,"complete",recording.complete(),
                "warnings",report.diagnostics.size(),"problems",recording.problems);
        try (var template = EndpointView.class.getResourceAsStream("/io/flowproof/endpoint.html")) {
            if (template == null) throw new IOException("Missing endpoint template");
            String data = Base64.getEncoder().encodeToString(mapper.writeValueAsBytes(payload));
            Files.writeString(Path.of(args[3]),new String(template.readAllBytes(),StandardCharsets.UTF_8)
                    .replace("__DATA__",data),StandardOpenOption.CREATE_NEW);
        }
        Logger.getLogger(EndpointView.class.getName()).info(Path.of(args[3]).toAbsolutePath().toString());
        return recording.complete() ? 0 : 3;
    }
}
