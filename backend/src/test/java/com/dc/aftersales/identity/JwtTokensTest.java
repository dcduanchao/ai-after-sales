package com.dc.aftersales.identity;

import static org.junit.jupiter.api.Assertions.*;

import com.dc.aftersales.common.ApiProblem;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;

class JwtTokensTest {
    private final Clock time = Clock.fixed(Instant.parse("2026-12-09T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void refusesExpiredAndNotYetValidTokens() {
        String key = key();
        JwtTokens issuer = new JwtTokens(key, new MockEnvironment(), time);
        String token = issuer.issue(11);
        assertEquals(11, issuer.verify(token));
        assertUnauthorized(new JwtTokens(key, new MockEnvironment(), Clock.offset(time, JwtTokens.LIFETIME)), token);
        assertUnauthorized(new JwtTokens(key, new MockEnvironment(), Clock.fixed(time.instant().minusSeconds(1), ZoneOffset.UTC)), token);
    }

    @Test
    void refusesTokenSignedWithDifferentKey() {
        String token = new JwtTokens(key(), new MockEnvironment(), time).issue(11);
        assertUnauthorized(new JwtTokens(key(), new MockEnvironment(), time), token);
    }

    @Test
    void requiresConfiguredKeyOutsideDevAndE2e() {
        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("prod", "dev");
        assertThrows(IllegalArgumentException.class, () -> new JwtTokens("", production, time));
        assertThrows(IllegalArgumentException.class, () -> new JwtTokens("YWJj", production, time));
        assertDoesNotThrow(() -> new JwtTokens(key(), production, time));
        MockEnvironment development = new MockEnvironment();
        development.setActiveProfiles("dev");
        JwtTokens first = new JwtTokens("", development, time);
        String token = first.issue(11);
        assertEquals(11, first.verify(token));
        assertUnauthorized(new JwtTokens("", development, time), token);
    }

    private static String key() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static void assertUnauthorized(JwtTokens verifier, String token) {
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ApiProblem.class, () -> verifier.verify(token)).status());
    }
}
