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
        AgentInput input = request(id, userId, body.text());
        String turn = UUID.randomUUID().toString();
        db.insertTurn(turn, id, body.clientMessageId());
        db.insertMessage(UUID.randomUUID().toString(), turn, "user", input.text(), "[]");
        db.touchConversation(id);
        return new BeginTurn(turn, input);
    }

    @Transactional
    boolean complete(String id, AgentReply reply) {
        if (db.completeTurn(id) != 1) {
            return false;
        }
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

    List<Memory> memories(String userId) {
        return db.memories(userId);
    }

    @Transactional
    Memory createMemory(String userId, MemoryCreate body) {
        String source = body.sourceMessageId();
        if (source != null && !db.ownsUserMessage(source, userId)) {
            throw missing();
        }
        String id = UUID.randomUUID().toString();
        if (db.lockOwner(userId) == null) {
            throw missing();
        }
        if (db.memoryCount(userId) >= 100) {
            throw new ApiException(409, "memory_limit");
        }
        db.insertMemory(id, userId, body.text().strip(), source);
        return db.memory(id, userId);
    }

    @Transactional
    Memory updateMemory(String id, String userId, MemoryUpdate body) {
        if (db.updateMemory(id, userId, body.text().strip(), body.enabled()) != 1) {
            throw missing();
        }
        return db.memory(id, userId);
    }

    void deleteMemory(String id, String userId) {
        if (db.deleteMemory(id, userId) != 1) {
            throw missing();
        }
    }

    private AgentInput request(String id, String userId, String text) {
        return new AgentInput(text.strip(), oldestFirst(db.context(id, userId)), db.enabledMemories(userId));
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
