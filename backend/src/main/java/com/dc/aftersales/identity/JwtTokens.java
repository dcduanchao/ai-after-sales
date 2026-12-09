package com.dc.aftersales.identity;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.stereotype.Component;

@Component
public class JwtTokens {
    private static final String ISSUER = "ai-after-sales";
    private static final String AUDIENCE = "after-sales-api";
    private static final MacAlgorithm ALGORITHM = MacAlgorithm.HS256;
    public static final Duration LIFETIME = Duration.ofMinutes(30);

    private final NimbusJwtEncoder encoder;
    private final NimbusJwtDecoder decoder;
    private final Clock clock;

    JwtTokens(@Value("${app.auth.jwt-secret}") String configuredKey, Environment environment, Clock clock) {
        byte[] bytes;
        if (configuredKey.isBlank() && environment.acceptsProfiles(Profiles.of("dev", "e2e"))
                && !environment.matchesProfiles("prod")) {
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
        decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(ALGORITHM).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                timestamps,
                new JwtIssuerValidator(ISSUER),
                new JwtClaimValidator<List<String>>("aud", values -> values != null && values.contains(AUDIENCE)),
                new JwtClaimValidator<Instant>("exp", expiry -> expiry != null && expiry.isAfter(clock.instant()))));
    }

    String issue(long id) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(ISSUER).audience(List.of(AUDIENCE))
                .subject(Long.toString(id)).issuedAt(now).notBefore(now).expiresAt(now.plus(LIFETIME)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(ALGORITHM).build(), claims)).getTokenValue();
    }

    long verify(String token) {
        try {
            long id = Long.parseLong(decoder.decode(token).getSubject());
            if (id <= 0) throw AuthService.unauthenticated();
            return id;
        } catch (JwtException | NumberFormatException ignored) {
            throw AuthService.unauthenticated();
        }
    }
}
