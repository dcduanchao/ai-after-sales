package com.dc.security;

import static org.junit.jupiter.api.Assertions.*;

import com.dc.common.ApiProblem;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class JwtTokensTest {
    private final Clock time = Clock.fixed(Instant.parse("2026-12-09T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void refusesExpiredAndNotYetValidTokens() {
        String key = key();
        JwtTokens issuer = new JwtTokens(key, time);
        String token = issuer.issue(11);
        assertEquals(11, issuer.verify(token));
        assertUnauthorized(new JwtTokens(key, Clock.offset(time, JwtTokens.LIFETIME)), token);
        assertUnauthorized(new JwtTokens(key, Clock.fixed(time.instant().minusSeconds(1), ZoneOffset.UTC)), token);
    }

    @Test
    void refusesTokenSignedWithDifferentKey() {
        String token = new JwtTokens(key(), time).issue(11);
        assertUnauthorized(new JwtTokens(key(), time), token);
    }

    @Test
    void emptyKeyIsEphemeralAndExplicitKeyMustBeValid() {
        assertThrows(IllegalArgumentException.class, () -> new JwtTokens("YWJj", time));
        assertThrows(IllegalArgumentException.class, () -> new JwtTokens("not base64", time));
        JwtTokens first = new JwtTokens("", time);
        String token = first.issue(11);
        assertEquals(11, first.verify(token));
        assertUnauthorized(new JwtTokens("", time), token);

        String sharedKey = key();
        assertEquals(11, new JwtTokens(sharedKey, time).verify(new JwtTokens(sharedKey, time).issue(11)));
    }

    @Test
    void refundConfirmationIsShortLivedAndNotAnAccessToken() {
        String signingKey = key();
        JwtTokens issuer = new JwtTokens(signingKey, time);
        String confirmation = issuer.issueRefundConfirmation(11, 10011, 3300, "CNY");
        JwtTokens.RefundConfirmation draft = issuer.verifyRefundConfirmation(confirmation, 11);
        assertEquals(10011, draft.orderItemId());
        assertEquals(3300, draft.amountMinor());
        assertEquals("CNY", draft.currency());
        assertUnauthorized(issuer, confirmation);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiProblem.class,
                () -> issuer.verifyRefundConfirmation(confirmation, 12)).status());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiProblem.class,
                () -> issuer.verifyRefundConfirmation(issuer.issue(11), 11)).status());
        JwtTokens later = new JwtTokens(signingKey, Clock.offset(time, JwtTokens.REFUND_CONFIRMATION_LIFETIME));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiProblem.class,
                () -> later.verifyRefundConfirmation(confirmation, 11)).status());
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
