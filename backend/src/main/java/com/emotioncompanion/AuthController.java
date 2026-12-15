package com.emotioncompanion;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import java.security.Principal;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
class AuthController {
    private final AccountMapper accounts;
    private final PasswordEncoder passwordEncoder;
    private final RateLimit rateLimit;
    private final AccountDeletion deletion;

    private final StringRedisTemplate redis;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DefaultRedisScript<String> CONSUME = new DefaultRedisScript<>("""
            local value = redis.call('GET', KEYS[1])
            redis.call('DEL', KEYS[1])
            return value
            """, String.class);

    AuthController(AccountMapper accounts, PasswordEncoder passwordEncoder, RateLimit rateLimit, StringRedisTemplate redis,
                   AccountDeletion deletion) {
        this.deletion = deletion;
        this.redis = redis;
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.rateLimit = rateLimit;
    }

    record Credentials(
            @NotBlank @Pattern(regexp = "[\\p{IsHan}a-zA-Z0-9_-]{3,40}") String username,
            @NotBlank @Pattern(regexp = "(?=.*[A-Za-z])(?=.*[0-9])[A-Za-z0-9]{7,72}") String password,
            @NotBlank @Size(max = 72) String confirmPassword,
            @NotBlank @Pattern(regexp = "[0-9]{1,2}") String captchaAnswer) {}
    record Profile(String id, String username) {}

    @GetMapping("/csrf")
    CsrfToken csrf(CsrfToken csrfToken) {
        return csrfToken;
    }

    record Captcha(String question) {}

    @PostMapping("/captcha")
    Captcha captcha(HttpServletRequest request) {
        rateLimit.check("captcha:" + request.getRemoteAddr(), 30);
        int left = RANDOM.nextInt(20) + 1;
        int right = RANDOM.nextInt(20) + 1;
        redis.opsForValue().set(captchaKey(request), Integer.toString(left + right), Duration.ofMinutes(2));
        return new Captcha(left + " + " + right);
    }

    private String captchaKey(HttpServletRequest request) {
        return "companion:register:captcha:" + request.getSession().getId();
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    Profile register(@Valid @RequestBody Credentials body, HttpServletRequest request) {
        rateLimit.check("register:" + request.getRemoteAddr(), 8);
        if (!body.password().equals(body.confirmPassword())) {
            throw new ApiException(400, "password_mismatch");
        }
        String expected = redis.execute(CONSUME, List.of(captchaKey(request)));
        if (!body.captchaAnswer().equals(expected)) {
            throw new ApiException(400, "captcha_invalid");
        }
        String username = body.username().toLowerCase(Locale.ROOT);
        AccountMapper.Account account = new AccountMapper.Account(
                UUID.randomUUID().toString(), username, passwordEncoder.encode(body.password()));
        try {
            accounts.insert(account);
        } catch (DuplicateKeyException exception) {
            throw new ApiException(409, "username_taken");
        }
        return new Profile(account.id(), account.username());
    }

    record Deletion(@NotBlank @Size(max = 72) String password, @NotBlank @Size(max = 20) String confirmation) {}

    @PostMapping("/delete-account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAccount(Principal principal, @Valid @RequestBody Deletion body, HttpServletRequest request) {
        if (!"注销账号".equals(body.confirmation())) throw new ApiException(400, "account_confirmation_required");
        deletion.delete(principal.getName(), body.password(), request);
    }

    @GetMapping("/me")
    Profile me(Principal principal) {
        AccountMapper.Account account = accounts.selectById(principal.getName());
        if (account == null) {
            throw new ApiException(401, "unauthorized");
        }
        return new Profile(account.id(), account.username());
    }
}
