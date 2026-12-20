package com.mindreflect.auth.session;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class SessionAccess {
    private final JdbcClient jdbc;
    private final Clock clock;

    SessionAccess(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public boolean allows(UUID user, UUID family, String role, Instant issuedAt) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM users u WHERE u.id = :user AND u.is_active AND u.role = :role
                      AND (u.sessions_invalid_before IS NULL OR u.sessions_invalid_before <= :issued)
                      AND EXISTS (SELECT 1 FROM refresh_tokens t WHERE t.user_id = u.id
                          AND t.token_family_id = :family AND t.revoked_at IS NULL AND t.expires_at > :now)
                )
                """).param("user", user).param("family", family).param("role", role)
                .param("issued", issuedAt.atOffset(ZoneOffset.UTC)).param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .query(Boolean.class).single();
    }
}
