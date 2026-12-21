package com.mindreflect.auth.recovery;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PasswordResetRepository {
    private final JdbcClient jdbc;
    private final Clock clock;
    private final PasswordEncoder encoder;

    PasswordResetRepository(JdbcClient jdbc, Clock clock, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.encoder = encoder;
    }

    @Transactional
    Optional<String> issue(String email, String digest) {
        var account = jdbc.sql("SELECT id, email FROM users WHERE lower(email) = lower(:email) AND is_active FOR UPDATE")
                .param("email", email)
                .query((row, index) -> new Recipient(row.getObject("id", UUID.class), row.getString("email"))).optional();
        if (account.isEmpty()) return Optional.empty();
        var recipient = account.orElseThrow();
        var now = now();
        int written = jdbc.sql("""
                INSERT INTO password_resets (user_id, email, token_hash, issued_at, expires_at)
                VALUES (:owner, :email, :digest, :now, :expiry)
                ON CONFLICT (user_id) DO UPDATE SET email = excluded.email, token_hash = excluded.token_hash,
                    issued_at = excluded.issued_at, expires_at = excluded.expires_at
                WHERE password_resets.issued_at <= :cooldown OR password_resets.email <> excluded.email
                """).param("owner", recipient.id()).param("email", recipient.email()).param("digest", digest)
                .param("now", now).param("expiry", now.plusMinutes(30)).param("cooldown", now.minusMinutes(1)).update();
        return written == 1 ? Optional.of(recipient.email()) : Optional.empty();
    }

    @Transactional
    boolean reset(String digest, String password) {
        var owner = jdbc.sql("SELECT user_id FROM password_resets WHERE token_hash = :digest")
                .param("digest", digest).query(UUID.class).optional();
        if (owner.isEmpty()) return false;
        UUID id = owner.orElseThrow();
        var email = jdbc.sql("SELECT email FROM users WHERE id = :owner AND is_active FOR UPDATE")
                .param("owner", id).query(String.class).optional();
        if (email.isEmpty()) return false;
        var now = now();
        int consumed = jdbc.sql("""
                DELETE FROM password_resets WHERE user_id = :owner AND token_hash = :digest
                    AND email = :email AND expires_at > :now
                """).param("owner", id).param("digest", digest).param("email", email.orElseThrow()).param("now", now).update();
        if (consumed == 0) return false;
        jdbc.sql("UPDATE users SET password_hash = :password WHERE id = :owner")
                .param("owner", id).param("password", encoder.encode(password)).update();
        jdbc.sql("UPDATE refresh_tokens SET revoked_at = GREATEST(created_at, :now) WHERE user_id = :owner AND revoked_at IS NULL")
                .param("owner", id).param("now", now).update();
        return true;
    }

    @Scheduled(initialDelayString = "PT15M", fixedDelayString = "PT15M")
    void removeExpired() {
        jdbc.sql("""
                DELETE FROM password_resets WHERE user_id IN (
                    SELECT user_id FROM password_resets WHERE expires_at <= :now
                    ORDER BY expires_at LIMIT 500 FOR UPDATE SKIP LOCKED)
                """).param("now", now()).update();
    }

    private OffsetDateTime now() { return clock.instant().atOffset(ZoneOffset.UTC); }

    private record Recipient(UUID id, String email) { }
}
