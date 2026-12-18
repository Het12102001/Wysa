package com.mindreflect.auth.session;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

@Component
class RefreshCookie {

    static final String NAME = "mindreflect_refresh";
    private static final String PATH = "/api/v1/auth";

    private final Clock clock;
    private final boolean secure;
    private final String sameSite;

    RefreshCookie(Clock clock, Environment environment, @Value("${app.auth.cookie-secure}") boolean secure,
            @Value("${app.auth.cookie-same-site}") String sameSite) {
        if (!List.of("Lax", "Strict", "None").contains(sameSite)) {
            throw new IllegalArgumentException("AUTH_COOKIE_SAME_SITE must be Lax, Strict, or None.");
        }
        if (!secure && (!environment.acceptsProfiles(Profiles.of("dev")) ||
                environment.acceptsProfiles(Profiles.of("prod")) || "None".equals(sameSite))) {
            throw new IllegalArgumentException("Refresh cookies require Secure outside local HTTP development and with SameSite=None.");
        }
        this.clock = clock;
        this.secure = secure;
        this.sameSite = sameSite;
    }

    String read(HttpServletRequest request) {
        if (request.getCookies() == null) {
            return null;
        }
        List<Cookie> cookies = Arrays.stream(request.getCookies()).filter(cookie -> NAME.equals(cookie.getName())).toList();
        return cookies.size() == 1 ? cookies.getFirst().getValue() : null;
    }

    String issue(SessionIssue session) {
        long seconds = Math.max(0, Duration.between(clock.instant(), session.expiresAt()).toSeconds());
        return cookie(session.refreshToken(), seconds);
    }

    String clear() {
        return cookie("", 0);
    }

    private String cookie(String value, long seconds) {
        return ResponseCookie.from(NAME, value).httpOnly(true).secure(secure)
                .sameSite(sameSite).path(PATH).maxAge(seconds).build().toString();
    }
}
