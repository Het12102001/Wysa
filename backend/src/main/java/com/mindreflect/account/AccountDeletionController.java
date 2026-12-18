package com.mindreflect.account;

import java.security.Principal;
import java.util.UUID;

import com.mindreflect.auth.session.SessionHttp;
import com.mindreflect.security.AuthRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static com.mindreflect.security.AuthRoutes.CURRENT_USER;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

@RestController
class AccountDeletionController {

    private final AccountDeletionService service;
    private final AuthRateLimiter limiter;
    private final SessionHttp sessionHttp;

    AccountDeletionController(AccountDeletionService service, AuthRateLimiter limiter, SessionHttp sessionHttp) {
        this.service = service;
        this.limiter = limiter;
        this.sessionHttp = sessionHttp;
    }

    @DeleteMapping(path = CURRENT_USER, consumes = APPLICATION_JSON_VALUE)
    ResponseEntity<Void> delete(Principal principal, HttpServletRequest request, @RequestBody @Valid AccountDeletionRequest body) {
        UUID userId = UUID.fromString(principal.getName());
        limiter.check(AuthRateLimiter.Action.DELETE_ACCOUNT, request.getRemoteAddr(), userId.toString());
        service.delete(userId, body.password());
        return sessionHttp.loggedOut();
    }
}
