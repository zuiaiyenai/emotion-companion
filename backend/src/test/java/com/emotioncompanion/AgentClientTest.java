package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AgentClientTest {
    private static final AgentInput INPUT = new AgentInput("你好", List.of(), List.of());

    @Test
    void earlyEndIsReportedEvenAfterAnInitialDelta() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/chat/stream", exchange -> {
            try (exchange) {
                byte[] event = "{\"type\":\"delta\",\"text\":\"你好\"}\n".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, event.length);
                exchange.getResponseBody().write(event);
            }
        });
        server.start();
        try {
            var deltas = new ArrayList<String>();
            var error = assertThrows(ApiException.class, () ->
                    client(server.getAddress().getPort(), Duration.ofSeconds(2)).stream(INPUT, deltas::add));
            assertEquals("agent_disconnected", error.code);
            assertEquals(List.of("你好"), deltas);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void previewReportsTimeoutAndConnectionRefusal() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/chat/preview", exchange -> {
            try (exchange) {
                Thread.sleep(400);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        int port = server.getAddress().getPort();
        try {
            var error = assertThrows(ApiException.class, () -> client(port, Duration.ofMillis(100)).preview(INPUT));
            assertEquals(504, error.status);
        } finally {
            server.stop(0);
        }
        var error = assertThrows(ApiException.class, () -> client(port, Duration.ofSeconds(2)).preview(INPUT));
        assertEquals(503, error.status);
    }

    private static AgentClient client(int port, Duration timeout) {
        return new AgentClient(JsonMapper.builder().build(), URI.create("http://127.0.0.1:" + port), "test", timeout);
    }
}
