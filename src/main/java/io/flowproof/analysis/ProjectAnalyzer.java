package io.flowproof.analysis;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.stmt.ThrowStmt;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.*;
import io.flowproof.scanner.ProjectScanner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.IdentityHashMap;

public final class ProjectAnalyzer {
    public AnalysisReport analyze(Path root) throws IOException {
        return analyze(root, List.of(), List.of());
    }

    public AnalysisReport analyze(Path root, List<Path> extraSources, List<Path> jars) throws IOException {
        return analyze(root, extraSources, jars, Scope.ALL, "", 0);
    }

    /** Phân giải từ endpoint hoặc method được chọn, trong độ sâu người dùng yêu cầu. */
    public AnalysisReport analyzeFlow(Path root, List<Path> extraSources, List<Path> jars,
                                      String filter, int depth) throws IOException {
        if (depth < 1 || depth > 10) throw new IllegalArgumentException("Độ sâu phải từ 1 đến 10.");
        return analyze(root, extraSources, jars, Scope.FLOW, filter, depth);
    }

    public AnalysisReport analyzeEndpoints(Path root, List<Path> extraSources, List<Path> jars) throws IOException {
        return analyze(root, extraSources, jars, Scope.ENDPOINTS, "", 0);
    }

    public AnalysisReport analyzeCallers(Path root, List<Path> extraSources, List<Path> jars,
                                         String filter, int depth) throws IOException {
        if (depth < 1 || depth > 10) throw new IllegalArgumentException("Độ sâu phải từ 1 đến 10.");
        return analyze(root, extraSources, jars, Scope.CALLERS, filter, depth);
    }

    private enum Scope { ALL, ENDPOINTS, FLOW, CALLERS }

    private record SourceMethod(String signature, MethodDeclaration node, Path file) {}
    private record PendingMethod(String signature, int remaining) {}
    private record SourceCall(String caller, MethodCallExpr node, Path file) {}

    private AnalysisReport analyze(Path root, List<Path> extraSources, List<Path> jars,
                                   Scope scope, String filter, int depth) throws IOException {
        var scanner = new ProjectScanner();
        var files = new LinkedHashSet<>(scanner.scan(root));
        root = root.toRealPath();
        var language = ParserConfiguration.LanguageLevel.JAVA_21;
        var sources = new LinkedHashSet<Path>();
        sources.add(root.resolve("src/main/java"));
        for (Path source : extraSources) {
            // Đọc thân method ở source bổ sung để flow có thể đi tiếp qua module khác.
            var sourceFiles = scanner.scanSource(source);
            if (sources.add(source.toRealPath())) {
                for (Path file : sourceFiles) files.add(file.toRealPath());
            }
        }
        var solver = new CombinedTypeSolver(new ReflectionTypeSolver());
        for (Path source : sources) {
            solver.add(new JavaParserTypeSolver(source, new ParserConfiguration().setLanguageLevel(language)));
        }
        // Source được ưu tiên trước JAR để không dùng nhầm metadata của bản build cũ.
        // JarTypeSolver đọc bytecode, không chạy code của ứng dụng được phân tích.
        for (Path jar : new LinkedHashSet<>(jars)) solver.add(new JarTypeSolver(jar));
        var parser = new JavaParser(new ParserConfiguration().setLanguageLevel(language)
                .setSymbolResolver(new JavaSymbolSolver(solver)));
        var report = new AnalysisReport();
        var methods = new LinkedHashMap<String, SourceMethod>();
        for (Path file : files) {
            Path relative = root.relativize(file);
            var result = parser.parse(file);
            if (!result.isSuccessful()) {
                report.diagnostics.add(relative + ": " + result.getProblems());
                continue;
            }
            var unit = result.getResult().orElseThrow();
            for (var type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
                // Chỉ lập chỉ mục kiểu có tên đầy đủ (cấp file hoặc kiểu thành viên).
                if (type.getFullyQualifiedName().isEmpty()) continue;
                analyzeType(type, relative, report, methods);
            }
        }
        switch (scope) {
            case ALL -> methods.values().forEach(method -> analyzeCalls(method, report));
            case FLOW -> analyzeReachable(filter, depth, methods, report);
            case CALLERS -> analyzeIncoming(filter, depth, methods, report);
            case ENDPOINTS -> { /* Endpoint chỉ cần thông tin khai báo. */ }
        }
        return report;
    }

    private void analyzeType(ClassOrInterfaceDeclaration type, Path file, AnalysisReport report,
                             Map<String, SourceMethod> methods) {
        String owner = type.getFullyQualifiedName().orElseThrow();
        var parents = new ArrayList<String>();
        type.getExtendedTypes().forEach(t -> parents.add(t.toString()));
        type.getImplementedTypes().forEach(t -> parents.add(t.toString()));
        var fields = type.getFields().stream().flatMap(f -> f.getVariables().stream())
                .map(v -> v.getType() + " " + v.getName()).toList();
        report.types.add(new AnalysisReport.Type(owner, type.isInterface() ? "interface" : "class",
                location(file, type), type.getAnnotations().stream().map(Object::toString).toList(), parents, fields));
        List<ResolvedReferenceType> ancestors = List.of();
        if (!type.isInterface() && (!type.getImplementedTypes().isEmpty() || !type.getExtendedTypes().isEmpty())) {
            try {
                ancestors = type.resolve().getAllAncestors();
            } catch (RuntimeException failure) {
                report.diagnostics.add(location(file, type) + ": chưa phân giải hierarchy: " + reason(failure));
            }
        }
        for (var method : type.getMethods()) {
            String signature;
            try {
                signature = method.resolve().getQualifiedSignature();
            } catch (RuntimeException resolutionFailure) {
                signature = owner + "." + method.getSignature().asString();
                report.diagnostics.add(location(file, method) + ": dùng chữ ký từ source: " + signature
                        + " (" + reason(resolutionFailure) + ")");
            }
            report.methods.add(new AnalysisReport.Method(signature, method.getTypeAsString(), location(file, method),
                    method.getAnnotations().stream().map(Object::toString).toList()));
            SpringMappings.collect(type, method, signature, report);
            collectImplementations(method, signature, ancestors, report);
            methods.put(signature, new SourceMethod(signature, method, file));
            if (method.findAll(MethodCallExpr.class).stream().anyMatch(call -> belongsTo(call, method))) {
                report.methodsWithCalls.add(signature);
            }
            if (method.findAll(Node.class).stream().anyMatch(node -> (node instanceof ReturnStmt || node instanceof ThrowStmt)
                    && belongsTo(node, method))) {
                report.methodsWithExits.add(signature);
            }
        }
    }

    private void analyzeCalls(SourceMethod method, AnalysisReport report) {
        var contextAnalyzer = new CallContextAnalyzer();
        // PREORDER cho phép đặt return/throw trước các lời gọi trong biểu thức của nó.
        method.node().walk(Node.TreeTraversal.PREORDER, node -> {
            if (node instanceof MethodCallExpr call && belongsTo(call, method.node())) {
                var resolved = resolveCall(new SourceCall(method.signature(), call, method.file()));
                report.calls.add(resolved);
                report.flowSteps.add(resolved);
            } else if ((node instanceof ReturnStmt || node instanceof ThrowStmt) && belongsTo(node, method.node())) {
                var frame = contextAnalyzer.exitFrame(node, method.file());
                report.flowSteps.add(new AnalysisReport.Exit(method.signature(), frame.description(), frame.location(),
                        contextAnalyzer.describeNode(node, method.file()), frame));
            }
        });
    }

    private AnalysisReport.Call resolveCall(SourceCall source) {
        String target = null;
        String reason = null;
        try {
            target = source.node().resolve().getQualifiedSignature();
        } catch (RuntimeException resolutionFailure) {
            reason = reason(resolutionFailure);
        }
        return new AnalysisReport.Call(source.caller(), source.node().toString(), target,
                location(source.file(), source.node()), reason,
                new CallContextAnalyzer().describe(source.node(), source.file()));
    }

    private void analyzeIncoming(String filter, int depth, Map<String, SourceMethod> methods, AnalysisReport report) {
        var explorer = new CallerExplorer(report);
        var matches = explorer.select(filter);
        if (matches.size() != 1) return;

        // Tên lời gọi là bộ lọc ứng viên. Chỉ chữ ký từ SymbolSolver mới xác nhận quan hệ caller.
        var sitesByName = new LinkedHashMap<String, List<SourceCall>>();
        for (SourceMethod method : methods.values()) {
            for (var call : method.node().findAll(MethodCallExpr.class)) {
                if (belongsTo(call, method.node())) {
                    sitesByName.computeIfAbsent(call.getNameAsString(), key -> new ArrayList<>())
                            .add(new SourceCall(method.signature(), call, method.file()));
                }
            }
        }
        // Node AST dùng identity để hai lời gọi giống văn bản vẫn giữ được vị trí riêng.
        var resolved = new IdentityHashMap<MethodCallExpr, AnalysisReport.Call>();
        var visited = new LinkedHashSet<String>();
        var queue = new ArrayDeque<PendingMethod>();
        queue.add(new PendingMethod(matches.getFirst().signature(), depth));
        while (!queue.isEmpty()) {
            var pending = queue.remove();
            if (!visited.add(pending.signature())) continue;
            var targets = explorer.possibleTargets(pending.signature());
            for (String target : targets) {
                String qualifiedName = target.substring(0, target.indexOf('('));
                String name = qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
                for (SourceCall site : sitesByName.getOrDefault(name, List.of())) {
                    var call = resolved.get(site.node());
                    if (call == null) {
                        call = resolveCall(site);
                        resolved.put(site.node(), call);
                        report.calls.add(call);
                    }
                    if (call.resolved() && targets.contains(call.target()) && pending.remaining() > 1) {
                        queue.add(new PendingMethod(call.caller(), pending.remaining() - 1));
                    }
                }
            }
        }
    }

    private void analyzeReachable(String filter, int depth, Map<String, SourceMethod> methods, AnalysisReport report) {
        var starts = new FlowExplorer(report).selectStarts(filter);
        // Truy vấn mơ hồ được trả về CLI để chọn đúng endpoint hoặc overload trước khi duyệt.
        if (starts.size() != 1) return;
        var queue = new ArrayDeque<PendingMethod>();
        var visited = new LinkedHashSet<String>();
        queue.add(new PendingMethod(starts.getFirst().method(), depth));
        var implementations = new LinkedHashMap<String, List<String>>();
        report.implementations.forEach(i -> implementations.computeIfAbsent(i.declaration(), key -> new ArrayList<>()).add(i.method()));
        while (!queue.isEmpty()) {
            var pending = queue.remove();
            var source = methods.get(pending.signature());
            // BFS thăm method ở khoảng cách ngắn nhất trước, tránh phân giải lại khi có vòng lặp.
            if (source == null || !visited.add(pending.signature())) continue;
            int firstCall = report.calls.size();
            analyzeCalls(source, report);
            if (pending.remaining() == 1) continue;
            for (var call : report.calls.subList(firstCall, report.calls.size())) {
                if (!call.resolved()) continue;
                queue.add(new PendingMethod(call.target(), pending.remaining() - 1));
                for (String implementation : implementations.getOrDefault(call.target(), List.of())) {
                    queue.add(new PendingMethod(implementation, pending.remaining() - 1));
                }
            }
        }
    }

    private void collectImplementations(MethodDeclaration method, String signature,
                                        List<ResolvedReferenceType> ancestors, AnalysisReport report) {
        if (method.isStatic() || !method.isPublic() || method.getBody().isEmpty()) return;
        try {
            String parameters = method.resolve().getSignature();
            for (var ancestor : ancestors) {
                if (!ancestor.getTypeDeclaration().orElseThrow().isInterface()) continue;
                for (var inherited : ancestor.getDeclaredMethods()) {
                    // So chữ ký đã phân giải gồm kiểu tham số, tránh nối nhầm overload cùng tên.
                    if (!inherited.getDeclaration().isStatic() && inherited.getSignature().equals(parameters)) {
                        report.implementations.add(new AnalysisReport.Implementation(
                                inherited.getDeclaration().getQualifiedSignature(), signature));
                    }
                }
            }
        } catch (RuntimeException failure) {
            report.diagnostics.add(signature + ": chưa phân giải override: " + reason(failure));
        }
    }

    private String reason(RuntimeException failure) {
        String message = failure.getClass().getSimpleName() + ": " + failure.getMessage();
        message = message.replaceAll("[\\r\\n]+", " ");
        return message.length() > 240 ? message.substring(0, 240) + "…" : message;
    }

    private boolean belongsTo(Node child, MethodDeclaration method) {
        // Method của class lồng nhau có caller riêng. Đối số của new X(expr) vẫn thuộc caller ngoài.
        for (Node node = child; node != method; node = node.getParentNode().orElseThrow()) {
            if (node instanceof BodyDeclaration<?>) return false;
        }
        return true;
    }

    private String location(Path file, Node node) {
        return file + ":" + node.getBegin().orElseThrow().line;
    }
}
