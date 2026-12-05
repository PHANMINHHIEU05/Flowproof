package io.flowproof.analysis;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CallerExplorerTest {
    @Test void reversesCallsAndLabelsInterfaceDispatchEndpointsCyclesAndDepth() {
        var report = new AnalysisReport();
        var target = new AnalysisReport.Method("StoreImpl.save()", "void", "StoreImpl.java:3", List.of());
        report.methods.add(target);
        report.methods.add(new AnalysisReport.Method("StoreImpl.save(int)", "void", "StoreImpl.java:4", List.of()));
        report.methods.add(new AnalysisReport.Method("StoreImpl.saveAll()", "void", "StoreImpl.java:5", List.of()));
        report.implementations.add(new AnalysisReport.Implementation("Store.save()", target.signature()));
        report.calls.add(new AnalysisReport.Call("Service.create()", "store.save()", "Store.save()", "Service.java:5"));
        report.calls.add(new AnalysisReport.Call("Controller.create()", "service.create()", "Service.create()", "Controller.java:9"));
        report.calls.add(new AnalysisReport.Call("Service.create()", "controller.create()", "Controller.create()", "Service.java:6"));
        report.calls.add(new AnalysisReport.Call("Numeric.create()", "store.save(1)", "StoreImpl.save(int)", "Numeric.java:1"));
        report.calls.add(new AnalysisReport.Call("Unknown.create()", "store.save()", null, "Unknown.java:1"));
        report.endpoints.add(new AnalysisReport.Endpoint("POST", "/create", "Controller.create()"));
        var explorer = new CallerExplorer(report);
        assertEquals(2, explorer.select("StoreImpl.save").size());
        assertEquals(List.of(target), explorer.select("StoreImpl.save()"));
        assertTrue(explorer.select("missing").isEmpty());
        String tree = explorer.tree(target, 4);
        assertTrue(tree.contains("<- Service.create()  [call: Service.java:5] [via interface: Store.save(); potential dispatch]"));
        assertTrue(tree.contains("[endpoint: POST /create]"));
        assertTrue(tree.contains("[cycle]"));
        assertFalse(tree.contains("Numeric.create()"));
        assertFalse(tree.contains("Unknown.create()"));
        String shallow = explorer.tree(target, 1);
        assertTrue(shallow.contains("[depth limit]"));
        assertFalse(shallow.contains("<- Controller.create()"));
    }

    @Test void reportsMissingEvidenceWhenNoResolvedCallerExists() {
        var method = new AnalysisReport.Method("Unused.run()", "void", "Unused.java:1", List.of());
        var report = new AnalysisReport();
        report.methods.add(method);
        assertTrue(new CallerExplorer(report).tree(method, 3)
                .contains("Chưa tìm thấy caller đã phân giải trong source đã chọn."));
    }
}
