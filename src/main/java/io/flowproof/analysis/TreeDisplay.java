package io.flowproof.analysis;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** Quy tắc hiển thị được dùng chung cho flow và callers. Chữ ký gốc vẫn là khóa của đồ thị. */
public final class TreeDisplay {
    private static final Pattern QUALIFIED_TYPE =
            Pattern.compile("(?:[\\p{L}_$][\\p{L}\\p{N}_$]*\\.)+([\\p{L}_$][\\p{L}\\p{N}_$]*)");

    private final String packagePrefix;
    private final boolean compact;
    private final Set<String> ambiguous = new HashSet<>();

    private TreeDisplay(AnalysisReport report, String packagePrefix, boolean compact) {
        this.packagePrefix = packagePrefix;
        this.compact = compact;
        if (!compact) return;

        // Hai chữ ký khác nhau có thể rút gọn thành cùng một nhãn. Khi đó giữ chữ ký đầy đủ.
        var originals = new HashMap<String, String>();
        var signatures = new HashSet<String>();
        report.methods.forEach(m -> signatures.add(m.signature()));
        report.endpoints.forEach(e -> signatures.add(e.handler()));
        report.calls.forEach(c -> {
            signatures.add(c.caller());
            if (c.resolved()) signatures.add(c.target());
        });
        report.implementations.forEach(i -> {
            signatures.add(i.declaration());
            signatures.add(i.method());
        });
        for (String signature : signatures) {
            String shortName = shorten(signature);
            String previous = originals.putIfAbsent(shortName, signature);
            if (previous != null && !previous.equals(signature)) ambiguous.add(shortName);
        }
    }

    public static TreeDisplay full() {
        return new TreeDisplay(null, null, false);
    }

    public static TreeDisplay compact(AnalysisReport report, String packagePrefix) {
        return new TreeDisplay(report, packagePrefix, true);
    }

    public boolean includes(String signature) {
        // Dấu chấm giữ ranh giới package: vn.alert không khớp vn.alerting.
        return packagePrefix == null || signature.startsWith(packagePrefix + ".");
    }

    public String signature(String signature) {
        if (!compact) return signature;
        String shortName = shorten(signature);
        return ambiguous.contains(shortName) ? signature : shortName;
    }

    private String shorten(String signature) {
        int parameters = signature.indexOf('(');
        if (parameters < 0) return signature;
        String member = signature.substring(0, parameters);
        int methodSeparator = member.lastIndexOf('.');
        int classSeparator = member.lastIndexOf('.', methodSeparator - 1);
        return member.substring(classSeparator + 1)
                + QUALIFIED_TYPE.matcher(signature.substring(parameters)).replaceAll("$1");
    }
}
