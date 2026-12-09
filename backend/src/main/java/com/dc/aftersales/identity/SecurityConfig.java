package com.dc.aftersales.identity;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.Authentication;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.ObjectMapper;

@Configuration
public class SecurityConfig {
    // Fixed public demo fixture from mysql57.sql; never accept it in a non-demo profile.
    private static final String DEMO_PASSWORD_HASH = "$2a$10$9RSQxq5JkxeGWvOXIxs46u8qdtn3mceEE0K8tydFjD8AdCx83dCba";
    @Bean
    public UserDetailsService users(UserMapper users, Environment environment) {
        boolean demoProfile = environment.acceptsProfiles(Profiles.of("dev", "e2e"));
        return username -> {
            UserRow row = users.byUsername(username);
            if (row == null) throw new UsernameNotFoundException("Unknown user");
            return User.withUsername(row.getUsername()).password(row.getPasswordHash())
                    .disabled(!Boolean.TRUE.equals(row.getEnabled())
                            || (!demoProfile && DEMO_PASSWORD_HASH.equals(row.getPasswordHash())))
                    .roles(users.roles(row.getId()).toArray(String[]::new)).build();
        };
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, ObjectMapper mapper) throws Exception {
        http.authorizeHttpRequests(rules -> rules
                .requestMatchers("/", "/index.html", "/app.js", "/styles.css", "/style.css", "/favicon.ico",
                        "/actuator/health", "/api/v1/auth/csrf", "/api/v1/auth/login", "/error").permitAll()
                .requestMatchers("/api/v1/staff/**").hasRole("STAFF")
                .requestMatchers("/api/v1/orders/**", "/api/v1/after-sales/**").hasRole("CUSTOMER")
                .anyRequest().authenticated());
        http.requestCache(cache -> cache.disable());
        http.exceptionHandling(errors -> errors
                .authenticationEntryPoint((request, response, error) -> error(response, 401, "UNAUTHENTICATED", "请先登录"))
                .accessDeniedHandler((request, response, failure) -> {
                    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                    if ((auth == null || auth instanceof AnonymousAuthenticationToken)
                            && !request.getServletPath().equals("/api/v1/auth/login")) {
                        error(response, 401, "UNAUTHENTICATED", "请先登录");
                    } else {
                        error(response, 403, "FORBIDDEN", "权限不足或 CSRF 令牌无效");
                    }
                }));
        http.formLogin(login -> login.loginProcessingUrl("/api/v1/auth/login")
                .successHandler((request, response, auth) -> {
                    response.setContentType("application/json");
                    mapper.writeValue(response.getOutputStream(), profile(auth));
                })
                .failureHandler((request, response, failure) -> error(response, 401, "INVALID_CREDENTIALS", "用户名或密码错误")));
        http.logout(logout -> logout.logoutUrl("/api/v1/auth/logout")
                .logoutSuccessHandler((request, response, auth) -> response.setStatus(204)));
        return http.build();
    }

    static AuthController.Profile profile(Authentication auth) {
        return new AuthController.Profile(auth.getName(),
                auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                        .map(role -> role.replaceFirst("^ROLE_", "")).sorted().toList());
    }

    private static void error(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().printf("{\"code\":\"%s\",\"message\":\"%s\",\"traceId\":\"%s\"}",
                code, message, UUID.randomUUID());
    }
}
