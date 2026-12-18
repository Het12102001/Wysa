package com.mindreflect.chat;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

import com.mindreflect.web.ApiRequestException;
import org.springframework.stereotype.Component;

@Component
class ChatCapacity {

    private final ChatProperties config;
    private final Clock clock;
    private final Semaphore global;
    private final ConcurrentHashMap<UUID, Boolean> activeConversations = new ConcurrentHashMap<>();
    private final Map<UUID, Usage> usage = new HashMap<>();
    private long nextCleanup;

    ChatCapacity(ChatProperties config, Clock clock) {
        this.config = config;
        this.clock = clock;
        this.global = new Semaphore(config.maxConcurrent());
    }

    Lease claim(UUID conversation) {
        if (!global.tryAcquire()) {
            throw limited(2, "The chat service is busy. Please try again shortly.");
        }
        if (activeConversations.putIfAbsent(conversation, Boolean.TRUE) != null) {
            global.release();
            throw new ApiRequestException(409, "CHAT_IN_PROGRESS", "This conversation already has a reply in progress.");
        }
        return () -> {
            activeConversations.remove(conversation);
            global.release();
        };
    }

    synchronized void countAttempt(UUID user) {
        long now = clock.instant().getEpochSecond();
        long minute = Math.floorDiv(now, 60);
        long day = Math.floorDiv(now, 86400);
        if (now >= nextCleanup) {
            usage.values().removeIf(value -> value.day < day);
            nextCleanup = now + 60;
        }
        Usage previous = usage.get(user);
        if (previous == null && usage.size() >= config.rateCapacity()) {
            throw limited(86400 - Math.floorMod(now, 86400), "The chat service is busy. Please try again later.");
        }

        int minuteCount = previous != null && previous.minute == minute ? previous.minuteCount : 0;
        int dayCount = previous != null && previous.day == day ? previous.dayCount : 0;
        if (dayCount >= config.perDay()) {
            throw limited(86400 - Math.floorMod(now, 86400), "You’ve reached the daily chat limit.");
        }
        if (minuteCount >= config.perMinute()) {
            throw limited(60 - Math.floorMod(now, 60), "You’ve reached the chat limit for this minute.");
        }
        usage.put(user, new Usage(minute, minuteCount + 1, day, dayCount + 1));
    }

    private ApiRequestException limited(long seconds, String message) {
        return new ApiRequestException(429, "CHAT_RATE_LIMITED", message, seconds);
    }

    private record Usage(long minute, int minuteCount, long day, int dayCount) {
    }

    interface Lease extends AutoCloseable {
        @Override
        void close();
    }
}
