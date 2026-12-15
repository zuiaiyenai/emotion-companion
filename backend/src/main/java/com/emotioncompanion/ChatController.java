package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;

import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
class ChatController {
    private final ChatStore store;
    private final AgentClient agent;
    private final ChatStreaming streaming;
    private final RateLimit limits;

    ChatController(ChatStore store, AgentClient agent, ChatStreaming streaming, RateLimit limits) {
        this.store = store;
        this.agent = agent;
        this.streaming = streaming;
        this.limits = limits;
    }

    @GetMapping("/health")
    Map<String, String> health() {
        return Map.of("status", "ok");
    }

    @GetMapping("/api/agent/mode")
    Map<String, String> agentMode() {
        return Map.of("mode", agent.mode());
    }

    @GetMapping("/api/conversations")
    List<Conversation> conversations(Principal principal) {
        return store.conversations(principal.getName());
    }

    @PostMapping("/api/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    Conversation create(Principal principal, @Valid @RequestBody ConversationRequest request) {
        return store.createConversation(principal.getName(), request.title());
    }

    @PutMapping("/api/conversations/{id}")
    Conversation rename(Principal principal, @PathVariable String id, @Valid @RequestBody ConversationRequest request) {
        return store.renameConversation(id, principal.getName(), request.title());
    }

    @DeleteMapping("/api/conversations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Principal principal, @PathVariable String id) {
        store.deleteConversation(id, principal.getName());
    }

    @GetMapping("/api/conversations/{id}/messages")
    List<Message> messages(Principal principal, @PathVariable String id,
                           @RequestParam(defaultValue = "200") int limit,
                           @RequestParam(defaultValue = "0") int offset) {
        return store.messages(id, principal.getName(), limit, offset);
    }

    @PostMapping("/api/conversations/{id}/preview")
    AgentReply preview(Principal principal, @PathVariable String id, @Valid @RequestBody Prompt prompt) {
        limits.checkOwner("preview", principal.getName(), 15);
        return agent.preview(store.preview(id, principal.getName(), prompt.text()));
    }

    @GetMapping("/api/conversations/{id}/turns/{turn}")
    Turn turn(Principal principal, @PathVariable String id, @PathVariable String turn) {
        return store.turn(id, turn, principal.getName());
    }

    @PostMapping(value = "/api/conversations/{id}/turns", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter send(Principal principal, @PathVariable String id, @Valid @RequestBody Send message) {
        limits.checkOwner("chat", principal.getName(), 15);
        return streaming.start(id, principal.getName(), message);
    }

    @GetMapping("/api/companion")
    ResponseEntity<CompanionProfile> companion(Principal principal) {
        var profile = store.companion(principal.getName());
        return profile == null ? ResponseEntity.noContent().build()
                : ResponseEntity.ok(profile);
    }

    @PutMapping("/api/companion")
    CompanionProfile saveCompanion(Principal principal, @Valid @RequestBody CompanionProfile profile) {
        store.saveCompanion(principal.getName(), profile);
        return profile;
    }

    @GetMapping("/api/memory-settings")
    MemoryScope.Settings memorySettings(Principal principal) {
        return store.memorySettings(principal.getName());
    }

    @PutMapping("/api/memory-settings")
    MemoryScope.Settings saveMemorySettings(Principal principal, @Valid @RequestBody MemoryScope.Settings settings) {
        return store.saveMemorySettings(principal.getName(), settings);
    }

    @PostMapping("/api/conversations/{id}/memory-suggestion")
    ResponseEntity<MemoryScope.Suggestion> suggestMemory(Principal principal, @PathVariable String id,
                                            @Valid @RequestBody MemoryScope.SuggestionRequest body) {
        String owner = principal.getName();
        limits.checkOwner("memory-suggestion", owner, 25);
        String source = store.suggestionSource(id, owner, body.sourceMessageId());
        var settings = store.memorySettings(owner);
        if (source.isBlank() || !settings.enabled()) return ResponseEntity.noContent().build();
        var suggestion = agent.detectMemory(source);
        if (suggestion == null || settings.pausedCategories().contains(suggestion.category())) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(suggestion);
    }

    @GetMapping("/api/memories")
    List<Memory> memories(Principal principal) {
        return store.memories(principal.getName());
    }

    @PostMapping("/api/memories")
    @ResponseStatus(HttpStatus.CREATED)
    Memory createMemory(Principal principal, @Valid @RequestBody MemoryCreate body) {
        return store.createMemory(principal.getName(), body);
    }

    @PutMapping("/api/memories/{id}")
    Memory changeMemory(Principal principal, @PathVariable String id, @Valid @RequestBody MemoryUpdate body) {
        return store.updateMemory(id, principal.getName(), body);
    }

    @DeleteMapping("/api/memories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void forget(Principal principal, @PathVariable String id) {
        store.deleteMemory(id, principal.getName());
    }
}
