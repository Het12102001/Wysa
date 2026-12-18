package com.mindreflect.auth.registration;

import java.util.Locale;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import org.hibernate.validator.constraints.CodePointLength;

public record RegisterRequest(
        @NotBlank(message = "Enter your full name.")
        @CodePointLength(min = 2, max = 100, message = "Use 2 to 100 characters for your name.")
        @Pattern(regexp = "[^\\p{Cc}\\p{Cs}]*", message = "Enter a name without control characters.")
        String name,

        @NotBlank(message = "Enter your email address.")
        @Email(message = "Enter a valid email address.")
        @CodePointLength(max = 255, message = "Use no more than 255 characters for your email.")
        String email,

        @NotBlank(message = "Enter a password.")
        @RegistrationPassword
        String password
) {
    public RegisterRequest {
        if (name != null) {
            name = name.strip();
        }
        if (email != null) {
            email = email.strip().toLowerCase(Locale.ROOT);
        }
    }

    @Override
    public String toString() {
        return "RegisterRequest[redacted]";
    }
}
