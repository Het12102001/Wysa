package com.mindreflect.auth.session;

import java.util.UUID;

import com.mindreflect.users.User;
import com.mindreflect.users.UserRole;

public record SessionResponse(String accessToken, String tokenType, long expiresIn, Account user) {

    static SessionResponse of(String accessToken, long expiresIn, User user) {
        var account = new Account(user.getId(), user.getName(), user.getEmail(), user.getRole());
        return new SessionResponse(accessToken, "Bearer", expiresIn, account);
    }

    @Override
    public String toString() {
        return "SessionResponse[redacted]";
    }

    public record Account(UUID id, String name, String email, UserRole role) {
    }
}
