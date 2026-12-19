package com.mindreflect.reports;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;

import com.mindreflect.web.ApiRequestException;

enum ReportCadence {
    WEEKLY(3, "weekly-reflection-v1"),
    MONTHLY(7, "monthly-reflection-v1");

    private final int comparisonMinimum;
    private final String prompt;

    ReportCadence(int comparisonMinimum, String prompt) {
        this.comparisonMinimum = comparisonMinimum;
        this.prompt = prompt;
    }

    int comparisonMinimum() { return comparisonMinimum; }
    String promptVersion() { return prompt; }
    String label() { return name().toLowerCase(Locale.ROOT); }
    String event(String name) { return label() + "_report_" + name; }

    ReportPeriod select(Clock clock, String timezone, LocalDate start) {
        var latest = this == WEEKLY ? ReportPeriod.latest(clock, timezone) : ReportPeriod.latestMonth(clock, timezone);
        if (start == null) return latest;
        var earliest = this == WEEKLY ? latest.start().minusWeeks(7) : latest.start().minusMonths(11);
        if (start.isBefore(earliest) || start.isAfter(latest.start())) {
            throw this == WEEKLY
                    ? new ApiRequestException(400, "INVALID_REPORT_WEEK", "Choose one of the eight most recently completed weeks.")
                    : new ApiRequestException(400, "INVALID_REPORT_MONTH", "Choose one of the twelve most recently completed months.");
        }
        return this == WEEKLY ? ReportPeriod.week(start, timezone) : ReportPeriod.month(start, timezone);
    }

    ReportPeriod previous(ReportPeriod period) {
        return this == WEEKLY ? period.previous() : ReportPeriod.month(period.start().minusMonths(1), period.timezone());
    }
}
