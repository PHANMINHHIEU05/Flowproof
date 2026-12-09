package io.flowproof.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import java.util.zip.ZipOutputStream;
import java.util.zip.ZipEntry;
import static org.junit.jupiter.api.Assertions.*;

class ProjectIndexTest {
    @TempDir Path temp;

    @Test void reusesIndexAndInvalidatesChangedSourceOrJar() throws Exception {
        var cache = temp.resolve("cache");
        var old = System.setProperty("flowproof.cache",cache.toString());
        try {
            var source = Files.createDirectories(temp.resolve("src/main/java")).resolve("Sample.java");
            Files.writeString(source,"class Sample { int a(){ return b(); } int b(){ return 1; } }");
            var jar = temp.resolve("lib.jar");
            writeJar(jar,1);
            var first = ProjectIndex.open(temp,List.of(),List.of(jar));
            Path saved;
            try (var entries = Files.list(cache)) { saved = entries.findFirst().orElseThrow(); }
            var epoch = java.nio.file.attribute.FileTime.fromMillis(1000);
            Files.setLastModifiedTime(saved,epoch);
            var second = ProjectIndex.open(temp,List.of(),List.of(jar));
            assertEquals(epoch, Files.getLastModifiedTime(saved));
            assertEquals(first.flowSteps,second.flowSteps);
            assertEquals(first.calls,second.calls);
            var sourceTime = Files.getLastModifiedTime(source);
            Files.writeString(source, Files.readString(source).replace("b()", "c()"));
            Files.setLastModifiedTime(source,sourceTime);
            assertTrue(ProjectIndex.open(temp,List.of(),List.of(jar)).calls.stream().anyMatch(c -> "Sample.c()".equals(c.target())));
            Files.setLastModifiedTime(saved,epoch);
            writeJar(jar,2);
            ProjectIndex.open(temp,List.of(),List.of(jar));
            assertNotEquals(epoch,Files.getLastModifiedTime(saved));
        } finally {
            if (old==null) System.clearProperty("flowproof.cache"); else System.setProperty("flowproof.cache",old);
        }
    }

    @Test void bodyEditMatchesCleanGraphAndDeclarationEditResolvesAll() throws Exception {
        Path file = Files.createDirectories(temp.resolve("src/main/java")).resolve("Sample.java");
        String original = "class Sample {\n int run(){ return one(); }\n int one(){return 1;}\n int two(){return 2;}\n}";
        Files.writeString(file,original);
        var analyzer = new ProjectAnalyzer();
        var cold = new MethodReuse(null,null);
        var baseline = analyzer.analyzeIndexed(temp,List.of(),List.of(),cold);
        Files.writeString(file,original.replace("return one();","return two();"));
        var update = new MethodReuse(cold.current,baseline);
        var actual = analyzer.analyzeIndexed(temp,List.of(),List.of(),update);
        var clean = analyzer.analyze(temp);
        assertEquals(2,update.reused);
        assertEquals(1,update.resolved);
        assertEquals(clean.calls,actual.calls);
        assertEquals(clean.flowSteps,actual.flowSteps);
        assertEquals(clean.diagnostics,actual.diagnostics);
        assertEquals("Sample.two()",actual.calls.getFirst().target());
        Files.writeString(file,original.replace("class Sample {","class Sample { int field;"));
        var rebuild = new MethodReuse(update.current,actual);
        analyzer.analyzeIndexed(temp,List.of(),List.of(),rebuild);
        assertEquals(0,rebuild.reused);
        assertEquals(3,rebuild.resolved);
    }

    private void writeJar(Path path,int marker) throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            zip.putNextEntry(new ZipEntry("marker"));
            zip.write(marker);
        }
    }
}
