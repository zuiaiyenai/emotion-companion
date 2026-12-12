package com.emotioncompanion;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AccountDeletion {
    private final AccountMapper accounts;
    private final PasswordEncoder passwords;
    private final RateLimit limits;
    private final StringRedisTemplate redis;
    private final SessionRepository<?> sessions;
    private final String sessionPrefix;

    AccountDeletion(AccountMapper accounts, PasswordEncoder passwords, RateLimit limits, StringRedisTemplate redis,
                    SessionRepository<?> sessions, @Value("${spring.session.data.redis.namespace}") String namespace) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.limits = limits;
        this.redis = redis;
        this.sessions = sessions;
        this.sessionPrefix = namespace + ":sessions:";
    }

    @Transactional
    void delete(String owner, String password, HttpServletRequest request) {
        var account = accounts.lockById(owner);
        var currentSession = request.getSession(false);
        if (account == null) {
            if (currentSession != null) currentSession.invalidate();
            return;
        }
        limits.check("account-deletion:" + owner, 5);
        if (password.getBytes(StandardCharsets.UTF_8).length > 72
                || !passwords.matches(password, account.passwordHash())) {
            throw new ApiException(403, "account_password_incorrect");
        }

        accounts.deleteById(owner);
        deleteKeys("companion:style-import:" + owner + ":*");
        deleteKeys("companion:rate:*:" + owner);
        try (var keys = redis.scan(ScanOptions.scanOptions().match(sessionPrefix + "*").count(100).build())) {
            while (keys.hasNext()) {
                String id = keys.next().substring(sessionPrefix.length());
                var session = sessions.findById(id);
                SecurityContext context = session == null ? null :
                        session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
                if (context != null && context.getAuthentication() != null
                        && owner.equals(context.getAuthentication().getName())) {
                    redis.delete("companion:register:captcha:" + id);
                    if (currentSession == null || !id.equals(currentSession.getId())) sessions.deleteById(id);
                }
            }
        }
        if (currentSession != null) currentSession.invalidate();
    }

    @Transactional
    void finishLogin(String owner, HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (accounts.lockById(owner) == null) {
            var session = request.getSession(false);
            if (session != null) session.invalidate();
            SecurityConfiguration.reject(response, 401, "bad_credentials");
            return;
        }
        // Persist the Spring Session response while deletion is excluded by the account row lock.
        response.setStatus(204);
        response.flushBuffer();
    }

    private void deleteKeys(String pattern) {
        try (var keys = redis.scan(ScanOptions.scanOptions().match(pattern).count(100).build())) {
            while (keys.hasNext()) redis.delete(keys.next());
        }
    }
}
