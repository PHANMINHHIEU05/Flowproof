package io.flowproof.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

public final class TraceView {
    public static int export(Path input, Path output) throws IOException {
        var recording = TraceRecording.read(input);
        record Node(String id, String parent, String trace, String method, String thread, Long duration, String exception) {}
        var nodes = recording.spans.values().stream().map(s -> new Node(Long.toString(s.id), Long.toString(s.parent),
                Long.toString(s.trace), s.method, s.threadName, s.duration, s.exception)).toList();
        // Base64 bảo toàn Unicode và ngăn tên method/thread đóng thẻ script trong HTML.
        var json = new ObjectMapper().writeValueAsBytes(Map.of("nodes", nodes, "session", recording.sessionId,
                "complete", recording.complete(), "problems", recording.problems));
        try (var template = TraceView.class.getResourceAsStream("/io/flowproof/trace.html")) {
            if (template == null) throw new IOException("Missing trace view template");
            String html = new String(template.readAllBytes(), StandardCharsets.UTF_8);
            Files.writeString(output, html.replace("__DATA__", Base64.getEncoder().encodeToString(json)), StandardOpenOption.CREATE_NEW);
        }
        Logger.getLogger(TraceView.class.getName()).info(output.toAbsolutePath().toString());
        return recording.complete() ? 0 : 3;
    }
}
