package io.flowproof.analysis;

import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.*;
import java.util.*;

final class SpringMappings {
    private static final String WEB = "org.springframework.web.bind.annotation.";
    private static final Map<String, String> VERBS = Map.of("GetMapping", "GET", "PostMapping", "POST",
            "PatchMapping", "PATCH", "PutMapping", "PUT", "DeleteMapping", "DELETE");

    static void collect(ClassOrInterfaceDeclaration type, MethodDeclaration method, String handler, AnalysisReport report) {
        if (type.getAnnotations().stream().noneMatch(a -> matches(a, WEB + "RestController")
                || matches(a, "org.springframework.stereotype.Controller"))) return;
        var base = type.getAnnotations().stream().filter(a -> matches(a, WEB + "RequestMapping")).findFirst();
        for (var annotation : method.getAnnotations()) {
            String name = annotation.getName().getIdentifier();
            if (!(VERBS.containsKey(name) || name.equals("RequestMapping")) || !matches(annotation, WEB + name)) continue;
            try {
                var prefixes = base.map(SpringMappings::paths).orElse(List.of(""));
                var suffixes = paths(annotation);
                var verbs = new LinkedHashSet<String>();
                base.ifPresent(a -> verbs.addAll(requestMethods(a)));
                if (VERBS.containsKey(name)) verbs.add(VERBS.get(name));
                else verbs.addAll(requestMethods(annotation));
                if (verbs.isEmpty()) verbs.add("ANY");
                for (var prefix : prefixes) for (var suffix : suffixes) for (var verb : verbs) {
                    String path = ("/" + prefix + "/" + suffix).replaceAll("/+", "/");
                    if (suffix.isEmpty() && !prefix.endsWith("/") && path.length() > 1)
                        path = path.substring(0, path.length() - 1);
                    report.endpoints.add(new AnalysisReport.Endpoint(verb, path, handler));
                }
            } catch (IllegalArgumentException unsupported) {
                report.diagnostics.add(handler + ": mapping chưa phân giải: " + annotation);
            }
        }
    }

    // Kiểm tra import để annotation trùng tên ở thư viện khác không tạo endpoint giả.
    private static boolean matches(AnnotationExpr annotation, String qualified) {
        String name = annotation.getNameAsString();
        if (name.contains(".")) return name.equals(qualified);
        if (!qualified.endsWith("." + name)) return false;
        var imports = annotation.findCompilationUnit().orElseThrow().getImports();
        var explicit = imports.stream().filter(i -> !i.isAsterisk() && i.getName().getIdentifier().equals(name)).findFirst();
        return explicit.map(i -> i.getNameAsString().equals(qualified)).orElseGet(() -> imports.stream()
                .anyMatch(i -> i.isAsterisk() && qualified.equals(i.getNameAsString() + "." + name)));
    }

    private static List<Expression> values(AnnotationExpr a, Set<String> keys) {
        Expression value = null;
        if (a.isSingleMemberAnnotationExpr() && keys.contains("value"))
            value = a.asSingleMemberAnnotationExpr().getMemberValue();
        if (a.isNormalAnnotationExpr())
            value = a.asNormalAnnotationExpr().getPairs().stream().filter(p -> keys.contains(p.getNameAsString()))
                    .map(MemberValuePair::getValue).findFirst().orElse(null);
        if (value == null) return List.of();
        return value.isArrayInitializerExpr() ? value.asArrayInitializerExpr().getValues() : List.of(value);
    }

    private static List<String> paths(AnnotationExpr a) {
        var paths = new ArrayList<String>();
        for (var expr : values(a, Set.of("value", "path"))) {
            if (!expr.isStringLiteralExpr()) throw new IllegalArgumentException();
            String path = expr.asStringLiteralExpr().asString();
            if (path.contains("${") || path.contains("#{")) throw new IllegalArgumentException();
            paths.add(path);
        }
        return paths.isEmpty() ? List.of("") : paths;
    }

    private static List<String> requestMethods(AnnotationExpr a) {
        return values(a, Set.of("method")).stream().map(e -> {
            if (e.isFieldAccessExpr()) return e.asFieldAccessExpr().getNameAsString();
            if (e.isNameExpr()) return e.asNameExpr().getNameAsString();
            throw new IllegalArgumentException();
        }).toList();
    }
}
