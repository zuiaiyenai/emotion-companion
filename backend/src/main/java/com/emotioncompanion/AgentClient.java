package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
class AgentClient {
    private final ObjectMapper json;
    private final URI base;
    private final String token;
    private final Duration previewTimeout;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    AgentClient(ObjectMapper json, @Value("${companion.agent.url}") URI base,
                @Value("${companion.agent.token}") String token,
                @Value("${companion.agent.preview-timeout}") Duration previewTimeout) {
        this.json = json;
        this.base = base;
        this.token = token;
        this.previewTimeout = previewTimeout;
    }

    String mode() {
        var request = HttpRequest.newBuilder(base.resolve("/internal/metrics"))
                .timeout(Duration.ofSeconds(2)).header("Authorization", "Bearer " + token).GET().build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) return "unknown";
            return switch (json.readTree(response.body()).path("provider").asString("")) {
                case "MockModel" -> "mock";
                case "QwenModel" -> "qwen";
                default -> "unknown";
            };
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return "unknown";
        } catch (IOException | tools.jackson.core.JacksonException error) {
            return "unknown";
        }
    }

    AgentReply preview(AgentInput input) {
        try {
            var response = http.send(request("/internal/chat/preview", "application/json", previewTimeout, input),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            requireOk(response.statusCode());
            return checked(json.readValue(response.body(), AgentReply.class));
        } catch (tools.jackson.core.JacksonException invalid) {
            throw new ApiException(502, "agent_invalid_response");
        } catch (HttpTimeoutException exception) {
            throw new ApiException(504, "agent_timeout");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ApiException(503, "agent_unavailable");
        } catch (IOException exception) {
            throw new ApiException(503, "agent_unavailable");
        }
    }

    AgentReply stream(AgentInput input, DeltaSink sink) throws IOException, InterruptedException {
        HttpResponse<InputStream> response;
        try {
            response = http.send(request("/internal/chat/stream", "application/x-ndjson", Duration.ofSeconds(50), input),
                    HttpResponse.BodyHandlers.ofInputStream());
        } catch (java.net.ConnectException unavailable) {
            throw new ApiException(503, "agent_unavailable");
        }
        try (InputStream body = response.body();
             BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            requireOk(response.statusCode());
            String line;
            var received = new StringBuilder();
            while ((line = reader.readLine()) != null) {
                AgentEvent event = json.readValue(line, AgentEvent.class);
                if (event == null || event.type() == null) {
                    throw new ApiException(502, "agent_invalid_response");
                }
                switch (event.type()) {
                    case "delta" -> {
                        if (event.text() == null || (received.length() + event.text().length()) > 12_000) {
                            throw new ApiException(502, "agent_invalid_response");
                        }
                        received.append(event.text());
                    }
                    case "done" -> {
                        AgentReply reply = checked(event.reply());
                        if (!reply.text().contentEquals(received)) {
                            throw new ApiException(502, "agent_invalid_response");
                        }
                        sink.accept(reply.text());
                        return reply;
                    }
                    case "error" -> {
                        if ("agent_timeout".equals(event.code())) {
                            throw new ApiException(504, "agent_timeout");
                        }
                        throw new ApiException(502, "agent_failed");
                    }
                    default -> throw new ApiException(502, "agent_invalid_response");
                }
            }
            throw new ApiException(502, "agent_disconnected");
        } catch (tools.jackson.core.JacksonException invalid) {
            throw new ApiException(502, "agent_invalid_response");
        }
    }

    private HttpRequest request(String path, String accept, Duration timeout, AgentInput input) {
        return HttpRequest.newBuilder(base.resolve(path))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", accept)
                .header("X-Trace-Id", java.util.Objects.requireNonNullElseGet(org.slf4j.MDC.get("traceId"),
                        () -> java.util.UUID.randomUUID().toString()))
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(input)))
                .build();
    }

    private static void requireOk(int status) {
        if (status == 504) {
            throw new ApiException(504, "agent_timeout");
        }
        if (status != 200) {
            throw new ApiException(502, "agent_invalid_response");
        }
    }

    private static final java.util.Set<String> KNOWLEDGE_URLS = java.util.Set.of(
            "https://www.who.int/zh/news-room/questions-and-answers/item/stress",
            "https://www.who.int/publications/i/item/9789240003927",
            "https://www.nimh.nih.gov/health/topics/caring-for-your-mental-health");

    private static final Pattern REFERENCE = Pattern.compile("\\[(S[0-9]+)\\]");
    private static final Set<String> MODES = Set.of("chat", "listen", "clarify", "advice", "support");

    private static AgentReply checked(AgentReply reply) {
        if (reply == null || reply.text() == null || reply.text().isBlank() || reply.text().length() > 12_000
                || reply.mode() == null || !MODES.contains(reply.mode())
                || reply.sources() == null || reply.sources().size() > 3) {
            throw new ApiException(502, "agent_invalid_response");
        }
        var registered = new HashSet<String>();
        for (Source source : reply.sources()) {
            if (source == null || source.url() == null || !KNOWLEDGE_URLS.contains(source.url())
                    || source.title() == null || source.title().isBlank() || source.ref() == null || !source.ref().matches("S[1-3]")
                    || !registered.add(source.ref()) || !reply.text().contains("[" + source.ref() + "]")) {
                throw new ApiException(502, "agent_invalid_response");
            }
        }
        if (REFERENCE.matcher(reply.text()).results().anyMatch(m -> !registered.contains(m.group(1)))) {
            throw new ApiException(502, "agent_invalid_response");
        }
        return reply;
    }

    @FunctionalInterface
    interface DeltaSink {
        void accept(String text) throws IOException;
    }
}
