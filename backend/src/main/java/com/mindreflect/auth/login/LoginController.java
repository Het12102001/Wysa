package com.mindreflect.auth.login;

import com.mindreflect.auth.session.SessionHttp;
import com.mindreflect.security.AuthRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static com.mindreflect.security.AuthRoutes.LOGIN;

@RestController
class LoginController {

    private final LoginService login;
    private final SessionHttp responses;
    private final AuthRateLimiter limiter;

    LoginController(LoginService login, SessionHttp responses, AuthRateLimiter limiter) {
        this.login = login;
        this.responses = responses;
        this.limiter = limiter;
    }

    @PostMapping(path = LOGIN, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        limiter.check(AuthRateLimiter.Action.LOGIN, request.getRemoteAddr(), body.email());
        var session = login.login(body);
        return session.isPresent() ? responses.success(session.orElseThrow()) : responses.invalidCredentials();
    }
}
