package scenariodemo;

import com.sun.net.httpserver.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class RecursiveHandler implements HttpHandler {
    @Override public void handle(HttpExchange exchange) throws IOException {
        String input = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        int status = 200;
        String response;
        if (input.trim().equals("-1")) {
            // Lỗi dependency giả lập của fixture, không gọi dịch vụ ngoài.
            status = 503;
            response = "dependency unavailable";
        } else {
            int value = Integer.parseInt(input.trim());
            if (value < 0 || value > 100) throw new IllegalArgumentException("depth out of range");
            response = Integer.toString(recursive(value));
        }
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private int recursive(int depth) {
        return depth == 0 ? 0 : 1 + recursive(depth - 1);
    }
}
