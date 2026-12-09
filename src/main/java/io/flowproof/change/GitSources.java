package io.flowproof.change;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Dựng source của commit từ blob vào thư mục tạm để phân tích được cả method đã xóa. */
final class GitSources implements AutoCloseable {
    final Path module, baseline;
    final String commit;

    GitSources(Path module, String revision) throws IOException {
        this.module = module.toRealPath();
        commit = git("rev-parse", "--verify", "--end-of-options", revision + "^{commit}").strip();
        baseline = Files.createTempDirectory("flowproof-baseline-");
    }

    Set<String> changed() throws IOException {
        var files = new TreeSet<String>();
        for (String output : List.of(
                git("diff", "--no-ext-diff", "--name-only", "-z", "--no-renames", "--relative", commit, "--", "src/main/java"),
                git("ls-files", "--others", "--exclude-standard", "-z", "--", "src/main/java"))) {
            for (String path : output.split("\0")) if (path.endsWith(".java")) files.add(path);
        }
        return files;
    }

    void materialize() throws IOException {
        Files.createDirectories(baseline.resolve("src/main/java"));
        for (String row : git("ls-tree", "-r", "-z", commit, "--", "src/main/java").split("\0")) {
            if (row.isEmpty()) continue;
            int tab = row.indexOf('\t');
            String name = row.substring(tab + 1);
            String[] meta = row.substring(0, tab).split(" ");
            if (!meta[0].startsWith("100") || !name.endsWith(".java")) continue;
            Path path = baseline.resolve(name).normalize();
            if (!path.startsWith(baseline)) throw new IOException("Invalid baseline path");
            Files.createDirectories(path.getParent());
            Process process = command("cat-file", "blob", meta[2]).redirectOutput(path.toFile()).start();
            check(process);
        }
    }

    private ProcessBuilder command(String... args) {
        var command = new ArrayList<String>(List.of("git", "-C", module.toString()));
        command.addAll(List.of(args));
        return new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT);
    }

    private String git(String... args) throws IOException {
        Process process = command(args).start();
        try (var input = process.getInputStream()) {
            String result = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            check(process);
            return result;
        }
    }

    private void check(Process process) throws IOException {
        try {
            if (process.waitFor() != 0) throw new IOException("Git command failed for " + module);
        } catch (InterruptedException interrupted) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("Git interrupted", interrupted);
        }
    }

    @Override public void close() throws IOException {
        try (var files = Files.walk(baseline)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
    }
}
