package io.flowproof.analysis;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.*;
import io.flowproof.scanner.ProjectScanner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;

public final class ProjectAnalyzer {
    public AnalysisReport analyze(Path root) throws IOException {
        var files = new ProjectScanner().scan(root);
        root = root.toRealPath();
        var language = ParserConfiguration.LanguageLevel.JAVA_21;
        TypeSolver solver = new CombinedTypeSolver(new ReflectionTypeSolver(),
                new JavaParserTypeSolver(root.resolve("src/main/java"),
                        new ParserConfiguration().setLanguageLevel(language)));
        var parser = new JavaParser(new ParserConfiguration().setLanguageLevel(language)
                .setSymbolResolver(new JavaSymbolSolver(solver)));
        var report = new AnalysisReport();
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
                analyzeType(type, relative, report);
            }
        }
        return report;
    }

    private void analyzeType(ClassOrInterfaceDeclaration type, Path file, AnalysisReport report) {
        String owner = type.getFullyQualifiedName().orElseThrow();
        var parents = new ArrayList<String>();
        type.getExtendedTypes().forEach(t -> parents.add(t.toString()));
        type.getImplementedTypes().forEach(t -> parents.add(t.toString()));
        var fields = type.getFields().stream().flatMap(f -> f.getVariables().stream())
                .map(v -> v.getType() + " " + v.getName()).toList();
        report.types.add(new AnalysisReport.Type(owner, type.isInterface() ? "interface" : "class",
                location(file, type), type.getAnnotations().stream().map(Object::toString).toList(), parents, fields));
        for (var method : type.getMethods()) {
            String signature;
            try {
                signature = method.resolve().getQualifiedSignature();
            } catch (RuntimeException resolutionFailure) {
                signature = owner + "." + method.getSignature().asString();
                report.diagnostics.add(location(file, method) + ": dùng chữ ký từ source: " + signature);
            }
            report.methods.add(new AnalysisReport.Method(signature, method.getTypeAsString(), location(file, method),
                    method.getAnnotations().stream().map(Object::toString).toList()));
            SpringMappings.collect(type, method, signature, report);
            for (var call : method.findAll(MethodCallExpr.class)) {
                if (!belongsTo(call, method)) continue;
                String target = null;
                try {
                    target = call.resolve().getQualifiedSignature();
                } catch (RuntimeException resolutionFailure) {
                    // Giữ cạnh chưa phân giải để người đọc thấy giới hạn của classpath.
                }
                report.calls.add(new AnalysisReport.Call(signature, call.toString(), target, location(file, call)));
            }
        }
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
