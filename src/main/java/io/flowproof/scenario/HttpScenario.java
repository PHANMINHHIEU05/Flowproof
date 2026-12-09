package io.flowproof.scenario;

import com.fasterxml.jackson.databind.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;

public record HttpScenario(String name, String handler, String include, String classpath, String method,
                           String path, int concurrency, int timeoutSeconds, List<Case> cases) {
    static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    public record Case(String id, String body, String bodyFile, int expectedStatus, String expectedBody,
                       Map<String, Long> expectedMethods) {}

    static HttpScenario load(Path file) throws IOException {
        var model = JSON.readValue(file.toFile(), HttpScenario.class);
        if (blank(model.name) || blank(model.handler) || blank(model.include) || blank(model.classpath)
                || !model.handler.startsWith(model.include + ".") || !javax.lang.model.SourceVersion.isName(model.handler)
                || !javax.lang.model.SourceVersion.isName(model.include) || !Set.of("GET","POST","PUT","DELETE","PATCH").contains(Objects.toString(model.method,""))
                || model.path == null || !model.path.startsWith("/") || model.path.startsWith("//")
                || URI.create(model.path).getRawFragment() != null
                || model.concurrency < 1 || model.concurrency > 32 || model.timeoutSeconds < 1 || model.timeoutSeconds > 60
                || model.cases == null || model.cases.isEmpty() || model.cases.size() > 128)
            throw new IllegalArgumentException("Invalid HTTP scenario definition");
        var ids = new HashSet<String>();
        var cases = new ArrayList<Case>();
        for (var item : model.cases) {
            if (item == null || item.id == null || !item.id.matches("[a-zA-Z0-9_-]{1,64}") || !ids.add(item.id)
                    || item.expectedStatus < 100 || item.expectedStatus > 599 || item.expectedBody == null
                    || item.body != null && item.bodyFile != null)
                throw new IllegalArgumentException("Invalid/duplicate scenario case");
            String body = Objects.toString(item.body, "");
            if (item.bodyFile != null) body = Files.readString(file.resolveSibling(item.bodyFile));
            var expected = item.expectedMethods == null ? Map.<String,Long>of() : item.expectedMethods;
            if (expected.values().stream().anyMatch(n -> n == null || n < 0))
                throw new IllegalArgumentException("Invalid expected method count");
            cases.add(new Case(item.id, body, null, item.expectedStatus, item.expectedBody, Map.copyOf(expected)));
        }
        return new HttpScenario(model.name, model.handler, model.include, model.classpath, model.method,
                model.path, model.concurrency, model.timeoutSeconds, List.copyOf(cases));
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
