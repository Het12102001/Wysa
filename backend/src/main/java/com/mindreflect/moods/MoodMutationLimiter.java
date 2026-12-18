package com.mindreflect.moods;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.mindreflect.web.ApiRequestException;
import org.springframework.stereotype.Component;

@Component
class MoodMutationLimiter {

    private static final int MAX_ATTEMPTS = 20;
    private static final int MAX_ACCOUNTS = 10_000;

    private final Clock clock;
    private final Map<UUID, Integer> counts = new HashMap<>();
    private long minute = Long.MIN_VALUE;

    MoodMutationLimiter(Clock clock) {
        this.clock = clock;
    }

    synchronized void check(UUID owner) {
        long second = clock.instant().getEpochSecond();
        long currentMinute = Math.floorDiv(second, 60);
        if (minute != currentMinute) {
            counts.clear();
            minute = currentMinute;
        }

        Integer attempts = counts.get(owner);
        if ((attempts == null && counts.size() >= MAX_ACCOUNTS) || (attempts != null && attempts >= MAX_ATTEMPTS)) {
            throw new ApiRequestException(429, "MOOD_RATE_LIMITED", "Too many mood changes. Try again shortly.",
                    60 - Math.floorMod(second, 60));
        }
        counts.put(owner, attempts == null ? 1 : attempts + 1);
    }
}
