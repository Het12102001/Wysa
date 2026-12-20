package com.mindreflect.auth.registration;

import com.mindreflect.security.AuthRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.MediaType;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.http.HttpStatus.CREATED;

@RestController
public class AuthController {

    public static final String REGISTER_PATH = "/api/v1/auth/register";

    private final AuthService authService;
    private final AuthRateLimiter limiter;

    AuthController(AuthService authService, AuthRateLimiter limiter) {
        this.authService = authService;
        this.limiter = limiter;
    }

    @PostMapping(path = REGISTER_PATH, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request) {
        limiter.check(AuthRateLimiter.Action.REGISTER, request.getRemoteAddr(), body.email());
        try {
            authService.register(body);
        } catch (DuplicateEmailException existingAccount) {
            // Return the same receipt for existing and newly registered accounts.
        }
        return ResponseEntity.status(CREATED).cacheControl(CacheControl.noStore())
                .body(new RegisterResponse("Registration request received."));
    }
}
