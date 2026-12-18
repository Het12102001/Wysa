package com.mindreflect.auth.session;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefreshCookieTest {

    @Test
    void createsAndClearsSecureHostOnlyCookiesWithMatchingAttributes() {
        Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        var environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        var cookies = new RefreshCookie(clock, environment, true, "None");
        var issued = cookies.issue(new SessionIssue(null, "test-placeholder", Instant.EPOCH.plusSeconds(80)));
        assertThat(issued).contains("Secure", "HttpOnly", "SameSite=None", "Path=/api/v1/auth", "Max-Age=80")
                .doesNotContain("Domain");
        assertThat(cookies.clear()).contains("Secure", "HttpOnly", "SameSite=None", "Path=/api/v1/auth", "Max-Age=0")
                .doesNotContain("Domain");
        assertThatThrownBy(() -> new RefreshCookie(clock, environment, false, "Lax"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
