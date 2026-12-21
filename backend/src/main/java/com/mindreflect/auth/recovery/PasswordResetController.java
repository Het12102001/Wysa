package com.mindreflect.auth.recovery;

import com.mindreflect.auth.registration.RegistrationPassword;
import com.mindreflect.security.AuthRateLimiter;
import com.mindreflect.users.EmailAddress;
import com.mindreflect.web.ApiRequestException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static com.mindreflect.security.AuthRoutes.FORGOT_PASSWORD;
import static com.mindreflect.security.AuthRoutes.RESET_PASSWORD;

@RestController
class PasswordResetController {
    private final PasswordResetService resets;
    private final AuthRateLimiter limiter;

    PasswordResetController(PasswordResetService resets, AuthRateLimiter limiter) {
        this.resets = resets;
        this.limiter = limiter;
    }

    @PostMapping(path = FORGOT_PASSWORD, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> request(@Valid @RequestBody Request body, HttpServletRequest request) {
        limiter.check(AuthRateLimiter.Action.PASSWORD_RESET_SEND, request.getRemoteAddr(), body.email());
        resets.request(body.email());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping(path = RESET_PASSWORD, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> confirm(@Valid @RequestBody Confirmation body, HttpServletRequest request) {
        String digest = PasswordResetService.digest(body.token());
        limiter.check(AuthRateLimiter.Action.PASSWORD_RESET_CONFIRM, request.getRemoteAddr(), digest);
        if (!resets.confirm(digest, body.password())) {
            throw new ApiRequestException(400, "INVALID_PASSWORD_RESET_LINK", "This reset link is invalid or expired.");
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    record Request(@NotBlank @Email @CodePointLength(max = 255) String email) {
        Request { email = EmailAddress.normalize(email); }
        @Override public String toString() { return "PasswordResetRequest[redacted]"; }
    }

    record Confirmation(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
                        @NotBlank @RegistrationPassword String password) {
        @Override public String toString() { return "PasswordResetConfirmation[redacted]"; }
    }
}
