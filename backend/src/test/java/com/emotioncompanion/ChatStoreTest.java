package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ChatStoreTest {
    private final ChatMapper mapper = mock(ChatMapper.class);
    private final ChatStore store = new ChatStore(mapper, JsonMapper.builder().build());

    @Test
    void previewReadsOnlyAuthenticatedOwnersContextAndMemory() {
        when(mapper.conversation("session", "owner")).thenReturn(new Conversation("session", "test", Instant.now()));
        when(mapper.context("session", "owner")).thenReturn(List.of(new ContextMessage("assistant", "已有回复")));
        when(mapper.enabledMemories("owner")).thenReturn(List.of(new MemoryCandidate("mem", "示例偏好", "preference")));

        var input = store.preview("session", "owner", "  你好  ");

        assertEquals("你好", input.text());
        assertEquals(List.of(new MemoryCandidate("mem", "示例偏好", "preference")), input.memoryCandidates());
        assertEquals(List.of(new ContextMessage("assistant", "已有回复")), input.history());
        verify(mapper).conversation("session", "owner");
        verify(mapper).context("session", "owner");
        verify(mapper).enabledMemories("owner");
        verify(mapper).recentMemoryTurn("session", "owner");
        verify(mapper).companion("owner");
        verify(mapper).activeStyle("owner");
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void unauthorizedPreviewDoesNotReadMessagesOrMemory() {
        assertEquals(404, assertThrows(ApiException.class, () -> store.preview("session", "other", "Hi")).status);
        verify(mapper).conversation("session", "other");
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void duplicateSubmissionIdentifiesExistingTurnBeforeWrites() {
        when(mapper.lockOwner("owner")).thenReturn("owner");
        when(mapper.lockConversation("session", "owner")).thenReturn(new Conversation("session", "test", Instant.now()));
        when(mapper.byClientId("session", "client")).thenReturn(new Turn("existing", "client", "completed"));

        when(mapper.userText("existing")).thenReturn("Hi");
        var duplicate = assertThrows(ApiException.class, () -> store.begin("session", "owner", new Send("Hi", "client")));

        assertEquals(409, duplicate.status);
        assertEquals("duplicate_turn", duplicate.code);
        assertEquals("existing", duplicate.turnId);
        verify(mapper).lockOwner("owner");
        verify(mapper).lockConversation("session", "owner");
        verify(mapper).byClientId("session", "client");
        verify(mapper).userText("existing");
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void missedDeadlineCausesNoAssistantInsert() {
        assertFalse(store.complete("expired", new AgentReply("Hi", "chat", List.of())));
        verify(mapper).completeTurn("expired");
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void memorySourceMustBelongToUser() {
        when(mapper.lockOwner("user")).thenReturn("user");
        assertEquals(404, assertThrows(ApiException.class,
                () -> store.createMemory("user", new MemoryCreate("偏好", "other-message"))).status);
        verify(mapper).lockOwner("user");
        verify(mapper).memorySettings("user");
        verify(mapper).sourceConversation("other-message", "user");
        verifyNoMoreInteractions(mapper);
    }
}
