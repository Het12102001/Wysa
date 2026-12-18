package com.mindreflect.auth.session;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.mindreflect.security.AuthRoutes.LOGOUT;
import static com.mindreflect.security.AuthRoutes.REFRESH;

@RestController
class SessionController {

    private final RefreshTokenService sessions;
    private final RefreshCookie cookie;
    private final SessionHttp responses;

    SessionController(RefreshTokenService sessions, RefreshCookie cookie, SessionHttp responses) {
        this.sessions = sessions;
        this.cookie = cookie;
        this.responses = responses;
    }

    @PostMapping(path = REFRESH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> refresh(HttpServletRequest request) {
        var session = sessions.refresh(cookie.read(request));
        return session.isPresent() ? responses.success(session.orElseThrow()) : responses.invalidSession();
    }

    @PostMapping(path = LOGOUT, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> logout(HttpServletRequest request) {
        sessions.logout(cookie.read(request));
        return responses.loggedOut();
    }
}
