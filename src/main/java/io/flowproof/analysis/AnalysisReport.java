package io.flowproof.analysis;

import java.util.ArrayList;
import java.util.List;

// Mỗi Call là một cạnh có hướng tại một vị trí gọi cụ thể trong mã nguồn.
public final class AnalysisReport {
    public record Type(String name, String kind, String location, List<String> annotations,
                       List<String> parents, List<String> fields) {}
    public record Method(String signature, String returnType, String location, List<String> annotations) {}
    public record Endpoint(String verb, String path, String handler) {}
    public record Call(String caller, String expression, String target, String location) {
        public boolean resolved() { return target != null; }
    }

    public final List<Type> types = new ArrayList<>();
    public final List<Method> methods = new ArrayList<>();
    public final List<Endpoint> endpoints = new ArrayList<>();
    public final List<Call> calls = new ArrayList<>();
    public final List<String> diagnostics = new ArrayList<>();
}
