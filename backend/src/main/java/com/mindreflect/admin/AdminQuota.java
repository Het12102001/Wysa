package com.mindreflect.admin;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.mindreflect.web.ApiRequestException;
import org.springframework.stereotype.Component;

@Component
class AdminQuota {
    private final Map<UUID, Integer> points = new HashMap<>();
    private final Clock clock;
    private long minute = Long.MIN_VALUE;

    AdminQuota(Clock clock) { this.clock = clock; }

    synchronized void require(UUID admin, int cost) {
        long second = clock.instant().getEpochSecond();
        long bucket = Math.floorDiv(second,60);
        if (minute != bucket) {
            points.clear();
            minute = bucket;
        }
        int used = points.getOrDefault(admin,0);
        if (used+cost>150 || (!points.containsKey(admin) && points.size()>=2048)) {
            throw new ApiRequestException(429,"ADMIN_RATE_LIMITED","Wait before making more admin requests.",60-Math.floorMod(second,60));
        }
        points.put(admin,used+cost);
    }
}
