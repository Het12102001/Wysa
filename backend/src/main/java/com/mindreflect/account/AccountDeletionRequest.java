package com.mindreflect.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

record AccountDeletionRequest(
        @NotBlank(message = "Enter your current password.") String password,
        @NotBlank(message = "Type DELETE to confirm.")
        @Pattern(regexp = "DELETE", message = "Type DELETE to confirm.") String confirmation
) {
    @Override
    public String toString() {
        return "AccountDeletionRequest[redacted]";
    }
}
