package com.dc.security;

import com.dc.common.ApiProblem;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.stereotype.Component;

@Component
public class JwtTokens {
    private static final String ISSUER = "ai-after-sales";
    private static final String AUDIENCE = "after-sales-api";
    private static final String REFUND_AUDIENCE = "after-sales-refund-confirmation";
    public static final Duration REFUND_CONFIRMATION_LIFETIME = Duration.ofMinutes(5);
    private static final MacAlgorithm ALGORITHM = MacAlgorithm.HS256;
    public static final Duration LIFETIME = Duration.ofMinutes(30);

    private final NimbusJwtEncoder encoder;
    private final NimbusJwtDecoder decoder;
    private final NimbusJwtDecoder refundDecoder;
    private final Clock clock;

    JwtTokens(@Value("${app.auth.jwt-secret}") String configuredKey, Clock clock) {
        byte[] bytes;
        if (configuredKey.isBlank()) {
            bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
        } else {
            try {
                bytes = Base64.getDecoder().decode(configuredKey);
            } catch (IllegalArgumentException ignored) {
                throw new IllegalArgumentException("JWT_SECRET must be Base64");
            }
            if (bytes.length < 32) throw new IllegalArgumentException("JWT_SECRET must contain at least 32 random bytes (Base64)");
        }

        this.clock = clock;
        SecretKey key = new SecretKeySpec(bytes, "HmacSHA256");
        encoder = NimbusJwtEncoder.withSecretKey(key).algorithm(ALGORITHM).build();
        decoder = decoder(key, AUDIENCE);
        refundDecoder = decoder(key, REFUND_AUDIENCE);
    }

    private NimbusJwtDecoder decoder(SecretKey key, String audience) {
        NimbusJwtDecoder result = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(ALGORITHM).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        result.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                timestamps,
                new JwtIssuerValidator(ISSUER),
                new JwtClaimValidator<List<String>>("aud", values -> values != null && values.equals(List.of(audience))),
                new JwtClaimValidator<Instant>("exp", expiry -> expiry != null && expiry.isAfter(clock.instant()))));
        return result;
    }

    public String issue(long id) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(ISSUER).audience(List.of(AUDIENCE))
                .subject(Long.toString(id)).issuedAt(now).notBefore(now).expiresAt(now.plus(LIFETIME)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(ALGORITHM).build(), claims)).getTokenValue();
    }

    public record RefundConfirmation(long orderItemId, long amountMinor, String currency, String idempotencyKey) { }

    public String issueRefundConfirmation(long userId, long orderItemId, long amountMinor, String currency) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(ISSUER).audience(List.of(REFUND_AUDIENCE))
                .subject(Long.toString(userId)).issuedAt(now).notBefore(now)
                .expiresAt(now.plus(REFUND_CONFIRMATION_LIFETIME)).id(UUID.randomUUID().toString())
                .claim("order_item_id", Long.toString(orderItemId))
                .claim("amount_minor", Long.toString(amountMinor)).claim("currency", currency).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(ALGORITHM).build(), claims)).getTokenValue();
    }

    public RefundConfirmation verifyRefundConfirmation(String token, long userId) {
        Jwt draft;
        try {
            draft = refundDecoder.decode(token);
        } catch (JwtException ignored) {
            throw ApiProblem.conflict("REFUND_CONFIRMATION_INVALID", "确认已失效，请重新让客服核对退款申请");
        }
        if (!Long.toString(userId).equals(draft.getSubject())) throw ApiProblem.missing();
        return new RefundConfirmation(Long.parseLong(draft.getClaimAsString("order_item_id")),
                Long.parseLong(draft.getClaimAsString("amount_minor")), draft.getClaimAsString("currency"),
                "assistant-" + draft.getId());
    }

    long verify(String token) {
        try {
            long id = Long.parseLong(decoder.decode(token).getSubject());
            if (id <= 0) throw ApiProblem.unauthenticated();
            return id;
        } catch (JwtException | NumberFormatException ignored) {
            throw ApiProblem.unauthenticated();
        }
    }
}
