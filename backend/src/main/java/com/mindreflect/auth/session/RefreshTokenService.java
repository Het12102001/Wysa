package com.mindreflect.auth.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.mindreflect.security.JwtTokens;
import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefreshTokenService {

    private static final Logger LOG = LoggerFactory.getLogger(RefreshTokenService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final RefreshTokenRepository tokens;
    private final UserRepository users;
    private final JwtTokens jwt;
    private final Clock clock;
    private final long lifetime;

    RefreshTokenService(RefreshTokenRepository tokens, UserRepository users, JwtTokens jwt, Clock clock,
            @Value("${app.auth.refresh-seconds}") long lifetime) {
        if (lifetime < 1 || lifetime > 604800) {
            throw new IllegalArgumentException("REFRESH_TOKEN_EXPIRATION_SECONDS must be between 1 and 604800.");
        }
        this.tokens = tokens;
        this.users = users;
        this.jwt = jwt;
        this.clock = clock;
        this.lifetime = lifetime;
    }

    @Transactional
    public Optional<SessionIssue> open(User verifiedUser) {
        return users.lockById(verifiedUser.getId())
                .filter(user -> user.isActive() && user.getPasswordHash().equals(verifiedUser.getPasswordHash()))
                .map(user -> {
                    Instant now = clock.instant();
                    return issue(user, UUID.randomUUID(), now.plusSeconds(lifetime), now, null);
                });
    }

    @Transactional
    public Optional<SessionIssue> refresh(String rawToken) {
        if (!validFormat(rawToken)) {
            return Optional.empty();
        }
        String hash = hash(rawToken);
        // Lock the owner before loading any token state. Refresh and logout take the same lock.
        Optional<User> owner = tokens.findOwnerId(hash).flatMap(users::lockById);
        if (owner.isEmpty()) {
            return Optional.empty();
        }
        User user = owner.orElseThrow();
        RefreshToken previous = tokens.findByHash(hash).orElseThrow();
        Instant now = clock.instant();
        if (previous.wasRotated()) {
            tokens.revokeFamily(user.getId(), previous.familyId(), now);
            LOG.warn("Refresh token reuse detected; session family revoked");
            // Returning normally commits revocation before the controller sends HTTP 401.
            return Optional.empty();
        }
        if (previous.isRevoked() || !previous.expiresAt().isAfter(now) || !user.isActive()) {
            return Optional.empty();
        }
        return Optional.of(issue(user, previous.familyId(), previous.expiresAt(), now, previous));
    }

    @Transactional
    public void logout(String rawToken) {
        if (!validFormat(rawToken)) {
            return;
        }
        String hash = hash(rawToken);
        tokens.findOwnerId(hash).flatMap(users::lockById).ifPresent(user ->
                tokens.findByHash(hash).ifPresent(token -> tokens.revokeFamily(user.getId(), token.familyId(), clock.instant())));
    }

    private SessionIssue issue(User user, UUID family, Instant expiresAt, Instant now, RefreshToken previous) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        RefreshToken replacement = tokens.save(new RefreshToken(user, hash(rawToken), family, expiresAt, now));
        if (previous != null) {
            previous.replaceWith(replacement, now);
        }
        return new SessionIssue(SessionResponse.of(jwt.issue(user, family), jwt.lifetime(), user), rawToken, expiresAt);
    }

    private boolean validFormat(String rawToken) {
        return rawToken != null && TOKEN_FORMAT.matcher(rawToken).matches();
    }

    private String hash(String rawToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
