package io.flowproof.mcp;

import com.fasterxml.jackson.databind.*;
import io.flowproof.analysis.*;
import io.flowproof.change.*;
import io.flowproof.runtime.TraceRecording;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class McpServer {
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final String VERSION = "2025-06-18";
    private final Path root;
    private boolean negotiated, ready;

    record Tool(String name, String description, List<String> fields) {
        Tool(String name, String description, String... fields) { this(name, description, List.of(fields)); }
        Map<String,Object> schema() {
            var properties = new LinkedHashMap<String,Object>();
            for (String field : fields) properties.put(field, field.equals("traceId")
                    ? Map.of("type","integer","minimum",1) : Map.of("type","string","minLength",1));
            return Map.of("name",name,"description",description,"annotations",Map.of("readOnlyHint",true),
                    "inputSchema",Map.of("type","object","properties",properties,"required",fields,"additionalProperties",false));
        }
    }
    private static final List<Tool> TOOLS = List.of(
            new Tool("project","Static type/method counts, endpoints and analysis diagnostics for a Maven module.","module"),
            new Tool("flow","Potential static outgoing call graph, depth 3. Query by method or endpoint.","module","query"),
            new Tool("callers","Potential callers, including interface dispatch, depth 3.","module","query"),
            new Tool("trace","Observed same-thread behavior snapshot for a JSONL recording and trace ID.","file","traceId"),
            new Tool("impact","Potential impact from Git HEAD to working tree in a Maven module.","module"),
            new Tool("behavior_diff","Compare two previously exported behavior snapshots.","before","after"),
            new Tool("scenario_report","Read expected and observed HTTP outcomes and trace IDs from a run directory.","run"));

    public McpServer(Path workspace) throws IOException {
        root = workspace.toRealPath();
        if (!Files.isDirectory(root)) throw new IOException("Workspace must be a directory");
    }

    public void serve(InputStream input, OutputStream output) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        var writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8));
        for (String line; (line = reader.readLine()) != null;) {
            Object reply;
            try { reply = handle(JSON.readTree(line)); }
            catch (com.fasterxml.jackson.core.JsonProcessingException failure) { reply = error(null,-32700,"Parse error"); }
            if (reply != null) {
                writer.write(JSON.writeValueAsString(reply));
                writer.newLine();
                writer.flush();
            }
        }
    }

    private Object handle(JsonNode request) {
        JsonNode id = request == null ? null : request.get("id");
        if (request == null || !request.isObject() || !"2.0".equals(request.path("jsonrpc").asText())
                || !request.path("method").isTextual() || id != null && !id.isIntegralNumber() && !id.isTextual())
            return error(null,-32600,"Invalid request");
        String method = request.get("method").textValue();
        if (id == null) {
            if (negotiated && method.equals("notifications/initialized")) ready = true;
            return null;
        }
        JsonNode params = request.path("params");
        Object result;
        switch (method) {
            case "initialize" -> {
                if (negotiated || !params.path("protocolVersion").isTextual()) return error(id,-32602,"Invalid initialize");
                negotiated = true;
                result = Map.of("protocolVersion",VERSION,"capabilities",Map.of("tools",Map.of()),
                        "serverInfo",Map.of("name","flowproof","version","0.1.0"));
            }
            case "ping" -> result = Map.of();
            default -> {
                if (!ready) return error(id,-32002,"Server not initialized");
                if (method.equals("tools/list")) result = Map.of("tools",TOOLS.stream().map(Tool::schema).toList());
                else if (method.equals("tools/call")) {
                    var tool = TOOLS.stream().filter(t -> t.name.equals(params.path("name").asText())).findFirst();
                    if (tool.isEmpty()) return error(id,-32602,"Unknown tool");
                    var args = params.path("arguments");
                    if (!valid(tool.get(), args)) return error(id,-32602,"Arguments do not match tool schema");
                    try { result = content(call(tool.get().name,args), false); }
                    catch (IOException | RuntimeException failure) {
                        result = content(Objects.toString(failure.getMessage(),"Tool failed"),true);
                    }
                } else return error(id,-32601,"Method not found");
            }
        }
        return Map.of("jsonrpc","2.0","id",id,"result",result);
    }

    private static boolean valid(Tool tool, JsonNode args) {
        if (!args.isObject() || args.size() != tool.fields.size()) return false;
        for (String field : tool.fields) {
            var value = args.path(field);
            if (field.equals("traceId")) {
                if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1) return false;
            } else if (!value.isTextual() || value.textValue().isBlank()) return false;
        }
        return true;
    }

    private static Object error(JsonNode id,int code,String text) {
        return Map.of("jsonrpc","2.0","id",id == null ? JSON.nullNode() : id,"error",Map.of("code",code,"message",text));
    }

    private static Object content(String text, boolean failed) {
        if (text.length() > 48_000) text = text.substring(0,48_000) + "\n[truncated]";
        return Map.of("isError",failed,"content",List.of(Map.of("type","text","text",text)));
    }

    private Path resolve(String path) throws IOException {
        Path result = root.resolve(path).normalize().toRealPath();
        if (!result.startsWith(root)) throw new IOException("Path outside configured workspace");
        return result;
    }

    private String call(String name, JsonNode args) throws IOException {

        String query = args.path("query").asText();
        return switch (name) {
            case "scenario_report" -> {
                Path file = resolve(Path.of(args.get("run").asText()).resolve("report.txt").toString());
                try (var reader = Files.newBufferedReader(file)) {
                    char[] data = new char[48_001];
                    int length = 0;
                    while (length < data.length) {
                        int count = reader.read(data,length,data.length-length);
                        if (count < 0) break;
                        length += count;
                    }
                    yield new String(data,0,length);
                }
            }
            case "trace" -> {
                var recording = TraceRecording.read(resolve(args.get("file").asText()));
                var snapshot = BehaviorSnapshot.capture(recording,args.get("traceId").longValue(),null);
                yield JSON.writeValueAsString(Map.of("problems",recording.problems,"snapshot",snapshot));
            }
            case "behavior_diff" -> BehaviorSnapshot.compare(BehaviorSnapshot.load(resolve(args.get("before").asText())),
                    BehaviorSnapshot.load(resolve(args.get("after").asText())));
            case "impact" -> ImpactAnalysis.compare(resolve(args.get("module").asText()),"HEAD",null);
            case "project" -> {
                var report = ProjectIndex.open(resolve(args.get("module").asText()),List.of(),List.of());
                yield JSON.writeValueAsString(Map.of("types",report.types.size(),"methods",report.methods.size(),
                        "endpoints",report.endpoints,"diagnostics",report.diagnostics));
            }
            case "flow" -> {
                var report = ProjectIndex.open(resolve(args.get("module").asText()),List.of(),List.of());
                var explorer = new FlowExplorer(report);
                var matches = explorer.selectStarts(query);
                yield "Potential static flow | diagnostics=" + report.diagnostics.size() + "\n" + (matches.size() == 1
                        ? explorer.tree(matches.getFirst(),3,TreeDisplay.full()) : "Matching starts: " + matches);
            }
            case "callers" -> {
                var report = ProjectIndex.open(resolve(args.get("module").asText()),List.of(),List.of());
                var explorer = new CallerExplorer(report);
                var matches = explorer.select(query);
                yield "Potential static callers | diagnostics=" + report.diagnostics.size() + "\n" + (matches.size() == 1
                        ? explorer.tree(matches.getFirst(),3) : "Matching methods: " + matches);
            }
            default -> throw new IllegalArgumentException("Unknown tool");
        };
    }
}
