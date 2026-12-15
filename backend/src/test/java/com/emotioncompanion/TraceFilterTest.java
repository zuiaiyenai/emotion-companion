package com.emotioncompanion;

import static org.junit.jupiter.api.Assertions.*;

import io.lettuce.core.RedisCommandTimeoutException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TraceFilterTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void redisOutageReturnsRetryableJsonWithoutExposingTheDriverError(boolean connectionError) throws Exception {
        var response = new MockHttpServletResponse();
        new TraceFilter().doFilter(new MockHttpServletRequest(), response, (req, res) -> {
            if (connectionError) throw new RedisConnectionFailureException("synthetic internal message");
            throw new RedisSystemException("synthetic internal message", new IllegalStateException());
        });
        assertEquals(503, response.getStatus());
        assertEquals("2", response.getHeader("Retry-After"));
        assertNotNull(response.getHeader("X-Trace-Id"));
        assertEquals("{\"code\":\"session_service_unavailable\"}", response.getContentAsString());
    }

    @Test
    void redisCommandTimeoutIsRecognizedWithoutRelabelingDatabaseTimeouts() throws Exception {
        var response = new MockHttpServletResponse();
        new TraceFilter().doFilter(new MockHttpServletRequest(), response, (req, res) -> {
            throw new QueryTimeoutException("synthetic redis timeout", new RedisCommandTimeoutException("synthetic"));
        });
        assertEquals(503, response.getStatus());
        assertEquals("{\"code\":\"session_service_unavailable\"}", response.getContentAsString());
        assertThrows(QueryTimeoutException.class,
                () -> new TraceFilter().doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(),
                        (req, res) -> { throw new QueryTimeoutException("synthetic database timeout"); }));
    }

    @Test
    void anAlreadyCommittedResponseIsNotReplaced() {
        var response = new MockHttpServletResponse();
        assertThrows(RedisConnectionFailureException.class,
                () -> new TraceFilter().doFilter(new MockHttpServletRequest(), response, (req, res) -> {
                    res.flushBuffer();
                    throw new RedisConnectionFailureException("synthetic post-commit fault");
                }));
        assertEquals(200, response.getStatus());
    }
}
