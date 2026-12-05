package io.flowproof.scanner;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;

public final class ProjectScanner {
    /**
     * Tìm file .java trong src/main/java theo layout Maven chuẩn.
     * Trả về đường dẫn tuyệt đối theo thứ tự ổn định. Thư mục rỗng cho danh sách rỗng.
     * @throws IOException nếu thiếu thư mục nguồn hoặc gặp lỗi khi duyệt cây
     */
    public List<Path> scan(Path projectRoot) throws IOException {
        Path sourceRoot = projectRoot.toRealPath();
        // Kiểm tra từng cấp vì src hoặc main cũng có thể là link trỏ ra ngoài dự án.
        for (String directory : List.of("src", "main", "java")) {
            sourceRoot = sourceRoot.resolve(directory);
            var attributes = Files.readAttributes(sourceRoot, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory()) {
                throw new NotDirectoryException(sourceRoot.toString());
            }
        }

        return scanSource(sourceRoot);
    }

    /** Quét một source root bổ sung do người dùng chọn, ví dụ module anh em. */
    public List<Path> scanSource(Path sourceRoot) throws IOException {
        var attributes = Files.readAttributes(sourceRoot, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isDirectory()) {
            throw new NotDirectoryException(sourceRoot.toString());
        }
        // find cung cấp luôn metadata khi duyệt và mặc định không đi theo symlink.
        // Stream duyệt lười và giữ thư mục mở, nên thu kết quả trước khi đóng.
        try (var files = Files.find(sourceRoot, Integer.MAX_VALUE,
                (path, attrs) -> attrs.isRegularFile() && path.getFileName().toString().endsWith(".java"))) {
            return files.sorted().toList();
        } catch (UncheckedIOException failure) {
            // Lỗi I/O phát sinh sau khi mở stream được Java bọc trong UncheckedIOException.
            throw failure.getCause();
        }
    }
}
