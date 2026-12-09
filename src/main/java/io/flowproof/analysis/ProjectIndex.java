package io.flowproof.analysis;

import com.fasterxml.jackson.annotation.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.flowproof.scanner.ProjectScanner;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.logging.Logger;
import java.util.zip.*;

/** Index chung cho endpoint, flow và callers; file nén được thay thế nguyên tử. */
public final class ProjectIndex {
    private static final Logger LOG = Logger.getLogger(ProjectIndex.class.getName());
    @JsonTypeInfo(use=JsonTypeInfo.Id.NAME, property="kind")
    @JsonSubTypes({@JsonSubTypes.Type(value=AnalysisReport.Call.class,name="call"),
                   @JsonSubTypes.Type(value=AnalysisReport.Exit.class,name="exit")})
    private interface Step {}
    private static final ObjectMapper JSON = new ObjectMapper().addMixIn(AnalysisReport.FlowStep.class, Step.class);
    record Stored(String fingerprint, String dependencies, AnalysisReport report, MethodReuse.State state) {}
    record Inputs(String all, String dependencies) {}

    public static AnalysisReport open(Path module, List<Path> sources, List<Path> jars) throws IOException {
        Path root = module.toRealPath();
        var config = digest();
        for (String value : List.of("flowproof-index-v2", Runtime.version().toString(),root.toString())) field(config,value);
        field(config,"sources");
        for (Path source : sources) field(config,source.toRealPath().toString());
        field(config,"classpath");
        for (Path jar : jars) field(config,jar.toRealPath().toString());
        String key = HexFormat.of().formatHex(config.digest());
        Path directory = Path.of(System.getProperty("flowproof.cache", "target/project-index"));
        Path index = directory.resolve(key+".json.gz");
        long start = System.nanoTime();
        Inputs fingerprint = fingerprint(root,sources,jars);
        Stored previous = null;
        if (Files.isRegularFile(index)) {
            try (var stream = new GZIPInputStream(Files.newInputStream(index))) {
                var saved = JSON.readValue(stream, Stored.class);
                if (fingerprint.all().equals(saved.fingerprint()) && saved.report()!=null) {
                    LOG.info("Index HIT | verify+load="+ms(start)+" ms");
                    return saved.report();
                }
                if (fingerprint.dependencies().equals(saved.dependencies())) previous = saved;
            } catch (IOException invalid) { LOG.warning("Unreadable index; rebuilding"); }
        }
        var reuse = new MethodReuse(previous == null ? null : previous.state(), previous == null ? null : previous.report());
        var report = new ProjectAnalyzer().analyzeIndexed(root,sources,jars,reuse);
        try {
            if (fingerprint.equals(fingerprint(root,sources,jars))) {
                Files.createDirectories(directory);
                Path temp = Files.createTempFile(directory,key,".tmp");
                try {
                    try (var stream = new GZIPOutputStream(Files.newOutputStream(temp))) {
                        JSON.writeValue(stream,new Stored(fingerprint.all(),fingerprint.dependencies(),report,reuse.current));
                    }
                    Files.move(temp,index,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                } finally { Files.deleteIfExists(temp); }
                LOG.info((reuse.reused > 0 ? "Index UPDATED" : "Index BUILT") + " | methods reused=" + reuse.reused
                        + " resolved=" + reuse.resolved + " | verify+build+save="+ms(start)+" ms");
            } else LOG.warning("Inputs changed during analysis; index not saved");
        } catch (IOException unavailable) { LOG.warning("Index not saved: "+unavailable.getMessage()); }
        return report;
    }

    private static long ms(long start) { return (System.nanoTime()-start)/1_000_000; }
    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static void field(MessageDigest digest,String value) {
        digest.update(value.getBytes(StandardCharsets.UTF_8)); digest.update((byte)0);
    }
    private static Inputs fingerprint(Path root,List<Path> sources,List<Path> jars) throws IOException {
        var hash = digest();
        var scanner = new ProjectScanner();
        var files = new LinkedHashSet<>(scanner.scan(root));
        for (Path source : sources) files.addAll(scanner.scanSource(source));
        var dependencies = digest();
        var jarSet = Set.copyOf(jars);
        files.addAll(jars);
        byte[] buffer = new byte[65536];
        for (Path file : files) {
            field(hash,file.toString());
            var contents = digest();
            try (var in = Files.newInputStream(file)) {
                int count;
                while ((count = in.read(buffer)) != -1) contents.update(buffer,0,count);
            }
            byte[] bytes = contents.digest();
            hash.update(bytes);
            if (jarSet.contains(file)) dependencies.update(bytes);
        }
        return new Inputs(HexFormat.of().formatHex(hash.digest()),HexFormat.of().formatHex(dependencies.digest()));
    }
}
