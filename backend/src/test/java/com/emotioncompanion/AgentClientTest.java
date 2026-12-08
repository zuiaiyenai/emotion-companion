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
            assertTrue(deltas.isEmpty());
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

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"unknown-ref", "text-mismatch", "unknown-mode", "duplicate-ref"})
    void malformedFinalReplyNeverReachesTheBrowser(String problem) throws Exception {
        String text = "unknown-ref".equals(problem) ? "答复 [S2]" : "答复 [S1]";
        String delta = "text-mismatch".equals(problem) ? "先前的草稿" : text;
        var source = new Source("S1", "知识卡", "https://www.who.int/zh/news-room/questions-and-answers/item/stress");
        var reply = new AgentReply(text, "unknown-mode".equals(problem) ? "other" : "advice",
                "duplicate-ref".equals(problem) ? List.of(source, source) :
                "unknown-ref".equals(problem) ? List.of() : List.of(source));
        var json = JsonMapper.builder().build();
        String stream = json.writeValueAsString(new AgentEvent("delta", delta, null, null)) + "\n"
                + json.writeValueAsString(new AgentEvent("done", null, reply, null)) + "\n";
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/chat/stream", exchange -> {
            try (exchange) {
                byte[] bytes = stream.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var visible = new ArrayList<String>();
            var error = assertThrows(ApiException.class, () ->
                    client(server.getAddress().getPort(), Duration.ofSeconds(2)).stream(INPUT, visible::add));
            assertEquals("agent_invalid_response", error.code);
            assertTrue(visible.isEmpty());
        } finally {
            server.stop(0);
        }
    }

    private static AgentClient client(int port, Duration timeout) {
        return new AgentClient(JsonMapper.builder().build(), URI.create("http://127.0.0.1:" + port), "test", timeout);
    }
}
