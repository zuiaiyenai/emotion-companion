package com.emotioncompanion;

import static com.emotioncompanion.StyleProfile.*;

import jakarta.validation.Valid;
import jakarta.validation.Validator;
import java.security.Principal;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/styles")
class StyleController {
    private final StyleStore store;
    private final StyleImports imports;
    private final AgentClient agent;
    private final ChatStore chat;
    private final RateLimit limits;
    private final Validator validator;

    StyleController(StyleStore store, StyleImports imports, AgentClient agent, ChatStore chat, RateLimit limits,
                    Validator validator) {
        this.store = store;
        this.imports = imports;
        this.agent = agent;
        this.chat = chat;
        this.limits = limits;
        this.validator = validator;
    }

    @GetMapping
    Library library(Principal principal) {
        return store.list(principal.getName());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Card create(Principal principal, @Valid @RequestBody Save body) {
        return store.create(principal.getName(), body);
    }

    @PutMapping("/{id}")
    Card update(Principal principal, @PathVariable String id, @Valid @RequestBody Save body) {
        return store.update(principal.getName(), id, body);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Principal principal, @PathVariable String id) {
        store.delete(principal.getName(), id);
    }

    @PutMapping("/selection")
    Selection choose(Principal principal, @Valid @RequestBody Selection body) {
        return store.choose(principal.getName(), body);
    }

    @PostMapping("/imports")
    @ResponseStatus(HttpStatus.CREATED)
    ImportPreview prepare(Principal principal, @Valid @RequestBody ImportRequest request) {
        limits.checkOwner("style-import", principal.getName(), 15);
        return imports.prepare(principal.getName(), request);
    }

    @DeleteMapping("/imports/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void discard(Principal principal, @PathVariable String id) {
        imports.delete(principal.getName(), id);
    }

    @PostMapping("/imports/{id}/analysis")
    Features analyze(Principal principal, @PathVariable String id, @Valid @RequestBody Consent consent) {
        String owner = principal.getName();
        limits.checkOwner("style-analysis", owner, 10);
        var result = agent.analyzeStyle(imports.consume(owner, id, consent));
        if (result == null || !validator.validate(result).isEmpty()) throw new ApiException(502, "agent_invalid_response");
        return result;
    }

    @PostMapping("/preview")
    Comparison preview(Principal principal, @Valid @RequestBody PreviewRequest body) {
        if (!body.confirmed()) throw new ApiException(400, "style_consent_required");
        String owner = principal.getName();
        limits.checkOwner("style-preview", owner, 6);
        var companion = chat.companion(owner);
        if (companion == null) companion = new Domain.CompanionProfile("伴语", "gentle", "listen");
        return agent.compareStyles(new PreviewInput(StyleRedaction.redact(body.text()), body.features(), companion));
    }
}
