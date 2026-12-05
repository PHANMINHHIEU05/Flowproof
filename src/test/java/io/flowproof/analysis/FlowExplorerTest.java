package io.flowproof.analysis;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FlowExplorerTest {
    @Test void followsOnlySelectedBranchAndStopsAtCyclesAndDepthLimit() {
        var report = new AnalysisReport();
        var endpoint = new AnalysisReport.Endpoint("GET", "/orders", "Orders.list()");
        report.endpoints.add(endpoint);
        report.methods.add(new AnalysisReport.Method("Orders.list()", "void", "Orders.java:2", java.util.List.of()));
        report.calls.add(new AnalysisReport.Call("Orders.list()", "load()", "Store.load()", "Orders.java:3"));
        report.calls.add(new AnalysisReport.Call("Store.load()", "list()", "Orders.list()", "Store.java:4"));
        report.calls.add(new AnalysisReport.Call("Store.load()", "remote()", null, "Store.java:5"));
        var explorer = new FlowExplorer(report);
        assertEquals(java.util.List.of(endpoint), explorer.search("orders.LIST"));
        assertTrue(explorer.search("absent").isEmpty());
        assertFalse(explorer.tree(endpoint, 1).contains("Store.java:4"));
        String tree = explorer.tree(endpoint, 3);
        assertTrue(tree.contains("Orders.list()  [Store.java:4] [cycle]"));
        assertTrue(tree.contains("unresolved: remote()  [Store.java:5]"));
    }
}
