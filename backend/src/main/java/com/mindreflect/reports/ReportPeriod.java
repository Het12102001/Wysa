package com.mindreflect.reports;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;

import com.mindreflect.web.ApiRequestException;

public record ReportPeriod(LocalDate start, LocalDate end, String timezone) {
    static ReportPeriod latest(Clock clock, String timezone) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneId.of(timezone));
        return week(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1), timezone);
    }

    static ReportPeriod week(LocalDate start, String timezone) {
        if (start.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new ApiRequestException(400, "INVALID_REPORT_WEEK", "Choose a completed week starting on Monday.");
        }
        return new ReportPeriod(start, start.plusDays(6), timezone);
    }

    ReportPeriod previous() {
        return week(start.minusWeeks(1), timezone);
    }

    Instant lowerBound() { return start.atStartOfDay(ZoneId.of(timezone)).toInstant(); }
    Instant upperBound() { return end.plusDays(1).atStartOfDay(ZoneId.of(timezone)).toInstant(); }
}
