package io.flowproof.runtime;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BehaviorReportTest {
    @Test void countsCallsRecursiveEdgesAndExceptionalExitsWithinSelectedTrace() throws Exception {
        var root = call(1, 0, "(I)V");
        var recursive = call(2, 1, "(I)V");
        var overload = call(3, 1, "(Ljava/lang/String;)V");
        overload.exception = "java.lang.IllegalStateException";
        String report = BehaviorReport.render(1, List.of(root, recursive, overload), Map.of(
                "app.Sample.run(int)", "Sample.java:2", "app.Sample.run(java.lang.String)", "Sample.java:3",
                "app.Sample.work()", "Sample.java:4", "app.Other.work()", "Other.java:2"));
        assertTrue(report.contains("app.Sample.run(int) | entries=2 | source=Sample.java:2"));
        assertTrue(report.contains("entries=1 | source=Sample.java:3 | throws java.lang.IllegalStateException x1"));
        assertTrue(report.contains("app.Sample.run(int) -> app.Sample.run(int) x1"));
        assertTrue(report.contains("not observed in selected trace: app.Sample.work()"));
        assertFalse(report.contains("app.Other"));
    }

    private TraceRecording.Span call(int id, int parent, String descriptor) throws Exception {
        return new TraceRecording.Span(Map.of("spanId", Integer.toString(id), "traceId", "1",
                "parentId", Integer.toString(parent), "threadId", "1", "timeNanos", "0",
                "threadName", "main", "owner", "app.Sample", "method", "run", "descriptor", descriptor));
    }
}
