package io.flowproof.scenario;

import com.sun.net.httpserver.*;
import java.net.*;
import java.nio.file.*;
import java.util.concurrent.*;

/** JVM dành riêng cho một scenario; mỗi request dùng thread name mang ID để nối với root span. */
public final class ScenarioHost {
    public static void main(String[] args) throws Exception {
        HttpHandler handler = Class.forName(args[0]).asSubclass(HttpHandler.class).getConstructor().newInstance();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try (var workers = Executors.newFixedThreadPool(Integer.parseInt(args[2]))) {
            server.setExecutor(workers);
            server.createContext("/", exchange -> {
                String id = exchange.getRequestHeaders().getFirst("X-FlowProof-Case");
                if (id == null || !id.matches("[a-zA-Z0-9_-]{1,64}")) {
                    exchange.sendResponseHeaders(400, -1);
                    exchange.close();
                    return;
                }
                Thread worker = Thread.currentThread();
                String previous = worker.getName();
                worker.setName("flowproof-case-" + id);
                try (exchange) { handler.handle(exchange); }
                finally { worker.setName(previous); }
            });
            try {
                server.start();
                Path ready = Path.of(args[1]);
                Path tmp = Files.writeString(ready.resolveSibling("port.tmp"), String.valueOf(server.getAddress().getPort()));
                Files.move(tmp, ready, StandardCopyOption.ATOMIC_MOVE);
                System.in.read(); // Runner đóng stdin sau khi đã nhận đủ response.
            } finally { server.stop(0); }
        }
    }
}
