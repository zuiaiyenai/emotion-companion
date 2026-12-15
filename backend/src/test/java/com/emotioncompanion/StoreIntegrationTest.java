package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = {"spring.config.location=classpath:/application.yml", "spring.config.additional-location=", "spring.profiles.active=default"})
@EnabledIfEnvironmentVariable(named = "COMPANION_IT", matches = "true")
class StoreIntegrationTest {
    @Autowired ChatStore store;
    @Autowired JdbcTemplate sql;
    @Autowired RateLimit limits;
    private final String owner = UUID.randomUUID().toString();
    private String conversation;

    @BeforeEach
    void createFixture() {
        sql.update("INSERT INTO app_user(id,username,password_hash) VALUES (?,?,?)", owner, owner, "disabled-fixture");
        conversation = store.createConversation(owner, "合成并发会话").id();
    }

    @AfterEach
    void removeFixture() {
        sql.update("DELETE FROM conversation WHERE user_id=?", owner);
        sql.update("DELETE FROM user_memory WHERE user_id=?", owner);
        sql.update("DELETE FROM app_user WHERE id=?", owner);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void concurrentSubmissionsCreateOneTurn(boolean sameClientId) throws Exception {
        var firstRequest = new Send("第一条消息", UUID.randomUUID().toString());
        var secondRequest = sameClientId ? firstRequest : new Send("另一条消息", UUID.randomUUID().toString());
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(submitTogether(gate, firstRequest));
            var second = pool.submit(submitTogether(gate, secondRequest));
            var expectedConflict = sameClientId ? "duplicate_turn" : "generation_in_progress";
            assertEquals(java.util.Set.of("accepted", expectedConflict),
                    java.util.Set.of(first.get(8, TimeUnit.SECONDS), second.get(8, TimeUnit.SECONDS)));
        }
        assertEquals(1, store.messages(conversation, owner, 10, 0).size());
        String winner = sql.queryForObject("SELECT client_message_id FROM chat_turn WHERE conversation_id=?",
                String.class, conversation);
        assertEquals("message_id_conflict", assertThrows(ApiException.class,
                () -> store.begin(conversation, owner, new Send("不同的内容", winner))).code);
    }

    private Callable<String> submitTogether(CyclicBarrier gate, Send request) {
        return () -> {
            gate.await(5, TimeUnit.SECONDS);
            try {
                store.begin(conversation, owner, request);
                return "accepted";
            } catch (ApiException error) {
                return error.code;
            }
        };
    }

    @Test
    void databaseEnforcesBothUniquenessConstraints() {
        var request = new Send("准备好了", UUID.randomUUID().toString());
        var turn = store.begin(conversation, owner, request);
        String insert = "INSERT INTO chat_turn(id,conversation_id,client_message_id,status,deadline) VALUES (?,?,?,?,now())";
        assertThrows(DataIntegrityViolationException.class, () -> sql.update(insert, UUID.randomUUID().toString(),
                conversation, UUID.randomUUID().toString(), "generating"));
        store.fail(turn.id());
        assertThrows(DataIntegrityViolationException.class, () -> sql.update(insert, UUID.randomUUID().toString(),
                conversation, request.clientMessageId(), "failed"));
        assertEquals("failed", store.turn(conversation, turn.id(), owner).status());
    }

    @Test
    void assistantInsertFailureRollsBackStatusChange() {
        var turn = store.begin(conversation, owner, new Send("请听我说", UUID.randomUUID().toString()));
        sql.update("INSERT INTO chat_message(id,turn_id,role,text) VALUES (?,?,'assistant','fixture')",
                UUID.randomUUID().toString(), turn.id());
        assertThrows(DataIntegrityViolationException.class,
                () -> store.complete(turn.id(), new AgentReply("收到", "listen", List.of())));
        assertEquals("generating", store.turn(conversation, turn.id(), owner).status());
        sql.update("DELETE FROM chat_message WHERE turn_id=? AND role='assistant'", turn.id());
        store.fail(turn.id());
        assertFalse(store.complete(turn.id(), new AgentReply("迟到的结果", "listen", List.of())));
        assertEquals(List.of("user"), store.messages(conversation, owner, 10, 0).stream().map(Message::role).toList());
    }

    @Test
    void memoryChangesTakeEffectOnNextReadForTheOwner() {
        Memory m = store.createMemory(owner, new MemoryCreate("简短一点", null));
        assertEquals(List.of("简短一点"), store.preview(conversation, owner, "你好").memoryCandidates().stream().map(MemoryCandidate::text).toList());
        store.updateMemory(m.id(), owner, new MemoryUpdate("慢一点", false));
        assertTrue(store.preview(conversation, owner, "你好").memoryCandidates().stream().map(MemoryCandidate::text).toList().isEmpty());
        store.updateMemory(m.id(), owner, new MemoryUpdate("慢一点", true));
        assertEquals(List.of("慢一点"), store.preview(conversation, owner, "你好").memoryCandidates().stream().map(MemoryCandidate::text).toList());
        assertEquals(404, assertThrows(ApiException.class, () -> store.deleteMemory(m.id(), "different-user")).status);
        store.deleteMemory(m.id(), owner);
        assertTrue(store.preview(conversation, owner, "你好").memoryCandidates().stream().map(MemoryCandidate::text).toList().isEmpty());
    }

    @Test
    void realRedisEnforcesTheWindowForAnIsolatedKey() {
        limits.check("audit:" + owner, 1);
        assertEquals(429, assertThrows(ApiException.class, () -> limits.check("audit:" + owner, 1)).status);
    }
}
