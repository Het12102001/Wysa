package com.mindreflect.moods;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record MoodSummaryResponse(LocalDate periodStart, LocalDate periodEnd, String timezone,
        int totalDays, int eligibleDays, int recordedDays, int missingDays, BigDecimal averageMood,
        Integer highestMood, Integer lowestMood, Map<MoodLabel, Integer> distribution, List<DailyMood> dailyTrend) {

    public record DailyMood(LocalDate date, Integer moodScore) {
    }
}
