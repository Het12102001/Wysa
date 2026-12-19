package com.mindreflect.notifications;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;

import com.mindreflect.reports.ReportDeliveryAccess.Cadence;

final class NotificationSchedule {
    static final Duration CATCH_UP = Duration.ofHours(24);

    record Settings(String timezone, boolean weekly, boolean monthly, boolean inApp, boolean email,
                    LocalTime deliveryTime, LocalTime quietStart, LocalTime quietEnd, boolean emailVerified) {
        boolean enabled(Cadence cadence) { return cadence == Cadence.WEEKLY ? weekly : monthly; }
    }

    record Period(Cadence cadence, LocalDate start, LocalDate end, Instant due) { }
    record Plan(List<Period> due, Instant next) { }

    static Plan plan(Settings settings, Instant now) {
        var zone = ZoneId.of(settings.timezone());
        LocalDate today = now.atZone(zone).toLocalDate();
        var due = new ArrayList<Period>(2);
        Instant next = null;
        for (var cadence : Cadence.values()) {
            if (!settings.enabled(cadence)) continue;
            boolean weekly = cadence == Cadence.WEEKLY;
            LocalDate boundary = weekly ? today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    : today.withDayOfMonth(1);
            LocalDate upcoming = weekly ? boundary.plusWeeks(1) : boundary.plusMonths(1);
            Instant delivery = delivery(boundary, settings);
            Instant nextDelivery = delivery(upcoming, settings);
            if (now.isBefore(delivery)) {
                nextDelivery = delivery;
            } else if (now.isBefore(delivery.plus(CATCH_UP))) {
                Instant allowed = outsideQuiet(now, settings);
                if (allowed.equals(now)) {
                    due.add(new Period(cadence, weekly ? boundary.minusWeeks(1) : boundary.minusMonths(1),
                            boundary.minusDays(1), delivery));
                } else if (allowed.isBefore(delivery.plus(CATCH_UP))) {
                    nextDelivery = allowed;
                }
            }
            if (next == null || nextDelivery.isBefore(next)) next = nextDelivery;
        }
        return new Plan(List.copyOf(due), next);
    }

    static Instant delivery(LocalDate day, Settings settings) {
        var zone = ZoneId.of(settings.timezone());
        return outsideQuiet(day.atTime(settings.deliveryTime()).atZone(zone).toInstant(), settings);
    }

    static Instant outsideQuiet(Instant instant, Settings settings) {
        var zone = ZoneId.of(settings.timezone());
        var day = instant.atZone(zone).toLocalDate();
        if (settings.quietStart().equals(settings.quietEnd())) return instant;
        boolean overnight = settings.quietStart().isAfter(settings.quietEnd());
        for (var startDay : List.of(day.minusDays(1), day)) {
            Instant start = startDay.atTime(settings.quietStart()).atZone(zone).toInstant();
            LocalDate endDay = overnight ? startDay.plusDays(1) : startDay;
            Instant end = endDay.atTime(settings.quietEnd()).atZone(zone).withLaterOffsetAtOverlap().toInstant();
            if (!instant.isBefore(start) && instant.isBefore(end)) return end;
        }
        return instant;
    }

    private NotificationSchedule() { }
}
