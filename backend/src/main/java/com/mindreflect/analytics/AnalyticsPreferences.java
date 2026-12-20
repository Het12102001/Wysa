package com.mindreflect.analytics;

import java.security.Principal;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.UUID;

import com.mindreflect.consent.ConsentService;
import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;
import com.mindreflect.web.ApiRequestException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me/analytics-preference")
public class AnalyticsPreferences {
    private final Store store;

    AnalyticsPreferences(Store store) { this.store = store; }

    @GetMapping
    ResponseEntity<Choice> read(Principal principal) {
        return ok(store.get(UUID.fromString(principal.getName())));
    }

    @PutMapping
    ResponseEntity<Choice> update(Principal principal, @RequestBody @Valid Choice request) {
        return ok(store.save(UUID.fromString(principal.getName()), request.enabled()));
    }

    private static ResponseEntity<Choice> ok(Choice choice) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(choice);
    }

    public record Choice(@NotNull Boolean enabled) { }

    @Service
    static class Store {
        private final JdbcClient jdbc;
        private final UserRepository users;
        private final ConsentService consent;
        private final ProductAnalytics analytics;
        private final Clock clock;

        Store(JdbcClient jdbc, UserRepository users, ConsentService consent, ProductAnalytics analytics, Clock clock) {
            this.jdbc = jdbc;
            this.users = users;
            this.consent = consent;
            this.analytics = analytics;
            this.clock = clock;
        }

        Choice get(UUID owner) {
            return new Choice(jdbc.sql("SELECT analytics_enabled_at IS NOT NULL FROM user_preferences WHERE user_id=:owner")
                    .param("owner", owner).query(Boolean.class).optional().orElse(false));
        }

        @Transactional
        Choice save(UUID owner, boolean enable) {
            users.lockById(owner).filter(User::isActive).orElseThrow(ApiRequestException::authenticationRequired);
            if (enable && !consent.hasCurrentPrivacyAcknowledgement(owner)) {
                throw new ApiRequestException(403, "ANALYTICS_PRIVACY_REQUIRED", "Review the current privacy notice first.");
            }
            if (enable) {
                jdbc.sql("""
                        UPDATE user_preferences SET analytics_enabled_at=COALESCE(analytics_enabled_at,:at) WHERE user_id=:owner
                        """).param("at", clock.instant().atOffset(ZoneOffset.UTC)).param("owner", owner).update();
            } else {
                jdbc.sql("UPDATE user_preferences SET analytics_enabled_at=NULL WHERE user_id=:owner")
                        .param("owner", owner).update();
                analytics.clear(owner);
            }
            return get(owner);
        }
    }
}
