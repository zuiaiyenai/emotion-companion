package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.location=classpath:/application.yml", "spring.config.additional-location=",
        "spring.profiles.active=default", "management.server.port=0", "spring.data.redis.database=13"})
@EnabledIfEnvironmentVariable(named = "COMPANION_IT", matches = "true")
@org.springframework.context.annotation.Import(ChatHttpIntegrationTest.SingleWorker.class)
class ChatHttpIntegrationTest {
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class SingleWorker {
        @org.springframework.context.annotation.Bean(destroyMethod = "shutdownNow")
        @org.springframework.context.annotation.Primary
        java.util.concurrent.ThreadPoolExecutor oneWorker() {
            return new java.util.concurrent.ThreadPoolExecutor(1, 1, 0, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.SynchronousQueue<>());
        }
    }

    @Value("${local.server.port}") int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate sql;
    @Autowired StringRedisTemplate redis;
    @MockitoBean AgentClient agent;
    final List<String> accounts = new ArrayList<>();

    class Browser {
        final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();
        final String name = UUID.randomUUID().toString();
        final String password = UUID.randomUUID().toString();

        HttpResponse<String> request(String method, String path, String body, boolean csrf) throws Exception {
            var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(10));
            if (csrf) {
                var token = call("GET", "/api/auth/csrf", null, 200);
                builder.header(token.get("headerName").asString(), token.get("token").asString());
            }
            builder.header("Content-Type", path.endsWith("/login")
                    ? "application/x-www-form-urlencoded" : "application/json");
            return http.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        }

        JsonNode call(String method, String path, Object body, int status) throws Exception {
            var response = request(method, path, body == null ? null : json.writeValueAsString(body), !method.equals("GET"));
            assertEquals(status, response.statusCode(), method + " " + path);
            return response.body().isEmpty() ? null : json.readTree(response.body());
        }

        String register() throws Exception {
            String id = call("POST", "/api/auth/register", Map.of("username", name, "password", password), 201)
                    .get("id").asString();
            accounts.add(id);
            return id;
        }

        void login(String secret, int status) throws Exception {
            assertEquals(status, request("POST", "/api/auth/login",
                    "username=" + name + "&password=" + secret, true).statusCode());
        }
    }

    @AfterEach void cleanFixtures() {
        for (String id : accounts) {
            sql.update("DELETE FROM conversation WHERE user_id=?", id);
            sql.update("DELETE FROM user_memory WHERE user_id=?", id);
            sql.update("DELETE FROM app_user WHERE id=?", id);
        }
    }

    @Test void authRequiresCsrfAndCredentialsAndHonorsRedisExpiry() throws Exception {
        var browser = new Browser();
        assertEquals("unauthorized", browser.call("GET", "/api/auth/me", null, 401).get("code").asString());
        assertEquals(403, browser.request("POST", "/api/auth/register", "{}", false).statusCode());
        String id = browser.register();
        assertEquals("username_taken", browser.call("POST", "/api/auth/register",
                Map.of("username", browser.name.toUpperCase(), "password", browser.password), 409).get("code").asString());
        browser.login("wrong-fixture", 401);
        browser.login(browser.password, 204);
        assertEquals(id, browser.call("GET", "/api/auth/me", null, 200).get("id").asString());
        var cookie = browser.cookies.getCookieStore().getCookies().stream()
                .filter(c -> c.getName().equals("SESSION")).findFirst().orElseThrow();
        String session = new String(Base64.getDecoder().decode(cookie.getValue()), StandardCharsets.US_ASCII);
        String key = "companion:sessions:sessions:" + UUID.fromString(session);
        assertTrue(redis.expire(key, Duration.ofMillis(1)));
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (Boolean.TRUE.equals(redis.hasKey(key)) && System.nanoTime() < deadline) Thread.sleep(10);
        browser.call("GET", "/api/auth/me", null, 401);
        browser.login(browser.password, 204);
        sql.update("DELETE FROM app_user WHERE id=?", id);
        browser.call("GET", "/api/auth/me", null, 401);
    }

    @Test void capacityRejectionCanRetryExactlyOnceWithoutAnOrphanMessage() throws Exception {
        var browser = new Browser();
        browser.register(); browser.login(browser.password, 204);
        String first = "/api/conversations/" + browser.call("POST", "/api/conversations",
                Map.of("title", "占用"), 201).get("id").asString();
        String second = "/api/conversations/" + browser.call("POST", "/api/conversations",
                Map.of("title", "重试"), 201).get("id").asString();
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var reply = new AgentReply("已收到", "chat", List.of());
        when(agent.stream(any(), any())).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(8, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("stuck fixture");
            call.<AgentClient.DeltaSink>getArgument(1).accept(reply.text());
            return reply;
        });
        String body = json.writeValueAsString(Map.of("text", "合成输入", "clientMessageId", UUID.randomUUID().toString()));
        try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var active = pool.submit(() -> browser.request("POST", first + "/turns", body, true));
            try {
                assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
                var busy = browser.request("POST", second + "/turns", body, true);
                assertEquals(503, busy.statusCode());
                assertEquals("2", busy.headers().firstValue("Retry-After").orElseThrow());
                var error = json.readTree(busy.body());
                assertEquals("agent_busy", error.get("code").asString());
                assertFalse(error.has("turnId"));
                assertEquals(0, browser.call("GET", second + "/messages", null, 200).size());
            } finally { release.countDown(); }
            assertTrue(active.get(5, java.util.concurrent.TimeUnit.SECONDS).body().contains("event:done"));
        }
        var retry = browser.request("POST", second + "/turns", body, true);
        assertEquals(200, retry.statusCode());
        assertTrue(retry.body().contains("event:done"));
        assertEquals(2, browser.call("GET", second + "/messages", null, 200).size());
        verify(agent, times(2)).stream(any(), any());
    }

    @Test void ownerCanReadRecoverAndDeleteOnlyTheirConversationAndMemories() throws Exception {
        var owner = new Browser();
        var other = new Browser();
        owner.register(); owner.login(owner.password, 204);
        other.register(); other.login(other.password, 204);
        var row = owner.call("POST", "/api/conversations", Map.of("title", "合成会话"), 201);
        String id = row.get("id").asString();
        String path = "/api/conversations/" + id;
        assertEquals(id, owner.call("GET", "/api/conversations", null, 200).get(0).get("id").asString());
        assertEquals("新标题", owner.call("PUT", path, Map.of("title", "新标题"), 200).get("title").asString());
        other.call("GET", path + "/messages", null, 404);
        assertEquals(0, other.call("GET", "/api/conversations", null, 200).size());
        other.call("DELETE", path, null, 404);
        other.call("PUT", path, Map.of("title", "无权限"), 404);

        String memory = owner.call("POST", "/api/memories", Map.of("text", "简短"), 201).get("id").asString();
        assertEquals(1, owner.call("GET", "/api/memories", null, 200).size());
        assertEquals(0, other.call("GET", "/api/memories", null, 200).size());
        other.call("PUT", "/api/memories/" + memory, Map.of("text", "修改", "enabled", false), 404);
        owner.call("PUT", "/api/memories/" + memory, Map.of("text", "简短", "enabled", false), 200);
        owner.call("DELETE", "/api/memories/" + memory, null, 204);

        var reply = new AgentReply("你好", "chat", List.of());
        when(agent.preview(any())).thenReturn(reply);
        assertEquals("chat", owner.call("POST", path + "/preview", Map.of("text", "你好"), 200).get("mode").asString());
        when(agent.stream(any(), any())).thenThrow(new ApiException(504, "agent_timeout"))
                .thenAnswer(call -> { call.<AgentClient.DeltaSink>getArgument(1).accept(reply.text()); return reply; });
        var failed = Map.of("text", "测试", "clientMessageId", UUID.randomUUID().toString());
        var error = owner.request("POST", path + "/turns", json.writeValueAsString(failed), true);
        assertEquals(200, error.statusCode());
        assertTrue(error.body().contains("event:error") && !error.body().contains("event:done"));
        var ok = Map.of("text", "再聊一轮", "clientMessageId", UUID.randomUUID().toString());
        var stream = owner.request("POST", path + "/turns", json.writeValueAsString(ok), true);
        assertEquals(200, stream.statusCode());
        assertTrue(stream.body().contains("event:done"));
        var duplicate = owner.call("POST", path + "/turns", ok, 409);
        assertEquals("duplicate_turn", duplicate.get("code").asString());
        String turn = path + "/turns/" + duplicate.get("turnId").asString();
        assertEquals("completed", owner.call("GET", turn, null, 200).get("status").asString());
        other.call("GET", turn, null, 404);
        assertEquals("message_id_conflict", owner.call("POST", path + "/turns",
                Map.of("clientMessageId", ok.get("clientMessageId"), "text", "改了"), 409).get("code").asString());
        verify(agent, times(2)).stream(any(), any());
        var latest = owner.call("GET", path + "/messages?limit=1", null, 200);
        assertEquals("assistant", latest.get(0).get("role").asString());
        assertEquals("failed", owner.call("GET", path + "/messages?limit=1&offset=2", null, 200)
                .get(0).get("status").asString());
        owner.call("GET", path + "/messages?limit=0", null, 400);
        owner.call("DELETE", path, null, 204);
        owner.call("GET", path + "/messages", null, 404);
    }
}
