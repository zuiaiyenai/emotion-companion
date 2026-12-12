package com.emotioncompanion;

import io.lettuce.core.RedisCommandTimeoutException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(SessionRepositoryFilter.DEFAULT_ORDER - 1)
class TraceFilter extends OncePerRequestFilter {
    private static final org.slf4j.Logger log = LoggerFactory.getLogger(TraceFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = UUID.randomUUID().toString();
        response.setHeader("X-Trace-Id", id);
        try (var ignored = MDC.putCloseable("traceId", id)) {
            try {
                chain.doFilter(request, response);
            } catch (RedisConnectionFailureException | RedisSystemException | QueryTimeoutException error) {
                if (response.isCommitted() ||
                        error instanceof QueryTimeoutException && !(error.getCause() instanceof RedisCommandTimeoutException)) {
                    throw error;
                }
                log.warn("redis_request_unavailable type={}", error.getClass().getSimpleName());
                response.resetBuffer();
                response.setStatus(503);
                response.setHeader("Retry-After", "2");
                response.setContentType("application/json");
                response.getWriter().write("{\"code\":\"session_service_unavailable\"}");
            }
        }
    }
}
