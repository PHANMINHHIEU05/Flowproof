package io.flowproof.scanner;

import java.nio.file.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ProjectScannerTest {
    @TempDir Path root;
    final ProjectScanner scanner = new ProjectScanner();

    @Test void scansOnlyRegularJavaFilesInsideMainSourceTree() throws Exception {
        Path source = Files.createDirectories(root.resolve("src/main/java/pkg"));
        Path second = Files.createFile(source.resolve("B.java"));
        Path first = Files.createFile(source.resolve("A.java"));
        Files.createDirectory(source.resolve("Directory.java"));
        Files.createFile(source.resolve("notes.txt"));
        Path tests = Files.createDirectories(root.resolve("src/test/java"));
        Path outside = Files.createFile(tests.resolve("ExampleTest.java"));
        Files.createSymbolicLink(source.resolve("Alias.java"), outside);
        Files.createSymbolicLink(source.resolve("linked"), tests);
        assertEquals(List.of(first, second), scanner.scan(root));
    }

    @Test void distinguishesMissingSourceFromEmptySource() throws Exception {
        assertThrows(NoSuchFileException.class, () -> scanner.scan(root));
        Files.createDirectories(root.resolve("src/main/java"));
        assertTrue(scanner.scan(root).isEmpty());
    }

    @Test void rejectsSymlinkInSourceDirectoryPath() throws Exception {
        Path elsewhere = Files.createDirectories(root.resolve("elsewhere/main/java"));
        Files.createFile(elsewhere.resolve("External.java"));
        Files.createSymbolicLink(root.resolve("src"), root.resolve("elsewhere"));
        assertThrows(NotDirectoryException.class, () -> scanner.scan(root));
    }
}
