package io.flowproof.scenario;

import io.flowproof.runtime.TraceRecording;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class ScenarioPage {
    static void write(Path run, HttpScenario model, TraceRecording recording, List<Map<String,Object>> cases) throws IOException {
        record Span(String id, String parent, String trace, String method, Long duration, String exception) {}
        var spans = recording.spans.values().stream().map(s -> new Span(Long.toString(s.id),Long.toString(s.parent),
                Long.toString(s.trace),s.method,s.duration,s.exception)).toList();
        var data = Map.of("name",model.name(),"route",model.method()+" "+model.path(),"cases",cases,
                "session",recording.sessionId,"spans",spans,"complete",recording.complete(),"problems",recording.problems);
        try (var in = ScenarioPage.class.getResourceAsStream("/io/flowproof/scenario.html")) {
            if (in == null) throw new IOException("Missing scenario report template");
            var payload = Base64.getEncoder().encodeToString(HttpScenario.JSON.writeValueAsBytes(data));
            Files.writeString(run.resolve("report.html"),new String(in.readAllBytes(),StandardCharsets.UTF_8).replace("__DATA__",payload));
        }
    }
}
