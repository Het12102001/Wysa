package com.mindreflect.admin;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

record AnalyticsWindow(LocalDate start, LocalDate end, LocalDate asOf) {
    static AnalyticsWindow select(LocalDate start, LocalDate end, Clock clock) {
        var today = LocalDate.ofInstant(clock.instant(),ZoneOffset.UTC);
        if (start==null && end==null) return new AnalyticsWindow(today.minusDays(30),today,today);
        if (start==null || end==null || end.isAfter(today) || start.isBefore(today.minusDays(730))) {
            throw AdminAccounts.invalid("Choose a completed UTC date range within the last two years.");
        }
        long days = ChronoUnit.DAYS.between(start,end);
        if (days<7 || days>90) throw AdminAccounts.invalid("Choose a date range from 7 through 90 days.");
        return new AnalyticsWindow(start,end,today);
    }

    AnalyticsWindow previous() { return new AnalyticsWindow(start.minusDays(days()),start,asOf); }
    long days() { return ChronoUnit.DAYS.between(start,end); }
}
