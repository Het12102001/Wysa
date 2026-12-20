package com.mindreflect.users;

import com.mindreflect.web.ApiRequestException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class AdminContinuity {
    private final JdbcClient jdbc;

    public AdminContinuity(JdbcClient jdbc) { this.jdbc = jdbc; }

    public void lock() {
        jdbc.sql("SELECT pg_advisory_xact_lock(5274012)").query((row, index) -> Boolean.TRUE).single();
    }

    public boolean lastActive() {
        return jdbc.sql("SELECT count(*) FROM users WHERE role='ADMIN' AND is_active").query(Long.class).single() <= 1;
    }

    public void requireAnother() {
        if (lastActive()) throw new ApiRequestException(409,"ADMIN_LAST_ACTIVE","An active administrator is required.");
    }
}
