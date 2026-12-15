package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = {"spring.config.location=classpath:/application.yml",
        "spring.config.additional-location=", "spring.profiles.active=default", "companion.followup.scheduler-enabled=false"})
@EnabledIfEnvironmentVariable(named = "COMPANION_IT", matches = "true")
class ControlledMemoryIntegrationTest {
    @Autowired ChatStore store;
    @Autowired JdbcTemplate sql;

    private final String owner = UUID.randomUUID().toString();
    private final String other = UUID.randomUUID().toString();
    private String conversation;

    @BeforeEach
    void setup() {
        for (String id : List.of(owner, other)) {
            sql.update("INSERT INTO app_user(id,username,password_hash) VALUES (?,?,?)", id, id, "disabled-fixture");
        }
        conversation = store.createConversation(owner, "合成记忆会话").id();
    }

    @AfterEach
    void cleanup() {
        for (String id : List.of(owner, other)) {
            sql.update("DELETE FROM conversation WHERE user_id=?", id);
            sql.update("DELETE FROM user_memory WHERE user_id=?", id);
            sql.update("DELETE FROM app_user WHERE id=?", id);
        }
    }

    @Test
    void confirmedSourceAndSettingsAreIsolatedAcrossUsersAndConversations() {
        var message = send("我一直很喜欢画画。", "普通回复", null, false);
        assertEquals("我一直很喜欢画画。", store.suggestionSource(conversation, owner, message));
        assertTrue(store.memories(owner).isEmpty());
        assertEquals(404, assertThrows(ApiException.class, () -> store.suggestionSource(conversation, other, message)).status);
        var wrong = new MemoryCreate("画画", message, "interest", null, false);
        assertEquals("memory_confirmation_required", assertThrows(ApiException.class, () -> store.createMemory(owner, wrong)).code);
        assertEquals(404, assertThrows(ApiException.class,
                () -> store.createMemory(other, new MemoryCreate("画画", message, "interest", null, true))).status);
        var saved = store.createMemory(owner, new MemoryCreate("我喜欢画画", message, "interest", null, true));
        assertEquals(conversation, saved.sourceConversationId());
        assertTrue(store.memories(other).isEmpty());
        String sibling = store.createConversation(owner, "跨会话").id();
        assertEquals(saved.id(), store.preview(sibling, owner, "最近不知道做什么好").memoryCandidates().getFirst().id());
        store.saveMemorySettings(owner, new MemoryScope.Settings(true, List.of("interest")));
        assertTrue(store.preview(sibling, owner, "想画画").memoryCandidates().isEmpty());
        store.saveMemorySettings(owner, new MemoryScope.Settings(false, List.of()));
        assertEquals("memory_disabled", assertThrows(ApiException.class,
                () -> store.createMemory(owner, new MemoryCreate("手动保存", null))).code);
        assertTrue(store.preview(sibling, owner, "想画画").memoryCandidates().isEmpty());
        assertTrue(store.memorySettings(other).enabled());
        store.saveMemorySettings(owner, new MemoryScope.Settings(true, List.of()));
        assertEquals(saved.id(), store.preview(sibling, owner, "想画画").memoryCandidates().getFirst().id());
    }

    @Test
    void listeningPreferencesRespectBothLegacyAndCurrentPrivacyBoundaries() {
        String sibling = store.createConversation(owner, "跨会话偏好").id();
        String foreign = store.createConversation(other, "隔离").id();
        String text = "我更需要先被倾听";
        String question = "你记得我的偏好吗？";
        var current = store.createMemory(owner, new MemoryCreate(text, null, null, null, true));
        assertEquals("preference", current.category());
        assertEquals(current.id(), store.preview(sibling, owner, question).memoryCandidates().getFirst().id());
        assertTrue(store.preview(foreign, other, question).memoryCandidates().isEmpty());
        assertEquals(404, assertThrows(ApiException.class, () -> store.preview(sibling, other, question)).status);
        store.deleteMemory(current.id(), owner);
        assertTrue(store.preview(sibling, owner, question).memoryCandidates().isEmpty());

        var old = store.createMemory(owner, new MemoryCreate(text, null, "other", null, true));
        assertEquals("other", old.category());
        for (String category : List.of("preference", "other")) {
            store.saveMemorySettings(owner, new MemoryScope.Settings(true, List.of(category)));
            assertTrue(store.preview(sibling, owner, question).memoryCandidates().isEmpty());
        }
        store.saveMemorySettings(owner, new MemoryScope.Settings(true, List.of()));
        assertEquals(old.id(), store.preview(sibling, owner, question).memoryCandidates().getFirst().id());
        store.updateMemory(old.id(), owner, new MemoryUpdate(text, false));
        assertTrue(store.preview(sibling, owner, question).memoryCandidates().isEmpty());
        assertEquals("other", MemoryScope.category(null, "我更需要先被倾听吗？"));
        assertEquals("goal", MemoryScope.category("goal", text));
    }

    @Test
    void hardDeletionRemovesCandidatesAndCutsOffSourceAndDerivedReplies() {
        var message = send("我很喜欢画蓝鲸。", "上次你说喜欢画蓝鲸", null, false);
        var saved = store.createMemory(owner, new MemoryCreate("我喜欢画蓝鲸", message, "interest", null, true));
        assertTrue(store.preview(conversation, owner, "继续").history().stream().anyMatch(m -> m.text().contains("画蓝鲸")));
        store.saveMemorySettings(owner, new MemoryScope.Settings(true, List.of("interest")));
        assertTrue(store.preview(conversation, owner, "继续").history().isEmpty());
        store.saveMemorySettings(owner, new MemoryScope.Settings(true, List.of()));
        send("周末可以做什么？", "可以继续画蓝鲸", saved.id(), true);
        store.deleteMemory(saved.id(), owner);
        var input = store.preview(conversation, owner, "继续刚才的话题");
        assertTrue(input.memoryCandidates().isEmpty());
        assertFalse(input.history().stream().anyMatch(m -> m.text().contains("画蓝鲸")));
        assertTrue(store.messages(conversation, owner, 20, 0).stream().anyMatch(m -> m.text().contains("画蓝鲸")));
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM user_memory WHERE id=?", Integer.class, saved.id()));
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM chat_turn WHERE used_memory_id=?", Integer.class, saved.id()));
    }

    @Test
    void deicticForgetDeletesWithoutModelAndDoesNotDeleteUnrelatedMemoryOnRetry() {
        var saved = store.createMemory(owner, new MemoryCreate("我喜欢画画", null, "interest", null, true));
        var unrelated = store.createMemory(owner, new MemoryCreate("我喜欢阅读", null, "interest", null, true));
        send("今天可以做什么", "可以画画", saved.id(), true);
        var local = store.begin(conversation, owner, new Send("这件事以后不要记住。", UUID.randomUUID().toString()));
        assertNotNull(local.localReply());
        assertTrue(local.localReply().text().contains("已删除"));
        assertTrue(local.input().memoryCandidates().isEmpty());
        store.complete(local.id(), local.localReply());
        assertEquals(List.of(unrelated.id()), store.memories(owner).stream().map(Memory::id).toList());
        var repeated = store.begin(conversation, owner, new Send("这件事以后不要记住。", UUID.randomUUID().toString()));
        assertFalse(repeated.localReply().text().contains("已删除"));
        assertEquals(List.of(unrelated.id()), store.memories(owner).stream().map(Memory::id).toList());
    }

    @Test
    void forgetOfUnsavedSourceSuppressesItAndRetainsOriginalChat() {
        send("我最近练习蓝鲸速写。", "聊聊速写", null, false);
        var command = store.begin(conversation, owner, new Send("我希望你以后不要记住这件事。", UUID.randomUUID().toString()));
        assertTrue(command.localReply().text().contains("上下文排除"));
        store.complete(command.id(), command.localReply());
        assertTrue(store.preview(conversation, owner, "继续").history().isEmpty());
        assertEquals(4, store.messages(conversation, owner, 20, 0).size());
    }

    @Test
    void linkingUsesOwnedAgreementAndDeletionOnlyDetaches() {
        var message = send("明晚问候我", "好的，请确认。", null, false);
        var agreement = UUID.randomUUID().toString();
        sql.update("""
                INSERT INTO companion_agreement (id,user_id,conversation_id,source_message_id,content,
                    planned_at,zone_id,status,next_attempt_at) VALUES (?,?,?,?,?,now(),'Asia/Shanghai','pending',now())
                """, agreement, owner, conversation, message, "合成约定");
        var memory = store.createMemory(owner, new MemoryCreate("喜欢简短回访", null, "preference", agreement, true));
        assertEquals(agreement, memory.agreementId());
        assertEquals(404, assertThrows(ApiException.class, () ->
                store.createMemory(other, new MemoryCreate("不应关联", null, "other", agreement, true))).status);
        sql.update("DELETE FROM companion_agreement WHERE id=?", agreement);
        assertNull(store.memories(owner).getFirst().agreementId());
        assertEquals(memory.id(), store.memories(owner).getFirst().id());
    }

    private String send(String text, String reply, String memoryId, boolean mentioned) {
        var turn = store.begin(conversation, owner, new Send(text, UUID.randomUUID().toString()));
        assertTrue(store.complete(turn.id(), new AgentReply(reply, "chat", List.of(), memoryId, mentioned)));
        return sql.queryForObject("SELECT id FROM chat_message WHERE turn_id=? AND role='user'", String.class, turn.id());
    }
}
