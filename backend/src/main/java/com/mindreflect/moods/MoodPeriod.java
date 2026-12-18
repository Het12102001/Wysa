package com.mindreflect.moods;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

import com.mindreflect.web.ApiRequestException;

record MoodPeriod(LocalDate start, LocalDate end) {

    private static final Pattern ISO_DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final LocalDate MIN_DATE = LocalDate.of(1, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(9999, 12, 31);

    MoodPeriod {
        if (start.isBefore(MIN_DATE) || end.isAfter(MAX_DATE) || start.isAfter(end)
                || ChronoUnit.DAYS.between(start, end) >= 366) {
            throw invalidRange();
        }
    }

    static MoodPeriod resolve(String from, String to, LocalDate today, int defaultDays) {
        LocalDate end = to == null ? today : parse(to);
        LocalDate defaultStart = end.minusDays(defaultDays - 1);
        LocalDate start = from == null ? (defaultStart.isBefore(MIN_DATE) ? MIN_DATE : defaultStart) : parse(from);
        return new MoodPeriod(start, end);
    }

    int days() {
        return Math.toIntExact(ChronoUnit.DAYS.between(start, end)) + 1;
    }

    private static LocalDate parse(String date) {
        if (!ISO_DATE.matcher(date).matches()) {
            throw invalidRange();
        }
        try {
            return LocalDate.parse(date);
        } catch (DateTimeParseException invalid) {
            throw invalidRange();
        }
    }

    private static ApiRequestException invalidRange() {
        return new ApiRequestException(400, "INVALID_MOOD_PERIOD", "Choose valid dates covering up to 366 calendar days.");
    }
}
