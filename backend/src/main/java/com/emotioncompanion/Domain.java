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
    public record Memory(String id, String text, boolean enabled, String sourceMessageId, Instant updatedAt,
                         String category, String sourceConversationId, String agreementId) {}
    public record MemoryCandidate(String id, String text, String category) {}
    public record ContextMessage(String role, String text) {}
    public record CompanionProfile(
            @NotBlank @Pattern(regexp = "[\\p{IsHan}A-Za-z0-9·]{1,16}") String name,
            @NotBlank @Pattern(regexp = "gentle|bright|steady") String tone,
            @NotBlank @Pattern(regexp = "listen|untangle|small_step") String support) {}
    public record AgentInput(String text, List<ContextMessage> history, List<String> memories, CompanionProfile companion,
                             List<MemoryCandidate> memoryCandidates, String recentMemoryId, StyleProfile.Features style) {
        public AgentInput(String text, List<ContextMessage> history, List<String> memories, CompanionProfile companion) {
            this(text, history, memories, companion, List.of(), null, null);
        }
    }
    public record Source(String ref, String title, String url) {}
    public record AgentReply(String text, String mode, List<Source> sources, String memoryId, boolean memoryMentioned) {
        public AgentReply(String text, String mode, List<Source> sources) {
            this(text, mode, sources, null, false);
        }
    }
    public record AgentEvent(String type, String text, AgentReply reply, String code) {}
    public record BeginTurn(String id, AgentInput input, AgentReply localReply) {
        public BeginTurn(String id, AgentInput input) { this(id, input, null); }
    }

    public record ConversationRequest(@NotBlank @Size(max = 80) String title) {}
    public record Prompt(@NotBlank @Size(max = 2000) String text) {}
    public record Send(@NotBlank @Size(max = 2000) String text,
                       @Pattern(regexp = "[a-zA-Z0-9_-]{16,64}") @NotBlank String clientMessageId) {}
    public record MemoryCreate(@NotBlank @Size(max = 300) String text, @Size(max = 36) String sourceMessageId,
                               @Pattern(regexp = MemoryScope.CATEGORIES) String category,
                               @Size(max = 36) String agreementId, boolean confirmed) {
        public MemoryCreate(String text, String sourceMessageId) { this(text, sourceMessageId, "other", null, true); }
    }
    public record MemoryUpdate(@NotBlank @Size(max = 300) String text, boolean enabled,
                               @Pattern(regexp = MemoryScope.CATEGORIES) String category,
                               @Size(max = 36) String agreementId) {
        public MemoryUpdate(String text, boolean enabled) { this(text, enabled, null, null); }
    }
}
