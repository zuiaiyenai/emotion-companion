package com.emotioncompanion;

import static com.emotioncompanion.Followup.*;

import jakarta.validation.Valid;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
class FollowupController {
    private final FollowupStore store;
    private final AgentClient agent;
    private final AgreementProof proof;
    private final RateLimit limits;

    FollowupController(FollowupStore store, AgentClient agent, AgreementProof proof, RateLimit limits) {
        this.store = store;
        this.agent = agent;
        this.proof = proof;
        this.limits = limits;
    }

    @PostMapping("/api/conversations/{id}/agreement-proposal")
    ResponseEntity<Proposal> propose(Principal principal, @PathVariable String id,
                                     @RequestBody @Valid ProposalRequest request) {
        String owner = principal.getName();
        limits.checkOwner("followup-proposal", owner, 25);
        var source = store.source(owner, id, request.sourceMessageId());
        Settings settings = store.settings(owner);
        var detected = agent.detectFollowup(new ProposalInput(source.text(),
                source.createdAt().atZone(settings.zone()).toLocalDate()));
        if (detected == null) return ResponseEntity.noContent().build();
        return ResponseEntity.ok(new Proposal(request.sourceMessageId(),
                proof.issue(owner, id, request.sourceMessageId(), Instant.now()),
                detected.content(), detected.date(), detected.time(), settings.zoneId(),
                store.companion(owner).name(), settings.enabled()));
    }

    @PostMapping("/api/conversations/{id}/agreements")
    @ResponseStatus(HttpStatus.CREATED)
    Agreement confirm(Principal principal, @PathVariable String id, @RequestBody @Valid Confirm body) {
        return store.confirm(principal.getName(), id, body, Instant.now());
    }

    @GetMapping("/api/agreements")
    List<Agreement> agreements(Principal principal, @RequestParam(defaultValue = "all") String filter) {
        return store.list(principal.getName(), filter);
    }

    @PutMapping("/api/agreements/{id}")
    Agreement edit(Principal principal, @PathVariable String id, @RequestBody @Valid Edit body) {
        return store.edit(principal.getName(), id, body, Instant.now());
    }

    @PostMapping("/api/agreements/{id}/actions")
    Agreement action(Principal principal, @PathVariable String id, @RequestBody @Valid Action body) {
        return store.action(principal.getName(), id, body, Instant.now());
    }

    @DeleteMapping("/api/agreements/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Principal principal, @PathVariable String id) {
        store.delete(principal.getName(), id);
    }

    @GetMapping("/api/followup/settings")
    Settings settings(Principal principal) {
        return store.settings(principal.getName());
    }

    @PutMapping("/api/followup/settings")
    Settings saveSettings(Principal principal, @RequestBody @Valid Settings body) {
        return store.saveSettings(principal.getName(), body);
    }

    @GetMapping("/api/followup/notifications")
    List<Notice> unread(Principal principal) {
        return store.unread(principal.getName());
    }

    @PostMapping("/api/followup/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(Principal principal, @PathVariable String id) {
        store.read(principal.getName(), id);
    }
}
