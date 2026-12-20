package com.mindreflect.verification;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.mindreflect.web.ApiRequestException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class EmailVerificationStore {
    private static final long RESEND_SECONDS = 60;
    private final JdbcClient jdbc;
    private final Clock clock;

    EmailVerificationStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    boolean verified(UUID owner) {
        return account(owner, false).verified();
    }

    @Transactional
    Optional<String> issue(UUID owner, String digest) {
        Account account = account(owner, true);
        if (account.verified()) return Optional.empty();
        var now = now();
        jdbc.sql("SELECT issued_at FROM email_verifications WHERE user_id = :owner")
                .param("owner", owner).query(OffsetDateTime.class).optional().ifPresent(issued -> {
                    long wait = Duration.between(now, issued.plusSeconds(RESEND_SECONDS)).toMillis();
                    if (wait > 0) throw new ApiRequestException(429, "VERIFICATION_COOLDOWN",
                            "Please wait before requesting another verification email.", (wait + 999) / 1000);
                });
        jdbc.sql("""
                INSERT INTO email_verifications (user_id, email, token_hash, issued_at, expires_at)
                VALUES (:owner, :email, :digest, :now, :expiry)
                ON CONFLICT (user_id) DO UPDATE SET email = excluded.email, token_hash = excluded.token_hash,
                    issued_at = excluded.issued_at, expires_at = excluded.expires_at
                """).param("owner", owner).param("email", account.email()).param("digest", digest)
                .param("now", now).param("expiry", now.plusDays(1)).update();
        return Optional.of(account.email());
    }

    @Transactional
    boolean confirm(String digest) {
        var owner = jdbc.sql("SELECT user_id FROM email_verifications WHERE token_hash = :digest")
                .param("digest", digest).query(UUID.class).optional();
        if (owner.isEmpty()) return false;
        var id = owner.orElseThrow();
        var current = jdbc.sql("SELECT email FROM users WHERE id = :owner AND is_active FOR UPDATE")
                .param("owner", id).query(String.class).optional();
        if (current.isEmpty()) return false;
        var now = now();
        int consumed = jdbc.sql("""
                DELETE FROM email_verifications WHERE user_id = :owner AND token_hash = :digest
                  AND email = :email AND expires_at > :now
                """).param("owner", id).param("digest", digest).param("email", current.orElseThrow())
                .param("now", now).update();
        if (consumed == 0) return false;
        jdbc.sql("UPDATE users SET email_verified_at = :now WHERE id = :owner")
                .param("now", now).param("owner", id).update();
        return true;
    }

    @Scheduled(initialDelayString = "PT15M", fixedDelayString = "PT15M")
    void removeExpired() {
        jdbc.sql("""
                DELETE FROM email_verifications WHERE user_id IN (
                    SELECT user_id FROM email_verifications WHERE expires_at <= :now
                    ORDER BY expires_at LIMIT 500 FOR UPDATE SKIP LOCKED)
                """).param("now", now()).update();
    }

    private Account account(UUID owner, boolean lock) {
        return jdbc.sql("SELECT email, email_verified_at IS NOT NULL FROM users WHERE id = :owner AND is_active"
                        + (lock ? " FOR UPDATE" : ""))
                .param("owner", owner).query((row, index) -> new Account(row.getString(1), row.getBoolean(2)))
                .optional().orElseThrow(ApiRequestException::authenticationRequired);
    }

    private OffsetDateTime now() { return clock.instant().atOffset(ZoneOffset.UTC); }

    private record Account(String email, boolean verified) { }
}
