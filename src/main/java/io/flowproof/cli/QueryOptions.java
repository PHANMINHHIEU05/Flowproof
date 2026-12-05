package io.flowproof.cli;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;
import javax.lang.model.SourceVersion;

public record QueryOptions(boolean endpoints, boolean callers, Path root, String filter, int depth,
                           List<Path> sources, List<Path> jars, String packagePrefix, boolean diagnostics) {
    public static QueryOptions parse(String[] args) throws IOException {
        if (args.length < 2 || !(args[0].equals("endpoints") || args[0].equals("flow") || args[0].equals("callers"))) {
            throw new IllegalArgumentException("Cần chọn lệnh endpoints, flow hoặc callers và đường dẫn project.");
        }
        boolean endpoints = args[0].equals("endpoints");
        boolean callers = args[0].equals("callers");
        String filter = "";
        int offset = 2;
        if (!endpoints) {
            if (args.length < 3 || args[2].startsWith("--")) {
                throw new IllegalArgumentException(callers ? "callers cần tên hoặc chữ ký method."
                        : "flow cần method hoặc HTTP method và path.");
            }
            filter = args[2];
            offset = 3;
        }
        int depth = 3;
        String packagePrefix = null;
        boolean diagnostics = false;
        var sources = new ArrayList<Path>();
        var jars = new LinkedHashSet<Path>();
        var seen = new LinkedHashSet<String>();
        for (int i = offset; i < args.length;) {
            String option = args[i++];
            if (!option.equals("--source-root") && !seen.add(option)) {
                throw new IllegalArgumentException("Tùy chọn bị lặp: " + option);
            }
            if (option.equals("--diagnostics")) {
                diagnostics = true;
                continue;
            }
            if (i == args.length || args[i].startsWith("--")) {
                throw new IllegalArgumentException("Thiếu giá trị cho " + option);
            }
            String value = args[i++];
            switch (option) {
                case "--filter" -> {
                    if (!endpoints) throw new IllegalArgumentException("--filter chỉ dùng với endpoints.");
                    filter = value;
                }
                case "--depth" -> {
                    if (endpoints || !value.matches("[1-9]|10")) {
                        throw new IllegalArgumentException("--depth của flow/callers phải từ 1 đến 10.");
                    }
                    depth = Integer.parseInt(value);
                }
                case "--source-root" -> sources.add(Path.of(value));
                case "--package" -> {
                    if (endpoints || !SourceVersion.isName(value)) {
                        throw new IllegalArgumentException("--package của flow/callers cần tên package hợp lệ, ví dụ vn.alert.");
                    }
                    packagePrefix = value;
                }
                case "--classpath-file" -> {
                    // File từ Maven dependency:build-classpath chứa các JAR, phân cách bằng ':' trên Linux.
                    String classpath = Files.readString(Path.of(value)).strip();
                    if (!classpath.isEmpty()) {
                        for (String entry : classpath.split(Pattern.quote(File.pathSeparator), -1)) {
                            Path jar = Path.of(entry);
                            if (entry.isBlank() || !entry.endsWith(".jar") || !Files.isRegularFile(jar)) {
                                throw new IllegalArgumentException("Classpath cần đường dẫn JAR tồn tại: " + entry);
                            }
                            jars.add(jar.toRealPath());
                        }
                    }
                }
                default -> throw new IllegalArgumentException("Tùy chọn chưa hỗ trợ: " + option);
            }
        }
        return new QueryOptions(endpoints, callers, Path.of(args[1]), filter, depth,
                List.copyOf(sources), List.copyOf(jars), packagePrefix, diagnostics);
    }
}
