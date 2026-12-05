package io.flowproof.analysis;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class TreeDisplayTest {
    private final AnalysisReport report = new AnalysisReport();

    private void call(String caller, String target) {
        report.calls.add(new AnalysisReport.Call(caller, "expression()", target, "Source.java:10"));
    }

    @Test void shortensGenericTypesAndKeepsFullSignaturesWhenLabelsCollide() {
        String first = "one.Service.load(one.Payload)";
        String second = "two.Service.load(two.Payload)";
        report.methods.add(new AnalysisReport.Method(first, "void", "One.java:1", List.of()));
        report.methods.add(new AnalysisReport.Method(second, "void", "Two.java:1", List.of()));
        var display = TreeDisplay.compact(report, "vn.alert");
        assertEquals(first, display.signature(first));
        assertEquals(second, display.signature(second));
        assertEquals("Worker.process(Map<String, List<Value[]>>, int...)",
                display.signature("pkg.Worker.process(java.util.Map<java.lang.String, java.util.List<pkg.Value[]>>, int...)"));
        assertTrue(display.includes("vn.alert.Service.run()"));
        assertFalse(display.includes("vn.alerting.Service.run()"));
    }

    @Test void filtersFlowAndRetainsUnresolvedCallsAndExternalBridges() {
        var endpoint = new AnalysisReport.Endpoint("POST", "/create", "vn.alert.Controller.create()");
        report.endpoints.add(endpoint);
        call(endpoint.handler(), "java.lang.String.valueOf(java.lang.Object)");
        call(endpoint.handler(), "vn.alerting.Hidden.run()");
        call(endpoint.handler(), "external.Bridge.enter()");
        call("external.Bridge.enter()", "vn.alert.Service.run()");
        call("external.Bridge.enter()", "java.util.List.of()");
        call(endpoint.handler(), "external.Uncertain.run()");
        call("external.Uncertain.run()", null);
        report.calls.add(new AnalysisReport.Call(endpoint.handler(), "missing()", null, "Source.java:11", "unknown type"));
        call(endpoint.handler(), "vn.alert.Worker.run()");
        report.implementations.add(new AnalysisReport.Implementation("vn.alert.Worker.run()", "external.WorkerImpl.run()"));
        var explorer = new FlowExplorer(report);
        String tree = explorer.tree(endpoint, 3, TreeDisplay.compact(report, "vn.alert"));
        assertTrue(tree.contains("Controller.create()"));
        assertTrue(tree.contains("Service.run()"));
        assertTrue(tree.contains("Bridge.enter()  [Source.java:10] [bridge outside package]"));
        assertTrue(tree.contains("Uncertain.run()  [Source.java:10] [bridge outside package]"));
        assertTrue(tree.contains("unresolved: expression()"));
        assertTrue(tree.contains("unresolved: missing()"));
        assertTrue(tree.contains("[ẩn 2 lời gọi ngoài package tại cấp này]"));
        assertTrue(tree.contains("[ẩn 1 implementation ngoài package]"));
        assertFalse(tree.contains("String.valueOf"));
        assertFalse(tree.contains("Hidden.run"));
        assertFalse(tree.contains("List.of"));
        assertTrue(explorer.tree(endpoint, 3).contains("java.lang.String.valueOf(java.lang.Object)"),
                "Lọc hiển thị không được sửa dữ liệu đồ thị.");
    }

    @Test void retainsExternalInterfaceWhenSelectedImplementationIsInPackage() {
        var endpoint = new AnalysisReport.Endpoint("POST", "/create", "vn.alert.Controller.create()");
        call(endpoint.handler(), "external.Contract.run()");
        report.implementations.add(new AnalysisReport.Implementation("external.Contract.run()", "vn.alert.Worker.run()"));
        var tree = new FlowExplorer(report).tree(endpoint, 1, TreeDisplay.compact(report, "vn.alert"));
        assertTrue(tree.contains("Contract.run()  [Source.java:10] [bridge outside package]"));
        assertTrue(tree.contains("potential implementation: Worker.run()"));
    }

    @Test void filtersReverseTreeAndKeepsBridgeAndInterfaceEvidence() {
        var method = new AnalysisReport.Method("vn.alert.StoreImpl.save()", "void", "Store.java:1", List.of());
        report.methods.add(method);
        report.implementations.add(new AnalysisReport.Implementation("external.Store.save()", method.signature()));
        call("external.Bridge.forward()", "external.Store.save()");
        call("vn.alert.Controller.create()", "external.Bridge.forward()");
        call("external.Hidden.run()", method.signature());
        call("vn.alerting.Hidden.run()", method.signature());
        report.endpoints.add(new AnalysisReport.Endpoint("POST", "/create", "vn.alert.Controller.create()"));
        var explorer = new CallerExplorer(report);
        String tree = explorer.tree(method, 3, TreeDisplay.compact(report, "vn.alert"));
        assertTrue(tree.contains("StoreImpl.save()"));
        assertTrue(tree.contains("Bridge.forward()  [call: Source.java:10] [bridge outside package]"));
        assertTrue(tree.contains("[via interface: Store.save(); potential dispatch]"));
        assertTrue(tree.contains("[endpoint: POST /create]"));
        assertTrue(tree.contains("<- Controller.create()"));
        assertTrue(tree.contains("[ẩn 2 lời gọi ngoài package tại cấp này]"));
        assertFalse(tree.contains("Hidden.run"));
    }
}
