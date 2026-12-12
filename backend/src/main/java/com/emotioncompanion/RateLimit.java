package com.emotioncompanion;

import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class RateLimit {
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
                redis.call('EXPIRE', KEYS[1], 60)
            end
            return count
            """, Long.class);
    private final StringRedisTemplate redis;
    private final ChatMapper chat;

    RateLimit(StringRedisTemplate redis, ChatMapper chat) {
        this.chat = chat;
        this.redis = redis;
    }

    @Transactional
    void checkOwner(String purpose, String owner, int limit) {
        if (chat.lockOwner(owner) == null) throw new ApiException(401, "unauthorized");
        check(purpose + ":" + owner, limit);
    }

    void check(String key, int limit) {
        try {
            Long count = redis.execute(INCREMENT, List.of("companion:rate:" + key));
            if (count == null) {
                throw new ApiException(503, "rate_limit_unavailable");
            }
            if (count > limit) {
                throw new ApiException(429, "rate_limited");
            }
        } catch (DataAccessException exception) {
            throw new ApiException(503, "rate_limit_unavailable");
        }
    }
}
