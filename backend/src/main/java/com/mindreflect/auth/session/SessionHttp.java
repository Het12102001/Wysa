package com.mindreflect.auth.session;

import com.mindreflect.web.ApiError;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

@Component
public class SessionHttp {

    private final RefreshCookie cookie;

    SessionHttp(RefreshCookie cookie) {
        this.cookie = cookie;
    }

    public ResponseEntity<SessionResponse> success(SessionIssue session) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(HttpHeaders.SET_COOKIE, cookie.issue(session))
                .body(session.response());
    }

    public ResponseEntity<ApiError> invalidCredentials() {
        return ResponseEntity.status(401).cacheControl(CacheControl.noStore())
                .body(new ApiError(401, "INVALID_CREDENTIALS", "Invalid email or password."));
    }

    ResponseEntity<ApiError> invalidSession() {
        return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).header(HttpHeaders.SET_COOKIE, cookie.clear())
                .body(new ApiError(401, "INVALID_SESSION", "Sign in to continue."));
    }

    public ResponseEntity<Void> loggedOut() {
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).header(HttpHeaders.SET_COOKIE, cookie.clear())
                .build();
    }
}
