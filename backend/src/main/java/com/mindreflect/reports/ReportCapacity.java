package com.mindreflect.reports;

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
public class ReportCapacity {
    private final Clock clock;
    private long minute = Long.MIN_VALUE;
    private final Map<UUID, Integer> attempts = new HashMap<>();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), Thread.ofPlatform().daemon().name("wellness-report-", 0).factory());

    ReportCapacity(Clock clock) { this.clock = clock; }

    synchronized void admit(UUID owner, ReportCadence cadence) {
        long seconds = clock.instant().getEpochSecond();
        long bucket = Math.floorDiv(seconds, 60);
        if (bucket != minute) {
            attempts.clear();
            minute = bucket;
        }
        Integer count = attempts.get(owner);
        if ((count == null && attempts.size() >= 10000) || (count != null && count >= 4)) {
            throw new ApiRequestException(429, cadence.name() + "_RATE_LIMITED", "Too many report requests. Try again shortly.",
                    60 - Math.floorMod(seconds, 60));
        }
        attempts.put(owner, count == null ? 1 : count + 1);
    }

    void submit(Runnable task) { executor.execute(task); }

    public boolean available() { return !executor.isShutdown(); }

    @PreDestroy void close() { executor.shutdownNow(); }
}
