package com.mindreflect.security;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import static com.mindreflect.security.AuthRateLimiter.Action.LOGIN;
import static com.mindreflect.security.AuthRateLimiter.Action.REGISTER;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthRateLimiterTest {

    @Test
    void countsOneSourceAcrossDifferentAccountsAndKeepsActionsSeparate() {
        var limits = new AuthRateLimiter(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), 60, 10, 2, 3, 1, 2, 2, 1);
        limits.check(LOGIN, "source-a", "account-a");
        limits.check(LOGIN, "source-a", "account-b");
        assertThatThrownBy(() -> limits.check(LOGIN, "source-a", "account-c"))
                .isInstanceOf(AuthRateLimiter.LimitExceeded.class);
        limits.check(REGISTER, "source-a", "account-c");
        assertThatThrownBy(() -> limits.check(REGISTER, "source-a", "account-d"))
                .isInstanceOf(AuthRateLimiter.LimitExceeded.class);
    }

    @Test
    void keepsStateBoundedWithoutEvictingActiveLimits() {
        var limits = new AuthRateLimiter(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), 60, 2, 1, 1, 1, 1, 2, 1);
        limits.check(LOGIN, "source-a", "account-a");
        assertThatThrownBy(() -> limits.check(LOGIN, "source-b", "account-b"))
                .isInstanceOf(AuthRateLimiter.LimitExceeded.class);
        assertThatThrownBy(() -> limits.check(LOGIN, "source-a", "account-a"))
                .isInstanceOf(AuthRateLimiter.LimitExceeded.class);
    }

    @Test
    void requiresAValidSigningSecret() {
        for (String invalid : new String[]{"", "not base64", "YQ=="}) {
            assertThatThrownBy(() -> new JwtTokens(invalid, "issuer", "audience", 900))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("JWT_SECRET");
        }
    }
}
