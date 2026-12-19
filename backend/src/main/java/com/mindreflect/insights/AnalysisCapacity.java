package com.mindreflect.insights;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.mindreflect.web.ApiRequestException;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

@Component
class AnalysisCapacity {
    private final Clock clock;
    private final Map<UUID, Integer> attempts = new HashMap<>();
    private long minute = Long.MIN_VALUE;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), Thread.ofPlatform().daemon().name("conversation-analysis-", 0).factory());

    AnalysisCapacity(Clock clock) {
        this.clock = clock;
    }

    synchronized void admit(UUID owner) {
        long second = clock.instant().getEpochSecond();
        long current = Math.floorDiv(second, 60);
        if (current != minute) {
            attempts.clear();
            minute = current;
        }
        Integer count = attempts.get(owner);
        if ((count == null && attempts.size() >= 10000) || (count != null && count >= 4)) {
            throw new ApiRequestException(429, "ANALYSIS_RATE_LIMITED", "Too many analysis requests. Try again shortly.",
                    60 - Math.floorMod(second, 60));
        }
        attempts.put(owner, count == null ? 1 : count + 1);
    }

    void execute(Runnable job) {
        executor.execute(job);
    }

    @PreDestroy
    void close() {
        executor.shutdownNow();
    }
}
