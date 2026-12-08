package com.emotioncompanion;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class Domain {
    private Domain() {}

    public record Conversation(String id, String title, Instant updatedAt) {}
    public record Turn(String id, String clientMessageId, String status) {}
    public record Message(String id, String turnId, String role, String text, String sourcesJson,
                          String status, Instant createdAt) {}
    public record Memory(String id, String text, boolean enabled, String sourceMessageId, Instant updatedAt) {}
    public record ContextMessage(String role, String text) {}
    public record AgentInput(String text, List<ContextMessage> history, List<String> memories) {}
    public record Source(String ref, String title, String url) {}
    public record AgentReply(String text, String mode, List<Source> sources) {}
    public record AgentEvent(String type, String text, AgentReply reply, String code) {}
    public record BeginTurn(String id, AgentInput input) {}

    public record ConversationRequest(@NotBlank @Size(max = 80) String title) {}
    public record Prompt(@NotBlank @Size(max = 2000) String text) {}
    public record Send(@NotBlank @Size(max = 2000) String text,
                       @Pattern(regexp = "[a-zA-Z0-9_-]{16,64}") @NotBlank String clientMessageId) {}
    public record MemoryCreate(@NotBlank @Size(max = 300) String text, @Size(max = 36) String sourceMessageId) {}
    public record MemoryUpdate(@NotBlank @Size(max = 300) String text, boolean enabled) {}
}
