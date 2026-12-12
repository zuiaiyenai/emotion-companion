package com.emotioncompanion;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(AccountMapper accounts) {
        return username -> {
            AccountMapper.Account account = accounts.findByUsername(username.toLowerCase(Locale.ROOT));
            if (account == null) {
                throw new UsernameNotFoundException("Unknown account");
            }
            return User.withUsername(account.id()).password(account.passwordHash()).roles("USER").build();
        };
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, RateLimit limits, AccountMapper accounts, AccountDeletion deletion) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC, jakarta.servlet.DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/auth/csrf", "/api/auth/captcha", "/api/auth/register", "/api/auth/login", "/health", "/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) -> reject(response, 401, "unauthorized"))
                        .accessDeniedHandler((request, response, error) -> reject(response, 403, "forbidden")))
                .requestCache(cache -> cache.disable())
                .formLogin(login -> login.loginProcessingUrl("/api/auth/login")
                        .successHandler((request, response, authentication) ->
                                deletion.finishLogin(authentication.getName(), request, response))
                        .failureHandler((request, response, error) -> reject(response, 401, "bad_credentials")))
                .logout(logout -> logout.logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler((request, response, authentication) -> response.setStatus(204)))
                .addFilterBefore(new LoginRateLimit(limits), UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new ActiveAccount(accounts), AuthorizationFilter.class)
                .build();
    }

    static void reject(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"" + code + "\"}");
    }

    private static final class ActiveAccount extends OncePerRequestFilter {
        private final AccountMapper accounts;

        private ActiveAccount(AccountMapper accounts) {
            this.accounts = accounts;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            var identity = SecurityContextHolder.getContext().getAuthentication();
            if (identity instanceof UsernamePasswordAuthenticationToken) {
                boolean active;
                try {
                    active = accounts.active(identity.getName());
                } catch (DataAccessException unavailable) {
                    response.setHeader("Retry-After", "2");
                    reject(response, 503, "database_unavailable");
                    return;
                }
                if (!active) {
                    var session = request.getSession(false);
                    if (session != null) session.invalidate();
                    SecurityContextHolder.clearContext();
                    reject(response, 401, "unauthorized");
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }

    private static final class LoginRateLimit extends OncePerRequestFilter {
        private final RateLimit limits;

        private LoginRateLimit(RateLimit limits) {
            this.limits = limits;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if ("/api/auth/login".equals(request.getServletPath()) && "POST".equals(request.getMethod())) {
                try {
                    limits.check("login:" + request.getRemoteAddr(), 12);
                } catch (ApiException error) {
                    reject(response, error.status, error.code);
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }
}
