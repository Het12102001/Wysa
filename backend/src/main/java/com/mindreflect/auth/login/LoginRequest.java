package com.mindreflect.auth.login;

import com.mindreflect.users.EmailAddress;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.CodePointLength;

public record LoginRequest(
        @NotBlank(message = "Enter your email address.")
        @Email(message = "Enter a valid email address.")
        @CodePointLength(max = 255, message = "Use no more than 255 characters for your email.")
        String email,
        @NotBlank(message = "Enter your password.")
        String password
) {
    public LoginRequest {
        email = EmailAddress.normalize(email);
    }

    @Override
    public String toString() {
        return "LoginRequest[redacted]";
    }
}
