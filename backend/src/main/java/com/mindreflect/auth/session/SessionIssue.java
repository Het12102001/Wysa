package com.mindreflect.auth.session;

import java.time.Instant;

public record SessionIssue(SessionResponse response, String refreshToken, Instant expiresAt) {

    @Override
    public String toString() {
        return "SessionIssue[redacted]";
    }
}
