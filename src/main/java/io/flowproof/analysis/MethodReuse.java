package io.flowproof.analysis;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.stmt.BlockStmt;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.*;
import java.util.*;
import java.util.stream.Collectors;

/** Tái sử dụng cạnh theo caller. Metadata và cảnh báo khai báo luôn lấy từ lần parse hiện tại. */
final class MethodReuse {
    static final class State {
        public boolean safe = true;
        public Map<String,String> declarations = new TreeMap<>();
        public Map<String,String> methods = new TreeMap<>();
    }

    final State current = new State();
    private final State previous;
    private final Map<String,List<AnalysisReport.FlowStep>> steps;
    private Boolean compatible;
    int reused, resolved;

    MethodReuse(State previous, AnalysisReport report) {
        this.previous = previous;
        steps = report == null ? Map.of() : report.flowSteps.stream().collect(
                Collectors.groupingBy(AnalysisReport.FlowStep::caller));
    }

    void inspectFile(Path file, CompilationUnit unit) {
        // Giữ nguyên imports, trường, constructor, overload và khai báo kiểu.
        var shape = unit.clone();
        for (var method : shape.findAll(MethodDeclaration.class))
            if (method.getBody().isPresent()) method.setBody(new BlockStmt());
        current.declarations.put(file.toString(), hash(shape.toString()));
    }

    void inspectMethod(String signature, Path file, MethodDeclaration method) {
        // Giữ whitespace gốc và cả vị trí bắt đầu để không tái sử dụng số dòng cũ.
        String content = method.getTokenRange().orElseThrow().toString();
        current.methods.put(signature,hash(file + "\n" + method.getRange().orElseThrow() + "\n" + content));
    }

    boolean copy(String signature, AnalysisReport destination) {
        if (compatible == null) compatible = previous != null && current.safe && previous.safe
                && current.declarations.equals(previous.declarations)
                && current.methods.keySet().equals(previous.methods.keySet());
        if (!compatible || !current.methods.get(signature).equals(previous.methods.get(signature))) {
            resolved++;
            return false;
        }
        for (var step : steps.getOrDefault(signature,List.of())) {
            destination.flowSteps.add(step);
            if (step instanceof AnalysisReport.Call call) destination.calls.add(call);
        }
        reused++;
        return true;
    }

    private static String hash(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
