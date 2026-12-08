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

    AgentReply preview(AgentInput input) {
        try {
            var response = http.send(request("/internal/chat/preview", "application/json", previewTimeout, input),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            requireOk(response.statusCode());
            return checked(json.readValue(response.body(), AgentReply.class));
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
        var response = http.send(request("/internal/chat/stream", "application/x-ndjson", Duration.ofSeconds(50), input),
                HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream body = response.body();
             BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            requireOk(response.statusCode());
            String line;
            int length = 0;
            while ((line = reader.readLine()) != null) {
                AgentEvent event = json.readValue(line, AgentEvent.class);
                switch (event.type()) {
                    case "delta" -> {
                        if (event.text() == null || (length += event.text().length()) > 12_000) {
                            throw new ApiException(502, "agent_invalid_response");
                        }
                        sink.accept(event.text());
                    }
                    case "done" -> {
                        return checked(event.reply());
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

    private static AgentReply checked(AgentReply reply) {
        if (reply == null || reply.text() == null || reply.text().isBlank() || reply.text().length() > 12_000
                || reply.sources() == null || reply.sources().size() > 3) {
            throw new ApiException(502, "agent_invalid_response");
        }
        for (Source source : reply.sources()) {
            if (source == null || source.url() == null || !KNOWLEDGE_URLS.contains(source.url())
                    || source.title() == null || source.ref() == null || !source.ref().matches("S[1-3]")
                    || !reply.text().contains("[" + source.ref() + "]")) {
                throw new ApiException(502, "agent_invalid_response");
            }
        }
        return reply;
    }

    @FunctionalInterface
    interface DeltaSink {
        void accept(String text) throws IOException;
    }
}
