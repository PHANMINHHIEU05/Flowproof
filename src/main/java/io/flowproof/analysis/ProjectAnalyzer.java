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

    public AnalysisReport analyzeBehavior(Path root, List<Path> sources, List<Path> jars,
                                         java.util.Set<String> observed) throws IOException {
        return analyze(root, sources, jars, Scope.ALL, "", 0, observed);
    }

    public AnalysisReport analyzeImpact(Path root) throws IOException {
        return analyze(root, List.of(), List.of(), Scope.IMPACT, "", 0);
    }

    private enum Scope { IMPACT, ALL, ENDPOINTS, FLOW, CALLERS }

    private record SourceMethod(String signature, MethodDeclaration node, Path file) {}
    private record PendingMethod(String signature, int remaining) {}
    private record SourceCall(String caller, MethodCallExpr node, Path file) {}

    private AnalysisReport analyze(Path root, List<Path> extraSources, List<Path> jars,
                                   Scope scope, String filter, int depth) throws IOException {
        return analyze(root, extraSources, jars, scope, filter, depth, null);
    }

    private AnalysisReport analyze(Path root, List<Path> extraSources, List<Path> jars,
                                  Scope scope, String filter, int depth, java.util.Set<String> observed) throws IOException {
        return analyze(root, extraSources, jars, scope, filter, depth, observed, null);
    }

    AnalysisReport analyzeIndexed(Path root,List<Path> sources,List<Path> jars,MethodReuse reuse) throws IOException {
        return analyze(root,sources,jars,Scope.ALL,"",0,null,reuse);
    }

    private AnalysisReport analyze(Path root, List<Path> extraSources, List<Path> jars, Scope scope,
                                   String filter, int depth, java.util.Set<String> observed, MethodReuse reuse) throws IOException {
        long started = System.nanoTime(), parseNanos = 0;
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
        long scanned = System.nanoTime();
        var solver = new CombinedTypeSolver(new ReflectionTypeSolver() {
            @Override protected boolean filterName(String name) {
                return super.filterName(name) || name.startsWith("com.sun.net.httpserver.");
            }
        });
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
            long parseStart = System.nanoTime();
            var result = parser.parse(file);
            parseNanos += System.nanoTime()-parseStart;
            if (!result.isSuccessful()) {
                if (reuse != null) reuse.current.safe = false;
                report.diagnostics.add(relative + ": " + result.getProblems());
                continue;
            }
            var unit = result.getResult().orElseThrow();
            if (reuse != null) reuse.inspectFile(relative, unit);
            for (var type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
                // Chỉ lập chỉ mục kiểu có tên đầy đủ (cấp file hoặc kiểu thành viên).
                if (type.getFullyQualifiedName().isEmpty()) continue;
                analyzeType(type, relative, report, methods, observed, scope == Scope.IMPACT);
            }
        }
        if (reuse != null) {
            if (methods.size() != report.methods.size()) reuse.current.safe = false;
            for (var m : methods.values()) reuse.inspectMethod(m.signature(),m.file(),m.node());
        }
        long indexed = System.nanoTime();
        switch (scope) {
            case ALL, IMPACT -> methods.values().stream().filter(m -> observed == null || observed.contains(m.signature().replace('$', '.'))).forEach(method -> {
                if (reuse == null || !reuse.copy(method.signature(),report)) analyzeCalls(method, report);
            });
            case FLOW -> analyzeReachable(filter, depth, methods, report);
            case CALLERS -> analyzeIncoming(filter, depth, methods, report);
            case ENDPOINTS -> { /* Endpoint chỉ cần thông tin khai báo. */ }
        }
        if (scope == Scope.ALL && observed == null) java.util.logging.Logger.getLogger(ProjectAnalyzer.class.getName())
                .info("files=" + files.size() + " scan_ms=" + (scanned-started)/1_000_000
                        + " parse_ms=" + parseNanos/1_000_000 + " metadata_ms=" + (indexed-scanned-parseNanos)/1_000_000
                        + " calls_ms=" + (System.nanoTime()-indexed)/1_000_000);
        return report;
    }

    private void analyzeType(ClassOrInterfaceDeclaration type, Path file, AnalysisReport report,
                             Map<String, SourceMethod> methods, java.util.Set<String> observed, boolean impact) {
        String owner = type.getFullyQualifiedName().orElseThrow();
        if (impact) {
            // Tách thay đổi context (field, annotation, import...) khỏi thay đổi thân method.
            var context = type.clone();
            context.getMembers().removeIf(member -> member instanceof MethodDeclaration || member instanceof TypeDeclaration<?>);
            report.typeContexts.put(owner, type.findCompilationUnit().orElseThrow().getImports() + "\n" + context);
        }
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
            if (impact) report.methodDefinitions.put(signature, method.toString());
            report.methods.add(new AnalysisReport.Method(signature, method.getTypeAsString(), location(file, method),
                    method.getAnnotations().stream().map(Object::toString).toList()));
            if (observed != null && observed.contains(signature.replace('$', '.')))
                collectSpringBoundaries(type, method, signature, file, report);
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

    private void collectSpringBoundaries(ClassOrInterfaceDeclaration type, MethodDeclaration method,
                                                String signature, Path file, AnalysisReport report) {
        var boundaries = new ArrayList<AnalysisReport.SpringBoundary>();
        for (var declaration : List.<BodyDeclaration<?>>of(type, method)) {
            for (var annotation : declaration.getAnnotations()) {
                String name = annotation.getNameAsString();
                for (String spring : List.of("org.springframework.transaction.annotation.Transactional",
                        "org.springframework.scheduling.annotation.Async")) {
                    boolean imported = spring.endsWith("." + name) && type.findCompilationUnit().orElseThrow()
                            .getImports().stream().anyMatch(i -> !i.isAsterisk() && i.getNameAsString().equals(spring));
                    if (spring.equals(name) || imported) boundaries.add(new AnalysisReport.SpringBoundary(
                            spring, location(file, annotation)));
                }
            }
        }
        if (!boundaries.isEmpty()) report.springBoundaries.put(signature, boundaries);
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
        // JavaParser trả về tập method không có thứ tự; xử lý từng ứng viên độc lập.
        var matched = new java.util.TreeSet<String>();
        var problems = new java.util.TreeSet<String>();
        try {
            String parameters = method.resolve().getSignature();
            for (var ancestor : ancestors) {
                if (!ancestor.getTypeDeclaration().orElseThrow().isInterface()) continue;
                java.util.Set<com.github.javaparser.resolution.MethodUsage> inheritedMethods;
                try {
                    inheritedMethods = ancestor.getDeclaredMethods();
                } catch (RuntimeException failure) {
                    problems.add(ancestor.getQualifiedName() + ": không đọc được tập method ("
                            + failure.getClass().getSimpleName() + ")");
                    continue;
                }
                for (var inherited : inheritedMethods) {
                    var declaration = inherited.getDeclaration();
                    if (!declaration.getName().equals(method.getNameAsString()) || declaration.isStatic()) continue;
                    try {
                        if (inherited.getSignature().equals(parameters)) matched.add(declaration.getQualifiedSignature());
                    } catch (RuntimeException failure) {
                        problems.add(reason(failure));
                    }
                }
            }
        } catch (RuntimeException failure) {
            problems.add(reason(failure));
        }
        matched.forEach(target -> report.implementations.add(new AnalysisReport.Implementation(target, signature)));
        problems.forEach(problem -> report.diagnostics.add(signature + ": chưa phân giải override: " + problem));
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
