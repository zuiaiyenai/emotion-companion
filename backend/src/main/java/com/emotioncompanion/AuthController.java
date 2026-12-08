package com.emotioncompanion;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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

    AuthController(AccountMapper accounts, PasswordEncoder passwordEncoder, RateLimit rateLimit) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.rateLimit = rateLimit;
    }

    record Credentials(
            @NotBlank @Pattern(regexp = "[a-zA-Z0-9_-]{3,40}") String username,
            @NotBlank @Size(min = 8, max = 72) @Pattern(regexp = "[!-~]+") String password) {}
    record Profile(String id, String username) {}

    @GetMapping("/csrf")
    CsrfToken csrf(CsrfToken csrfToken) {
        return csrfToken;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    Profile register(@Valid @RequestBody Credentials body, HttpServletRequest request) {
        rateLimit.check("register:" + request.getRemoteAddr(), 8);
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

    @GetMapping("/me")
    Profile me(Principal principal) {
        AccountMapper.Account account = accounts.selectById(principal.getName());
        if (account == null) {
            throw new ApiException(401, "unauthorized");
        }
        return new Profile(account.id(), account.username());
    }
}
