package io.flowproof.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class ProjectAnalyzerTest {
    @Test void linksEndpointAndTypedCallsAcrossFiles() throws Exception {
        var report = new ProjectAnalyzer().analyze(Path.of("src/test/resources/order-sample"));
        assertEquals(3, report.types.size());
        assertEquals(4, report.methods.size());
        assertEquals(1, report.endpoints.size());
        assertEquals(new AnalysisReport.Endpoint("GET", "/orders/{id}", "orders.OrderController.get(long)"),
                report.endpoints.getFirst());
        assertEquals(3, report.calls.size());
        assertTrue(report.calls.stream().anyMatch(c -> c.caller().equals("orders.OrderController.get(long)")
                && "orders.OrderService.find(long)".equals(c.target())));
        assertTrue(report.calls.stream().anyMatch(c -> c.caller().equals("orders.OrderService.find(long)")
                && "orders.Repository.load(long)".equals(c.target())));
        assertTrue(report.calls.stream().anyMatch(c -> !c.resolved()
                && c.caller().equals("orders.OrderService.find(java.lang.String)")));
    }

    @Test void keepsValidFilesAfterParseError(@TempDir Path root) throws Exception {
        Path source = Files.createDirectories(root.resolve("src/main/java"));
        Files.writeString(source.resolve("A.java"), "class A {");
        Files.writeString(source.resolve("B.java"), "class B {}");
        var report = new ProjectAnalyzer().analyze(root);
        assertEquals("B", report.types.getFirst().name());
        assertTrue(report.diagnostics.getFirst().contains("A.java"));
    }
}
