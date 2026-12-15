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
    private static final AgentInput INPUT = new AgentInput("你好", List.of(), List.of(), null);

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"MockModel,mock", "QwenModel,qwen", "DeepSeekModel,deepseek", "DeepSeekUnconfigured,deepseek_unconfigured", "Other,unknown"})
    void exposesOnlyRecognizedProviderModes(String provider, String mode) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/metrics", exchange -> {
            try (exchange) {
                byte[] data = ("{\"provider\":\"" + provider + "\"}").getBytes(StandardCharsets.UTF_8);
                boolean authorized = "Bearer test".equals(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.sendResponseHeaders(authorized ? 200 : 401, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.start();
        try {
            assertEquals(mode, client(server.getAddress().getPort(), Duration.ofSeconds(2)).mode());
        } finally {
            server.stop(0);
        }
    }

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
                    client(server.getAddress().getPort(), Duration.ofSeconds(2)).stream(INPUT, deltas::add, deadline()));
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
    @org.junit.jupiter.params.provider.ValueSource(strings = {"unknown-ref", "text-mismatch", "unknown-mode", "duplicate-ref",
            "wrong-source-url", "empty-source-title", "wrong-label", "unused-source"})
    void malformedFinalReplyNeverReachesTheBrowser(String problem) throws Exception {
        String text = "unknown-ref".equals(problem) ? "答复 [S2]" : "答复 [S1]";
        String delta = "text-mismatch".equals(problem) ? "先前的草稿" : text;
        var source = new Source("wrong-label".equals(problem) ? "S4" : "S1",
                "empty-source-title".equals(problem) ? "" : "知识卡",
                "wrong-source-url".equals(problem) ? "https://example.org/unregistered"
                        : "https://www.who.int/zh/news-room/questions-and-answers/item/stress");
        if ("unused-source".equals(problem)) { text = "没有引用"; delta = text; }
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
                    client(server.getAddress().getPort(), Duration.ofSeconds(2)).stream(INPUT, visible::add, deadline()));
            assertEquals("agent_invalid_response", error.code);
            assertTrue(visible.isEmpty());
        } finally {
            server.stop(0);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"duplicate-done", "upstream-timeout", "invalid-json",
            "unknown-event", "missing-text", "http-failure", "provider-failure"})
    void internalStreamTerminatesOnceOrReportsTheUpstreamFailure(String fixture) throws Exception {
        var json = JsonMapper.builder().build();
        var reply = new AgentReply("已收到", "chat", List.of());
        String done = json.writeValueAsString(new AgentEvent("done", null, reply, null));
        String record = switch (fixture) {
            case "duplicate-done" -> json.writeValueAsString(new AgentEvent("delta", reply.text(), null, null))
                    + "\n" + done + "\n" + done;
            case "upstream-timeout" -> json.writeValueAsString(new AgentEvent("error", null, null, "agent_timeout"));
            case "provider-failure" -> json.writeValueAsString(new AgentEvent("error", null, null, "provider_failed"));
            case "missing-text" -> json.writeValueAsString(new AgentEvent("delta", null, null, null));
            case "invalid-json" -> "{";
            default -> json.writeValueAsString(new AgentEvent("other", null, null, null));
        };
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/chat/stream", exchange -> {
            try (exchange) {
                byte[] bytes = record.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders("http-failure".equals(fixture) ? 503 : 200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var client = client(server.getAddress().getPort(), Duration.ofSeconds(2));
            var visible = new ArrayList<String>();
            if ("duplicate-done".equals(fixture)) {
                assertEquals(reply, client.stream(INPUT, visible::add, deadline()));
                assertEquals(List.of(reply.text()), visible);
            } else {
                var error = assertThrows(ApiException.class, () -> client.stream(INPUT, visible::add, deadline()));
                String expected = switch (fixture) {
                    case "upstream-timeout" -> "agent_timeout";
                    case "provider-failure" -> "agent_failed";
                    default -> "agent_invalid_response";
                };
                assertEquals(expected, error.code);
                assertTrue(visible.isEmpty());
            }
        } finally { server.stop(0); }
    }

    private static long deadline() {
        return System.nanoTime() + ChatStreaming.AGENT_NANOS;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", "{\"type\":\"delta\",\"text\":\"草稿\"}\n{\"type\":"})
    void stalledBodyTimesOutWithoutDraftAndNextRequestSucceeds(String partial) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var release = new java.util.concurrent.CountDownLatch(1);
        var started = new java.util.concurrent.CountDownLatch(1);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/internal/chat/stream", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(200, 0);
                if (calls.incrementAndGet() == 1) {
                    exchange.getResponseBody().write(partial.getBytes(StandardCharsets.UTF_8));
                    exchange.getResponseBody().flush();
                    started.countDown();
                    release.await(4, java.util.concurrent.TimeUnit.SECONDS);
                } else {
                    String events = "{\"type\":\"delta\",\"text\":\"ok\"}\n"
                            + "{\"type\":\"done\",\"reply\":{\"text\":\"ok\",\"mode\":\"chat\",\"sources\":[],\"memoryId\":null,\"memoryMentioned\":false}}\n";
                    exchange.getResponseBody().write(events.getBytes(StandardCharsets.UTF_8));
                }
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try {
            var client = client(server.getAddress().getPort(), Duration.ofSeconds(2));
            var visible = new ArrayList<String>();
            var error = assertTimeoutPreemptively(Duration.ofSeconds(3), () -> assertThrows(ApiException.class,
                    () -> client.stream(INPUT, visible::add, System.nanoTime() + Duration.ofMillis(600).toNanos())));
            assertEquals(0, started.getCount());
            assertEquals(504, error.status);
            assertEquals("agent_timeout", error.code);
            assertTrue(visible.isEmpty());
            release.countDown();
            assertEquals("ok", client.stream(INPUT, visible::add, deadline()).text());
            assertEquals(List.of("ok"), visible);
            assertEquals(2, calls.get());
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    private static AgentClient client(int port, Duration timeout) {
        return new AgentClient(JsonMapper.builder().build(), URI.create("http://127.0.0.1:" + port), "test", timeout);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void validatesMemoryAgainstThisTurnBeforePreviewOrDelta(boolean authorized) throws Exception {
        var input = new AgentInput("还记得吗", List.of(), List.of(), null,
                List.of(new MemoryCandidate("allowed", "绘画", "interest")), null, null);
        var reply = new AgentReply("答复", "chat", List.of(), authorized ? "allowed" : "missing", true);
        var json = JsonMapper.builder().build();
        var stream = json.writeValueAsString(new AgentEvent("delta", reply.text(), null, null)) + "\n"
                + json.writeValueAsString(new AgentEvent("done", null, reply, null)) + "\n";
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/chat/", exchange -> {
            try (exchange) {
                byte[] bytes = exchange.getRequestURI().getPath().endsWith("/stream")
                        ? stream.getBytes(StandardCharsets.UTF_8) : json.writeValueAsBytes(reply);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var visible = new ArrayList<String>();
            var agent = client(server.getAddress().getPort(), Duration.ofSeconds(2));
            if (authorized) {
                assertEquals(reply, agent.preview(input));
                assertEquals(reply, agent.stream(input, visible::add, deadline()));
                assertEquals(List.of(reply.text()), visible);
            } else {
                assertAll(
                        () -> assertEquals(502, assertThrows(ApiException.class, () -> agent.preview(input)).status),
                        () -> assertEquals(502, assertThrows(ApiException.class,
                                () -> agent.stream(input, visible::add, deadline())).status),
                        () -> assertTrue(visible.isEmpty()));
            }
        } finally {
            server.stop(0);
        }
    }
}
