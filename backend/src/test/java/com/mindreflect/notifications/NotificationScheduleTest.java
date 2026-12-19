package com.mindreflect.notifications;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

import com.mindreflect.reports.ReportDeliveryAccess.Cadence;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationScheduleTest {
    @Test
    void shiftsSpringGapAndChoosesTheFirstFallOccurrence() {
        var spring = settings("America/New_York", "02:30", "00:00", "00:00");
        var fall = settings("America/New_York", "01:30", "00:00", "00:00");
        assertThat(NotificationSchedule.delivery(LocalDate.parse("2026-03-08"), spring))
                .isEqualTo(Instant.parse("2026-03-08T07:30:00Z"));
        assertThat(NotificationSchedule.delivery(LocalDate.parse("2026-11-01"), fall))
                .isEqualTo(Instant.parse("2026-11-01T05:30:00Z"));
    }

    @Test
    void doesNotDeliverDuringTheRepeatedQuietHour() {
        var settings = settings("America/New_York", "00:30", "22:00", "01:30");
        assertThat(NotificationSchedule.delivery(LocalDate.parse("2026-11-01"), settings))
                .isEqualTo(Instant.parse("2026-11-01T06:30:00Z"));
    }

    @Test
    void enforcesTheShiftedEndOfSpringQuietHours() {
        var settings = settings("America/New_York", "00:30", "22:00", "02:30");
        assertThat(NotificationSchedule.outsideQuiet(Instant.parse("2026-03-08T07:15:00Z"), settings))
                .isEqualTo(Instant.parse("2026-03-08T07:30:00Z"));
    }

    @Test
    void handlesYearBoundariesAndCoincidentSchedules() {
        var settings = settings("UTC", "09:00", "22:00", "08:00");
        var january = NotificationSchedule.plan(settings, Instant.parse("2027-01-01T09:00:00Z"));
        assertThat(january.due()).singleElement().satisfies(period -> {
            assertThat(period.cadence()).isEqualTo(Cadence.MONTHLY);
            assertThat(period.start()).isEqualTo(LocalDate.parse("2026-12-01"));
            assertThat(period.end()).isEqualTo(LocalDate.parse("2026-12-31"));
        });
        var both = NotificationSchedule.plan(settings, Instant.parse("2026-06-01T09:00:00Z"));
        assertThat(both.due()).extracting(NotificationSchedule.Period::cadence).containsExactly(Cadence.WEEKLY, Cadence.MONTHLY);
    }

    @Test
    void supportsOvernightAndSameDayQuietHoursWithABoundedCatchUp() {
        var night = settings("UTC", "23:30", "22:00", "08:00");
        assertThat(NotificationSchedule.plan(night, Instant.parse("2026-06-01T23:30:00Z")).due()).isEmpty();
        assertThat(NotificationSchedule.plan(night, Instant.parse("2026-06-02T08:00:00Z")).due()).hasSize(2);
        assertThat(NotificationSchedule.plan(night, Instant.parse("2026-06-03T08:00:00Z")).due()).isEmpty();
        var day = settings("UTC", "09:00", "08:00", "10:00");
        assertThat(NotificationSchedule.plan(day, Instant.parse("2026-06-01T09:59:00Z")).next())
                .isEqualTo(Instant.parse("2026-06-01T10:00:00Z"));
    }

    private NotificationSchedule.Settings settings(String zone, String time, String start, String end) {
        return new NotificationSchedule.Settings(zone, true, true, true, false, LocalTime.parse(time),
                LocalTime.parse(start), LocalTime.parse(end), false);
    }
}
