package com.mindreflect.auth.registration;

import java.util.UUID;

import com.mindreflect.users.UserRole;

public record RegisterResponse(UUID id, String name, String email, UserRole role, String message) {
}
