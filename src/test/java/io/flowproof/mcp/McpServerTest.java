package io.flowproof.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class McpServerTest {
    @TempDir Path directory;

    @Test void negotiatesListsReadsEvidenceAndRejectsEscapes() throws Exception {
        var root = Files.createDirectory(directory.resolve("workspace"));
        Files.createDirectories(root.resolve("run"));
        Files.writeString(root.resolve("run/report.txt"),"PASS case HTTP expected=503 actual=503");
        Files.writeString(directory.resolve("report.txt"),"outside");
        String messages = """
                {"jsonrpc":"2.0","id":1,"method":"tools/list"}
                {"jsonrpc":"2.0","id":2,"method":"initialize","params":{"protocolVersion":"2025-06-18","clientInfo":{"name":"test","version":"1"},"capabilities":{}}}
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                {"jsonrpc":"2.0","id":3,"method":"tools/list"}
                {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"scenario_report","arguments":{"run":"run"}}}
                {"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"scenario_report","arguments":{"run":".."}}}
                {"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"trace","arguments":{"file":"x","traceId":0}}}
                invalid
                """;
        var output = new ByteArrayOutputStream();
        new McpServer(root).serve(new ByteArrayInputStream(messages.getBytes(StandardCharsets.UTF_8)),output);
        var lines = output.toString(StandardCharsets.UTF_8).lines().toList();
        var json = new ObjectMapper();
        assertEquals(7,lines.size());
        assertEquals(-32002,json.readTree(lines.get(0)).at("/error/code").asInt());
        assertEquals(7,json.readTree(lines.get(2)).at("/result/tools").size());
        assertTrue(json.readTree(lines.get(3)).at("/result/content/0/text").asText().contains("expected=503"));
        assertTrue(json.readTree(lines.get(4)).at("/result/isError").asBoolean());
        assertEquals(-32602,json.readTree(lines.get(5)).at("/error/code").asInt());
        assertEquals(-32700,json.readTree(lines.get(6)).at("/error/code").asInt());
    }
}
