package com.mindreflect.security;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AuthRateLimiter {

    public enum Action {
        LOGIN,
        REGISTER,
        DELETE_ACCOUNT,
        VERIFICATION_SEND,
        VERIFICATION_CONFIRM,
        PASSWORD_RESET_SEND,
        PASSWORD_RESET_CONFIRM,
        NOTIFICATION_PREFERENCES
    }

    private final Clock clock;
    private final int window;
    private final int capacity;
    private final Map<Action, Limits> limits;
    private final Map<Key, Counter> counters = new HashMap<>();
    private Instant nextCleanup = Instant.EPOCH;

    AuthRateLimiter(Clock clock, @Value("${app.auth.rate.window-seconds}") int window,
            @Value("${app.auth.rate.capacity}") int capacity,
            @Value("${app.auth.rate.login-source}") int loginSource,
            @Value("${app.auth.rate.login-account}") int loginAccount,
            @Value("${app.auth.rate.register-source}") int registerSource,
            @Value("${app.auth.rate.register-account}") int registerAccount,
            @Value("${app.auth.rate.delete-source}") int deleteSource,
            @Value("${app.auth.rate.delete-account}") int deleteAccount) {
        if (window <= 0 || capacity < 2 || loginSource <= 0 || loginAccount <= 0
                || registerSource <= 0 || registerAccount <= 0 || deleteSource <= 0 || deleteAccount <= 0) {
            throw new IllegalArgumentException("Authentication rate limits must be positive.");
        }
        this.clock = clock;
        this.window = window;
        this.capacity = capacity;
        this.limits = Map.of(Action.LOGIN, new Limits(loginSource, loginAccount),
                Action.REGISTER, new Limits(registerSource, registerAccount),
                Action.DELETE_ACCOUNT, new Limits(deleteSource, deleteAccount),
                Action.VERIFICATION_SEND, new Limits(25, 5),
                Action.VERIFICATION_CONFIRM, new Limits(45, 8),
                Action.PASSWORD_RESET_SEND, new Limits(15, 3),
                Action.PASSWORD_RESET_CONFIRM, new Limits(25, 5),
                Action.NOTIFICATION_PREFERENCES, new Limits(120, 20));
    }

    public synchronized void check(Action action, String source, String accountKeyValue) {
        Instant now = clock.instant();
        if (!now.isBefore(nextCleanup) || counters.size() >= capacity - 1) {
            counters.values().removeIf(counter -> !counter.expiresAt.isAfter(now));
            nextCleanup = now.plusSeconds(window);
        }
        Key sourceKey = new Key(action, true, source);
        Key accountKey = new Key(action, false, accountKeyValue);
        Counter sourceCount = current(sourceKey, now);
        Counter accountCount = current(accountKey, now);
        Limits limit = limits.get(action);
        long retry = Math.max(retryAfter(sourceCount, limit.source, now), retryAfter(accountCount, limit.account, now));
        if (retry > 0) {
            throw new LimitExceeded(retry);
        }
        int newKeys = (sourceCount == null ? 1 : 0) + (accountCount == null ? 1 : 0);
        if (counters.size() + newKeys > capacity) {
            throw new LimitExceeded(window);
        }
        increment(sourceKey, sourceCount, now);
        increment(accountKey, accountCount, now);
    }

    private Counter current(Key key, Instant now) {
        Counter counter = counters.get(key);
        if (counter != null && !counter.expiresAt.isAfter(now)) {
            counters.remove(key);
            return null;
        }
        return counter;
    }

    private long retryAfter(Counter counter, int limit, Instant now) {
        if (counter == null || counter.count < limit) {
            return 0;
        }
        return Math.max(1, java.time.Duration.between(now, counter.expiresAt).toSeconds() + 1);
    }

    private void increment(Key key, Counter counter, Instant now) {
        counters.put(key, counter == null ? new Counter(1, now.plusSeconds(window))
                : new Counter(counter.count + 1, counter.expiresAt));
    }

    private record Key(Action action, boolean source, String value) {
    }

    private record Limits(int source, int account) {
    }

    private record Counter(int count, Instant expiresAt) {
    }

    public static final class LimitExceeded extends RuntimeException {
        private final long retryAfterSeconds;

        LimitExceeded(long retryAfterSeconds) {
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }
}
