package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
class ChatStore {
    private final ChatMapper db;
    private final ObjectMapper json;

    ChatStore(ChatMapper db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    List<Conversation> conversations(String userId) {
        return db.conversations(userId);
    }

    @Transactional
    Conversation createConversation(String userId, String title) {
        lockMemoryOwner(userId);
        String id = UUID.randomUUID().toString();
        db.insertConversation(id, userId, title.strip());
        return owned(id, userId);
    }

    @Transactional
    Conversation renameConversation(String id, String userId, String title) {
        if (db.renameConversation(id, userId, title.strip()) != 1) {
            throw missing();
        }
        return owned(id, userId);
    }

    void deleteConversation(String id, String userId) {
        if (db.deleteConversation(id, userId) != 1) {
            throw missing();
        }
    }

    @Transactional(readOnly = true)
    List<Message> messages(String id, String userId, int limit, int offset) {
        owned(id, userId);
        if (limit < 1 || limit > 200 || offset < 0) {
            throw new ApiException(400, "invalid_page");
        }
        return oldestFirst(db.messages(id, userId, limit, offset));
    }

    Turn turn(String id, String turnId, String userId) {
        Turn turn = db.turn(id, turnId, userId);
        if (turn == null) {
            throw missing();
        }
        return turn;
    }

    @Transactional(readOnly = true)
    AgentInput preview(String id, String userId, String text) {
        owned(id, userId);
        return request(id, userId, text);
    }

    @Transactional
    BeginTurn begin(String id, String userId, Send body) {
        String forgetTarget = MemoryScope.forgetTarget(body.text());
        lockMemoryOwner(userId);
        if (db.lockConversation(id, userId) == null) {
            throw missing();
        }
        Turn duplicate = db.byClientId(id, body.clientMessageId());
        if (duplicate != null) {
            String code = body.text().strip().equals(db.userText(duplicate.id()))
                    ? "duplicate_turn" : "message_id_conflict";
            throw new ApiException(409, code, duplicate.id());
        }
        Turn active = db.generating(id);
        if (active != null) {
            throw new ApiException(409, "generation_in_progress", active.id());
        }
        AgentReply local = forgetTarget == null ? null : forget(id, userId, forgetTarget);
        AgentInput input = local == null ? request(id, userId, body.text())
                : new AgentInput(body.text().strip(), List.of(), List.of(), null);
        String turn = UUID.randomUUID().toString();
        db.insertTurn(turn, id, body.clientMessageId());
        db.insertMessage(UUID.randomUUID().toString(), turn, "user", input.text(), "[]");
        db.touchConversation(id);
        if (local != null) db.hideMemorySource(turn, userId);
        return new BeginTurn(turn, input, local);
    }

    @Transactional
    boolean complete(String id, AgentReply reply) {
        if (db.completeTurn(id) != 1) {
            return false;
        }
        if (reply.memoryId() != null) db.recordUsedMemory(id, reply.memoryId(), reply.memoryMentioned());
        db.insertMessage(UUID.randomUUID().toString(), id, "assistant", reply.text(),
                json.writeValueAsString(reply.sources()));
        return true;
    }

    void fail(String id) {
        db.failTurn(id);
    }

    @Scheduled(fixedDelay = 10_000)
    void expireTurns() {
        db.expireTurns();
    }

    CompanionProfile companion(String userId) {
        return db.companion(userId);
    }

    @Transactional
    void saveCompanion(String userId, CompanionProfile profile) {
        lockMemoryOwner(userId);
        db.saveCompanion(userId, profile);
    }

    List<Memory> memories(String userId) {
        return db.memories(userId);
    }

    @Transactional
    Memory createMemory(String userId, MemoryCreate body) {
        if (!body.confirmed()) throw new ApiException(400, "memory_confirmation_required");
        lockMemoryOwner(userId);
        if (!memorySettings(userId).enabled()) throw new ApiException(409, "memory_disabled");
        String source = body.sourceMessageId();
        if (source != null) {
            String conversation = db.sourceConversation(source, userId);
            if (conversation == null || db.lockConversation(conversation, userId) == null) throw missing();
        }
        checkAgreement(userId, body.agreementId());
        String id = UUID.randomUUID().toString();
        if (db.memoryCount(userId) >= 100) {
            throw new ApiException(409, "memory_limit");
        }
        db.insertMemory(id, userId, body.text().strip(), source, MemoryScope.category(body.category(), body.text()), body.agreementId());
        return db.memory(id, userId);
    }

    @Transactional
    Memory updateMemory(String id, String userId, MemoryUpdate body) {
        lockMemoryOwner(userId);
        checkAgreement(userId, body.agreementId());
        if (db.updateMemory(id, userId, body.text().strip(), body.enabled(), body.category(), body.agreementId()) != 1) {
            throw missing();
        }
        return db.memory(id, userId);
    }

    @Transactional
    void deleteMemory(String id, String userId) {
        lockMemoryOwner(userId);
        Memory item = db.memory(id, userId);
        if (item == null) throw missing();
        removeMemory(userId, item);
    }

    private void removeMemory(String owner, Memory item) {
        if (item.sourceMessageId() != null) db.hideMemorySourceMessage(item.sourceMessageId(), owner);
        if (db.deleteMemory(item.id(), owner) != 1) throw missing();
    }

    MemoryScope.Settings memorySettings(String owner) {
        var stored = db.memorySettings(owner);
        return stored == null ? MemoryScope.DEFAULT : stored.view();
    }

    @Transactional
    MemoryScope.Settings saveMemorySettings(String owner, MemoryScope.Settings settings) {
        lockMemoryOwner(owner);
        var paused = settings.pausedCategories().stream().distinct().sorted().toList();
        db.saveMemorySettings(owner, settings.enabled(), String.join(",", paused));
        return new MemoryScope.Settings(settings.enabled(), paused);
    }

    String suggestionSource(String conversation, String owner, String source) {
        String text = db.suggestionSource(source, owner, conversation);
        if (text == null) throw missing();
        return text;
    }

    private AgentReply forget(String conversation, String owner, String target) {
        var recent = target.isEmpty() ? db.recentMemoryTurn(conversation, owner) : null;
        var matching = db.memories(owner).stream().filter(item -> target.isEmpty()
                ? recent != null && (item.id().equals(recent.usedMemoryId())
                    || recent.userMessageId().equals(item.sourceMessageId()))
                : MemoryScope.normalize(item.text()).equals(target)).toList();
        String acknowledgment;
        if (matching.size() == 1) {
            removeMemory(owner, matching.getFirst());
            if (recent != null) db.hideMemorySource(recent.id(), owner);
            acknowledgment = "已删除这条长期记忆，之后的新回复将不再从长期记忆读取它。";
        } else if (matching.isEmpty() && recent != null && !recent.memorySourceHidden()) {
            db.hideMemorySource(recent.id(), owner);
            acknowledgment = "刚才这条聊天已从后续模型上下文排除。你仍可以在聊天记录里查看它。";
        } else {
            acknowledgment = "我还不能确定是哪一条。你可以从「我的记忆」查看并删除要忘记的内容。";
        }
        return new AgentReply(acknowledgment, "chat", List.of());
    }

    private void checkAgreement(String owner, String agreement) {
        if (agreement != null && !db.ownsAgreement(agreement, owner)) throw missing();
    }

    private void lockMemoryOwner(String owner) {
        if (db.lockOwner(owner) == null) throw missing();
    }

    private AgentInput request(String id, String userId, String text) {
        var candidates = db.enabledMemories(userId);
        // SQL already enforces the stored category. Older records must also respect a preference pause.
        if (candidates.stream().anyMatch(MemoryScope::legacyListening)
                && memorySettings(userId).pausedCategories().contains("preference")) {
            candidates = candidates.stream().filter(item -> !MemoryScope.legacyListening(item)).toList();
        }
        var prior = candidates.isEmpty() ? null : db.recentMemoryTurn(id, userId);
        return new AgentInput(text.strip(), oldestFirst(db.context(id, userId)), List.of(), db.companion(userId),
                candidates, prior == null ? null : prior.usedMemoryId(), activeStyle(userId));
    }

    private StyleProfile.Features activeStyle(String owner) {
        String raw = db.activeStyle(owner);
        return raw == null ? null : json.readValue(raw, StyleProfile.Features.class);
    }

    private Conversation owned(String id, String userId) {
        Conversation row = db.conversation(id, userId);
        if (row == null) {
            throw missing();
        }
        return row;
    }

    private static <T> List<T> oldestFirst(List<T> list) {
        List<T> sorted = new ArrayList<>(list);
        Collections.reverse(sorted);
        return sorted;
    }

    private static ApiException missing() {
        return new ApiException(404, "not_found");
    }
}
