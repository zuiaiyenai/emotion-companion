package com.emotioncompanion;

import static com.emotioncompanion.StyleProfile.*;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
class StyleImports {
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final DefaultRedisScript<String> TAKE = new DefaultRedisScript<>("""
            local draft = redis.call('GET', KEYS[1])
            if draft then redis.call('DEL', KEYS[1]) end
            return draft
            """, String.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final ChatMapper chat;

    StyleImports(StringRedisTemplate redis, ObjectMapper json, ChatMapper chat) {
        this.chat = chat;
        this.redis = redis;
        this.json = json;
    }

    @Transactional
    ImportPreview prepare(String owner, ImportRequest request) {
        if (chat.lockOwner(owner) == null) throw new ApiException(401, "unauthorized");
        String clean = StyleRedaction.redact(request.text());
        if (clean.length() > 12_000) throw new ApiException(400, "style_import_too_long");
        String id = UUID.randomUUID().toString();
        redis.opsForValue().set(key(owner, id), json.writeValueAsString(new AnalysisInput(request.source(), clean)), TTL);
        return new ImportPreview(id, request.source(), clean);
    }

    AnalysisInput consume(String owner, String id, Consent consent) {
        if (!consent.confirmed() || consent.permission() == null) {
            throw new ApiException(400, "style_consent_required");
        }
        String draft = redis.execute(TAKE, List.of(key(owner, id)));
        if (draft == null) throw new ApiException(404, "style_import_missing");
        return json.readValue(draft, AnalysisInput.class);
    }

    void delete(String owner, String id) {
        if (!Boolean.TRUE.equals(redis.delete(key(owner, id)))) throw new ApiException(404, "style_import_missing");
    }

    private static String key(String owner, String id) {
        if (!id.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) {
            throw new ApiException(404, "style_import_missing");
        }
        return "companion:style-import:" + owner + ":" + id;
    }
}
