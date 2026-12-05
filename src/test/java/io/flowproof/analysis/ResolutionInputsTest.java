package io.flowproof.analysis;

import io.flowproof.cli.QueryOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.nio.file.*;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ResolutionInputsTest {
    @TempDir Path root;

    @Test void followsHandlersRepositoriesAndProducerInSiblingModules() throws Exception {
        Path api = root.resolve("api");
        Path controller = Files.createDirectories(api.resolve("src/main/java/app"));
        Path handler = Files.createDirectories(root.resolve("handler/src/main/java/handler"));
        Path repository = Files.createDirectories(root.resolve("repository/src/main/java/repository"));
        Path kafka = Files.createDirectories(root.resolve("kafka/src/main/java/kafka"));
        Files.writeString(controller.resolve("Controller.java"), """
                package app;
                import handler.Handler;
                import repository.Store;
                import kafka.Producer;
                import org.springframework.web.bind.annotation.*;
                @RestController public class Controller {
                    Handler handler; Store store; Producer producer;
                    @PostMapping("/create") public void create() {
                        handler.validate();
                        store.save();
                        producer.sendMessage();
                    }
                }
                """);
        Files.writeString(handler.resolve("Handler.java"), "package handler; public interface Handler { void validate(); }");
        Files.writeString(handler.resolve("BaseHandler.java"), """
                package handler;
                public abstract class BaseHandler implements Handler {
                    public void validate() { check(); }
                    protected void check() {}
                }
                """);
        Files.writeString(repository.resolve("Store.java"), "package repository; public interface Store { void save(); }");
        Files.writeString(repository.resolve("StoreImpl.java"), """
                package repository;
                public class StoreImpl implements Store {
                    public void save() { insert(); }
                    private void insert() {}
                }
                """);
        Files.writeString(kafka.resolve("Producer.java"), """
                package kafka;
                public class Producer {
                    public void sendMessage() { flush(); }
                    private void flush() {}
                }
                """);
        var sources = List.of(handler.getParent(), repository.getParent(), kafka.getParent(), handler.getParent());
        var report = new ProjectAnalyzer().analyzeFlow(api, sources, List.of(), "POST /create", 3);
        assertEquals(6, report.types.size(), "Source root lặp phải được loại trùng.");
        var explorer = new FlowExplorer(report);
        String tree = explorer.tree(explorer.select("POST /create").getFirst(), 3);
        assertTrue(tree.contains("potential implementation: handler.BaseHandler.validate()"));
        assertTrue(tree.contains("handler.BaseHandler.check()"));
        assertTrue(tree.contains("potential implementation: repository.StoreImpl.save()"));
        assertTrue(tree.contains("repository.StoreImpl.insert()"));
        assertTrue(tree.contains("kafka.Producer.flush()"));
        assertTrue(tree.contains("../handler/src/main/java/handler/BaseHandler.java"));
        assertTrue(tree.contains("../repository/src/main/java/repository/StoreImpl.java"));
        assertTrue(tree.contains("../kafka/src/main/java/kafka/Producer.java"));
        assertTrue(report.diagnostics.isEmpty(), report.diagnostics.toString());
        assertTrue(report.calls.stream().allMatch(AnalysisReport.Call::resolved));
    }

    @Test void followsInterfaceIntoImplementationsWithSiblingSourcesAndExternalJar() throws Exception {
        Path project = root.resolve("api");
        Path source = Files.createDirectories(project.resolve("src/main/java/app"));
        Path shared = Files.createDirectories(root.resolve("shared/src/main/java/shared"));
        Files.writeString(shared.resolve("Request.java"), "package shared; public class Request {}");
        Files.writeString(shared.resolve("Helper.java"), """
                package shared;
                public class Helper { public static String check(Request request) { return "ok"; } }
                """);
        Files.writeString(source.resolve("Service.java"), """
                package app;
                import shared.Request;
                import external.Authentication;
                public interface Service {
                    String save(Request request, Authentication auth);
                    String save(String text, Authentication auth);
                }
                """);
        Files.writeString(source.resolve("FirstService.java"), """
                package app;
                import shared.*;
                import external.Authentication;
                public class FirstService implements Service {
                    public String save(Request request, Authentication auth) { return Helper.check(request); }
                    public String save(String text, Authentication auth) { return text; }
                }
                """);
        Files.writeString(source.resolve("SecondService.java"), """
                package app;
                import shared.Request;
                import external.Authentication;
                public class SecondService implements Service {
                    public String save(Request request, Authentication auth) { return "other"; }
                    public String save(String text, Authentication auth) { return text; }
                }
                """);
        Files.writeString(source.resolve("Controller.java"), """
                package app;
                import shared.Request;
                import external.Authentication;
                import org.springframework.web.bind.annotation.*;
                @RestController @RequestMapping("/items")
                public class Controller {
                    Service service;
                    @PostMapping public String create(Request request, Authentication auth) {
                        return service.save(request, auth);
                    }
                    void unrelated() { MissingLibrary.call(); }
                }
                """);

        var incomplete = new ProjectAnalyzer().analyze(project);
        assertTrue(incomplete.calls.stream().anyMatch(c -> !c.resolved() && c.reason() != null));

        // JAR tự tạo chỉ chứa một interface bên ngoài: tái hiện thiếu classpath mà không cần tải Spring.
        Path jar = authenticationJar();
        Path cp = root.resolve("classpath.txt");
        Files.writeString(cp, jar.toString() + System.lineSeparator());
        var options = QueryOptions.parse(new String[]{"flow", project.toString(), "POST /items",
                "--source-root", shared.getParent().toString(), "--classpath-file", cp.toString(), "--depth", "3"});
        var report = new ProjectAnalyzer().analyzeFlow(options.root(), options.sources(), options.jars(),
                options.filter(), options.depth());
        String target = "app.Service.save(shared.Request, external.Authentication)";
        assertTrue(report.calls.stream().anyMatch(c -> target.equals(c.target())));
        assertEquals(2, report.implementations.stream().filter(i -> i.declaration().equals(target)).count());
        var explorer = new FlowExplorer(report);
        String tree = explorer.tree(explorer.search("POST /items").getFirst(), options.depth());
        assertTrue(tree.contains("potential implementation: app.FirstService.save(shared.Request, external.Authentication)"));
        assertTrue(tree.contains("potential implementation: app.SecondService.save(shared.Request, external.Authentication)"));
        assertFalse(tree.contains("potential implementation: app.FirstService.save(java.lang.String"));
        assertTrue(tree.contains("shared.Helper.check(shared.Request)"));
        assertTrue(tree.contains("shared/src/main/java/shared/Helper.java"));
        assertTrue(report.diagnostics.isEmpty(), report.diagnostics.toString());
        assertFalse(report.calls.stream().anyMatch(c -> c.caller().equals("app.Controller.unrelated()")));
        var shallow = new ProjectAnalyzer().analyzeFlow(options.root(), options.sources(), options.jars(), options.filter(), 1);
        assertEquals(1, shallow.calls.size());
        assertTrue(new FlowExplorer(shallow).tree(shallow.endpoints.getFirst(), 1).contains("[…]"));
    }

    @Test void rejectsInvalidInputsBeforeStartingAnalysis() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> QueryOptions.parse(new String[]{"flow", "project", "route", "--depth", "0"}));
        assertThrows(IllegalArgumentException.class,
                () -> QueryOptions.parse(new String[]{"flow", "project", "route", "--source-root"}));
        Path cp = root.resolve("missing.txt");
        Files.writeString(cp, root.resolve("missing.jar").toString());
        assertThrows(IllegalArgumentException.class,
                () -> QueryOptions.parse(new String[]{"endpoints", "project", "--classpath-file", cp.toString()}));
        assertThrows(NoSuchFileException.class,
                () -> new ProjectAnalyzer().analyze(Path.of("src/test/resources/order-sample"),
                        List.of(root.resolve("absent")), List.of()));
    }

    private Path authenticationJar() throws Exception {
        Path source = root.resolve("Authentication.java");
        Files.writeString(source, "package external; public interface Authentication {}");
        Path classes = Files.createDirectories(root.resolve("compiled"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-d", classes.toString(), source.toString()));
        Path jar = root.resolve("external.jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("external/Authentication.class"));
            Files.copy(classes.resolve("external/Authentication.class"), output);
            output.closeEntry();
        }
        return jar;
    }
}
