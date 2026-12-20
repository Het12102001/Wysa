package com.mindreflect.security;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.mindreflect.users.User;
import com.mindreflect.users.UserRole;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
public class JwtTokens {

    private final SecretKey key;
    private final String issuer;
    private final String audience;
    private final long lifetime;
    private final Clock clock;
    private final JwtEncoder encoder;

    JwtTokens(@Value("${app.auth.jwt-secret}") String secret,
            @Value("${app.auth.issuer}") String issuer, @Value("${app.auth.audience}") String audience,
            @Value("${app.auth.access-seconds}") long lifetime) {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("JWT_SECRET must be valid Base64 encoding of at least 32 random bytes.");
        }
        if (decoded.length < 32) {
            throw new IllegalArgumentException("JWT_SECRET must be valid Base64 encoding of at least 32 random bytes.");
        }
        if (lifetime < 1 || lifetime > 900 || issuer.isBlank() || audience.isBlank()) {
            throw new IllegalArgumentException("JWT requires an issuer, audience and an access lifetime of at most 900 seconds.");
        }
        this.key = new SecretKeySpec(decoded, "HmacSHA256");
        this.issuer = issuer;
        this.audience = audience;
        this.lifetime = lifetime;
        this.clock = Clock.systemUTC();
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    @Bean
    public Clock authClock() {
        return clock;
    }

    @Bean
    JwtDecoder jwtDecoder() {
        var decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(this::validate);
        return decoder;
    }

    public String issue(User user, UUID family) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var claims = JwtClaimsSet.builder().subject(user.getId().toString())
                .issuer(issuer).audience(List.of(audience)).issuedAt(now).expiresAt(now.plusSeconds(lifetime))
                .id(UUID.randomUUID().toString()).claim("sid", family.toString()).claim("role", user.getRole().name()).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    public long lifetime() {
        return lifetime;
    }

    private OAuth2TokenValidatorResult validate(Jwt jwt) {
        Instant now = clock.instant();
        Instant issuedAt = jwt.getIssuedAt();
        Instant expiresAt = jwt.getExpiresAt();
        Instant notBefore = jwt.getNotBefore();
        boolean valid = issuer.equals(jwt.getClaim("iss"))
                && jwt.getAudience() != null && jwt.getAudience().contains(audience)
                && issuedAt != null && !issuedAt.isAfter(now)
                && expiresAt != null && expiresAt.isAfter(now) && expiresAt.isAfter(issuedAt)
                && !expiresAt.isAfter(issuedAt.plusSeconds(lifetime))
                && (notBefore == null || !notBefore.isAfter(now))
                && isUuid(jwt.getSubject()) && isUuid(jwt.getId())
                && jwt.getClaims().get("sid") instanceof String sessionId && isUuid(sessionId)
                && jwt.getClaims().get("role") instanceof String role
                && (UserRole.USER.name().equals(role) || UserRole.ADMIN.name().equals(role));
        return valid ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }

    private boolean isUuid(String value) {
        if (value == null) {
            return false;
        }
        try {
            return UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }
}
