package com.emotioncompanion;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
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
    SecurityFilterChain security(HttpSecurity http, RateLimit limits) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC, jakarta.servlet.DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/auth/csrf", "/api/auth/register", "/api/auth/login", "/health", "/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) -> reject(response, 401, "unauthorized"))
                        .accessDeniedHandler((request, response, error) -> reject(response, 403, "forbidden")))
                .requestCache(cache -> cache.disable())
                .formLogin(login -> login.loginProcessingUrl("/api/auth/login")
                        .successHandler((request, response, authentication) -> response.setStatus(204))
                        .failureHandler((request, response, error) -> reject(response, 401, "bad_credentials")))
                .logout(logout -> logout.logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler((request, response, authentication) -> response.setStatus(204)))
                .addFilterBefore(new LoginRateLimit(limits), UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    private static void reject(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"" + code + "\"}");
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
