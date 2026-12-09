package io.flowproof.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashSet;

// Mỗi Call là một cạnh có hướng tại một vị trí gọi cụ thể trong mã nguồn.
public final class AnalysisReport {
    public record Type(String name, String kind, String location, List<String> annotations,
                       List<String> parents, List<String> fields) {}
    public record Method(String signature, String returnType, String location, List<String> annotations) {}
    public record Endpoint(String verb, String path, String handler) {}
    public record CallContext(String kind, String description, String location) {}
    public sealed interface FlowStep permits Call, Exit {
        String caller();
        List<CallContext> contexts();
    }
    public record Exit(String caller, String description, String location,
                       List<CallContext> contexts, CallContext frame) implements FlowStep {
        public Exit {
            contexts = List.copyOf(contexts);
        }
    }
    public record Call(String caller, String expression, String target, String location, String reason,
                       List<CallContext> contexts) implements FlowStep {
        public Call {
            contexts = List.copyOf(contexts);
        }

        public Call(String caller, String expression, String target, String location) {
            this(caller, expression, target, location, null, List.of());
        }

        public Call(String caller, String expression, String target, String location, String reason) {
            this(caller, expression, target, location, reason, List.of());
        }

        public boolean resolved() { return target != null; }
    }
    // Quan hệ override tĩnh. Spring có thể chọn một implementation khác tại runtime.
    public record Implementation(String declaration, String method) {}

    public record SpringBoundary(String annotation, String location) {}
    public final java.util.Map<String, List<SpringBoundary>> springBoundaries = new java.util.HashMap<>();

    public final java.util.Map<String, String> typeContexts = new java.util.HashMap<>();
    public final java.util.Map<String, String> methodDefinitions = new java.util.HashMap<>();
    public final List<Type> types = new ArrayList<>();
    public final List<Method> methods = new ArrayList<>();
    public final List<Endpoint> endpoints = new ArrayList<>();
    public final List<Call> calls = new ArrayList<>();
    // Thứ tự duyệt AST cho phần trình bày; không đại diện thứ tự chạy của Java/callback.
    public final List<FlowStep> flowSteps = new ArrayList<>();
    public final List<Implementation> implementations = new ArrayList<>();
    public final Set<String> methodsWithCalls = new LinkedHashSet<>();
    public final Set<String> methodsWithExits = new LinkedHashSet<>();
    public final List<String> diagnostics = new ArrayList<>();
}
