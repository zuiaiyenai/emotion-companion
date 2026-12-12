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
        "spring.profiles.active=default", "management.server.port=0", "spring.data.redis.database=13", "companion.followup.scheduler-enabled=false"})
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
    @Autowired ChatStore chat;
    @Autowired StyleStore styles;
    @Autowired FollowupStore followups;
    @Autowired AgreementProof proof;
    @Autowired JdbcTemplate sql;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean StringRedisTemplate redis;
    @MockitoBean AgentClient agent;
    final List<String> accounts = new ArrayList<>();

    class Browser {
        final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();
        final String name = "伴语" + UUID.randomUUID().toString();
        final String password = "Aa1" + UUID.randomUUID().toString().replace("-", "");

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

        String answer() throws Exception {
            String question = call("POST", "/api/auth/captcha", null, 200).get("question").asString();
            String[] terms = question.split(" \\+ ");
            return Integer.toString(Integer.parseInt(terms[0]) + Integer.parseInt(terms[1]));
        }

        Map<String, String> registration(String username, String secret, String confirmation, String answer) {
            return Map.of("username", username, "password", secret, "confirmPassword", confirmation, "captchaAnswer", answer);
        }

        String register() throws Exception {
            String id = call("POST", "/api/auth/register", registration(name, password, password, answer()), 201)
                    .get("id").asString();
            accounts.add(id);
            return id;
        }

        void login(String secret, int status) throws Exception {
            loginAs(name, secret, status);
        }

        String sessionId() {
            String cookie = cookies.getCookieStore().getCookies().stream().filter(value -> value.getName().equals("SESSION"))
                    .findFirst().orElseThrow().getValue();
            return new String(Base64.getDecoder().decode(cookie.replace("\"", "")), StandardCharsets.UTF_8);
        }

        void loginAs(String username, String secret, int status) throws Exception {
            assertEquals(status, request("POST", "/api/auth/login",
                    "username=" + java.net.URLEncoder.encode(username, StandardCharsets.UTF_8) + "&password=" + secret, true).statusCode());
        }
    }

    @AfterEach void cleanFixtures() {
        redis.delete("companion:rate:login:127.0.0.1");
        redis.delete("companion:rate:register:127.0.0.1"); // isolated HTTP-test database 13
        for (String id : accounts) {
            sql.update("DELETE FROM conversation WHERE user_id=?", id);
            sql.update("DELETE FROM user_memory WHERE user_id=?", id);
            sql.update("DELETE FROM app_user WHERE id=?", id);
        }
    }

    @Test
    void accountDeletionRequiresLoginCsrfPasswordAndTypedConfirmation() throws Exception {
        var browser = new Browser();
        var route = "/api/auth/delete-account";
        var confirm = Map.of("password", browser.password, "confirmation", "注销账号");
        browser.call("POST", route, confirm, 401);
        String owner = browser.register();
        browser.login(browser.password, 204);
        assertEquals(403, browser.request("POST", route, json.writeValueAsString(confirm), false).statusCode());
        assertEquals("account_confirmation_required", browser.call("POST", route,
                Map.of("password", browser.password, "confirmation", "取消"), 400).get("code").asString());
        assertEquals("account_password_incorrect", browser.call("POST", route,
                Map.of("password", "wrong123", "confirmation", "注销账号"), 403).get("code").asString());
        assertEquals(owner, browser.call("GET", "/api/auth/me", null, 200).get("id").asString());
    }

    @Test
    void accountDeletionRevokesAllSessionsCascadesRowsAndStopsClaimedJobs() throws Exception {
        var browser = new Browser();
        var second = new Browser();
        var other = new Browser();
        String owner = browser.register();
        String otherId = other.register();
        browser.login(browser.password, 204);
        second.loginAs(browser.name, browser.password, 204);
        other.login(other.password, 204);
        String otherConversation = chat.createConversation(otherId, "保留此会话").id();
        String conversation = chat.createConversation(owner, "注销验收").id();
        chat.saveCompanion(owner, new CompanionProfile("小树", "steady", "listen"));
        chat.saveMemorySettings(owner, new MemoryScope.Settings(true, List.of()));
        followups.saveSettings(owner, new Followup.Settings(true, "Asia/Shanghai", null, null, 3));
        var stamp = java.time.Instant.now();
        var completed = makeAgreement(owner, conversation, stamp, stamp.plusSeconds(60));
        var active = makeAgreement(owner, conversation, stamp, stamp.plusSeconds(120));
        var future = makeAgreement(owner, conversation, stamp, stamp.plusSeconds(180));
        assertTrue(followups.deliver(followups.claim(completed, stamp.plusSeconds(62)), "合成回访", stamp.plusSeconds(63)));
        var claim = followups.claim(active, stamp.plusSeconds(125));
        assertNotNull(claim);
        var memory = chat.createMemory(owner, new MemoryCreate("喜欢拼图", null, "interest", active.id(), true));
        var turn = chat.begin(conversation, owner, new Send("推荐一个爱好", UUID.randomUUID().toString()));
        assertTrue(chat.complete(turn.id(), new AgentReply("拼图", "chat", List.of(), memory.id(), true)));
        var features = json.readValue("""
            {"length":"balanced","tone":"soft","humor":"none","emotion":"reflective","comfort":"listen",
             "advice":"onlyAsked","questions":"rare","cadence":"even","warmth":"warm","happy":"acknowledge",
             "sad":"listen","expressions":["acknowledge"]}
            """, StyleProfile.Features.class);
        var card = styles.create(owner, new StyleProfile.Save("注销样本", "", features, StyleProfile.Source.description, true));
        styles.choose(owner, new StyleProfile.Selection(card.id(), false));
        var draft = browser.call("POST", "/api/styles/imports", Map.of("source", "txt", "text", "合成片段"), 201)
                .get("id").asString();
        var otherDraft = other.call("POST", "/api/styles/imports", Map.of("source", "txt", "text", "继续保留"), 201)
                .get("id").asString();
        List<String> sessionIds = List.of(browser.sessionId(), second.sessionId());
        String otherSession = other.sessionId();
        for (String id : sessionIds) assertTrue(redis.hasKey("companion:sessions:sessions:" + id));

        var payload = Map.of("password", browser.password, "confirmation", "注销账号");
        browser.call("POST", "/api/auth/delete-account", payload, 204);
        for (String table : List.of("companion_profile", "conversation", "followup_settings", "followup_execution",
                "companion_agreement", "memory_settings", "user_memory", "communication_style", "companion_style_selection")) {
            assertEquals(0, sql.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id=?", Integer.class, owner), table);
        }
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM chat_turn WHERE conversation_id=?", Integer.class, conversation));
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM chat_message WHERE turn_id=?", Integer.class, turn.id()));
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM app_user WHERE id=?", Integer.class, owner));
        assertFalse(redis.hasKey("companion:style-import:" + owner + ":" + draft));
        assertFalse(redis.hasKey("companion:rate:style-import:" + owner));
        assertFalse(redis.hasKey("companion:rate:account-deletion:" + owner));
        for (String id : sessionIds) assertFalse(redis.hasKey("companion:sessions:sessions:" + id));
        assertTrue(redis.hasKey("companion:sessions:sessions:" + otherSession));
        assertTrue(redis.hasKey("companion:style-import:" + otherId + ":" + otherDraft));

        assertFalse(followups.deliver(claim, "注销后不可投递", stamp.plusSeconds(126)));
        followups.retry(claim, stamp.plusSeconds(126));
        assertNull(followups.claim(future, stamp.plusSeconds(185)));
        assertTrue(followups.due(stamp.plusSeconds(185)).stream().noneMatch(job -> owner.equals(job.owner())));
        second.call("GET", "/api/conversations/" + conversation + "/messages", null, 401);
        second.call("POST", "/api/auth/delete-account", payload, 401);
        other.call("GET", "/api/conversations/" + conversation + "/messages", null, 404);
        other.call("GET", "/api/conversations/" + otherConversation + "/messages", null, 200);
        browser.login(browser.password, 401);
        assertNotEquals(owner, browser.register());
        browser.login(browser.password, 204);
        assertEquals(0, browser.call("GET", "/api/conversations", null, 200).size());
    }

    @Test
    void redisCleanupFailureRollsBackTheAccountAndTheOperationCanBeRetried() throws Exception {
        var browser = new Browser();
        String owner = browser.register();
        browser.login(browser.password, 204);
        String conversation = chat.createConversation(owner, "保留到注销成功").id();
        doThrow(new org.springframework.data.redis.RedisConnectionFailureException("synthetic cleanup outage"))
                .doCallRealMethod().when(redis).scan(any(org.springframework.data.redis.core.ScanOptions.class));
        var body = Map.of("password", browser.password, "confirmation", "注销账号");
        browser.call("POST", "/api/auth/delete-account", body, 503);
        assertEquals(owner, browser.call("GET", "/api/auth/me", null, 200).get("id").asString());
        browser.call("GET", "/api/conversations/" + conversation + "/messages", null, 200);
        browser.call("POST", "/api/auth/delete-account", body, 204);
        browser.call("GET", "/api/auth/me", null, 401);
    }

    @Test
    void racingLoginCannotKeepAnAuthenticatedSessionAfterDeletion() throws Exception {
        var ownerBrowser = new Browser();
        var concurrentBrowser = new Browser();
        ownerBrowser.register();
        ownerBrowser.login(ownerBrowser.password, 204);
        var deletion = Map.of("password", ownerBrowser.password, "confirmation", "注销账号");
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var delete = pool.submit(() -> {
                start.await();
                ownerBrowser.call("POST", "/api/auth/delete-account", deletion, 204);
                return true;
            });
            var login = pool.submit(() -> {
                start.await();
                return concurrentBrowser.request("POST", "/api/auth/login",
                        "username=" + java.net.URLEncoder.encode(ownerBrowser.name, StandardCharsets.UTF_8)
                        + "&password=" + ownerBrowser.password, true).statusCode();
            });
            start.countDown();
            assertTrue(delete.get(15, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(List.of(204, 401).contains(login.get(15, java.util.concurrent.TimeUnit.SECONDS)));
        }
        concurrentBrowser.call("GET", "/api/auth/me", null, 401);
    }

    private Followup.Candidate makeAgreement(String owner, String conversation, java.time.Instant stamp, java.time.Instant due) {
        var turn = chat.begin(conversation, owner, new Send("回访合成事项", UUID.randomUUID().toString()));
        assertTrue(chat.complete(turn.id(), new AgentReply("收到", "chat", List.of())));
        String message = sql.queryForObject("SELECT id FROM chat_message WHERE turn_id=? AND role='user'", String.class, turn.id());
        String zone = "Asia/Shanghai";
        var confirm = new Followup.Confirm(message, message, proof.issue(owner, conversation, message, stamp),
                "回访合成事项", java.time.LocalDateTime.ofInstant(due, java.time.ZoneId.of(zone)), zone, true);
        var agreement = followups.confirm(owner, conversation, confirm, stamp);
        return new Followup.Candidate(agreement.id(), owner, conversation);
    }

    @Test void registrationValidatesPasswordsAndConsumesTheSessionChallenge() throws Exception {
        var browser = new Browser();
        var path = "/api/auth/register";
        String answer = browser.answer();
        for (String weak : List.of("abc123", "1234567", "abcdefg")) {
            browser.call("POST", path, browser.registration(browser.name, weak, weak, answer), 400);
        }
        assertEquals("password_mismatch", browser.call("POST", path,
                browser.registration(browser.name, "Abc1234", "Abc1235", answer), 400).get("code").asString());
        var body = browser.registration(browser.name, "Abc1234", "Abc1234", answer);
        assertEquals("captcha_invalid", new Browser().call("POST", path, body, 400).get("code").asString());
        assertEquals("captcha_invalid", browser.call("POST", path,
                browser.registration(browser.name, "Abc1234", "Abc1234", "99"), 400).get("code").asString());
        assertEquals("captcha_invalid", browser.call("POST", path, body, 400).get("code").asString());
        accounts.add(browser.call("POST", path, browser.registration(browser.name, "Abc1234", "Abc1234", browser.answer()), 201)
                .get("id").asString());
        browser.login("Abc1234", 204);
    }

    @Test void existingAccountCanStillLogInWithItsOriginalPassword() throws Exception {
        var browser = new Browser();
        String id = UUID.randomUUID().toString();
        String legacy = "old-password";
        String hash = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(legacy);
        sql.update("INSERT INTO app_user(id,username,password_hash) VALUES (?,?,?)", id, browser.name, hash);
        accounts.add(id);
        browser.login(legacy, 204);
    }

    @Test void authRequiresCsrfAndCredentialsAndHonorsRedisExpiry() throws Exception {
        var browser = new Browser();
        assertEquals("unauthorized", browser.call("GET", "/api/auth/me", null, 401).get("code").asString());
        assertEquals(403, browser.request("POST", "/api/auth/register", "{}", false).statusCode());
        String id = browser.register();
        assertEquals("username_taken", browser.call("POST", "/api/auth/register",
                browser.registration(browser.name.toUpperCase(), browser.password, browser.password, browser.answer()), 409).get("code").asString());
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
        when(agent.stream(any(), any(), anyLong())).thenAnswer(call -> {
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
        verify(agent, times(2)).stream(any(), any(), anyLong());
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

        String memory = owner.call("POST", "/api/memories", Map.of("text", "简短", "confirmed", true), 201).get("id").asString();
        assertEquals(1, owner.call("GET", "/api/memories", null, 200).size());
        assertEquals(0, other.call("GET", "/api/memories", null, 200).size());
        other.call("PUT", "/api/memories/" + memory, Map.of("text", "修改", "enabled", false), 404);
        owner.call("PUT", "/api/memories/" + memory, Map.of("text", "简短", "enabled", false), 200);
        owner.call("DELETE", "/api/memories/" + memory, null, 204);

        var reply = new AgentReply("你好", "chat", List.of());
        when(agent.preview(any())).thenReturn(reply);
        assertEquals("chat", owner.call("POST", path + "/preview", Map.of("text", "你好"), 200).get("mode").asString());
        when(agent.stream(any(), any(), anyLong())).thenThrow(new ApiException(504, "agent_timeout"))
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
        verify(agent, times(2)).stream(any(), any(), anyLong());
        var latest = owner.call("GET", path + "/messages?limit=1", null, 200);
        assertEquals("assistant", latest.get(0).get("role").asString());
        assertEquals("failed", owner.call("GET", path + "/messages?limit=1&offset=2", null, 200)
                .get(0).get("status").asString());
        owner.call("GET", path + "/messages?limit=0", null, 400);
        owner.call("DELETE", path, null, 204);
        owner.call("GET", path + "/messages", null, 404);
    }
}
