package com.emotioncompanion;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

class RateLimitTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void missingCounterAndRedisOutageRejectTheRequest(boolean disconnected) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class, invocation -> {
            if (disconnected) throw new RedisConnectionFailureException("synthetic disconnect");
            return null;
        });
        var limit = new RateLimit(redis, mock(ChatMapper.class));
        var error = assertThrows(ApiException.class, () -> limit.check("fixture", 1));
        assertEquals(503, error.status);
        assertEquals("rate_limit_unavailable", error.code);
    }
}
