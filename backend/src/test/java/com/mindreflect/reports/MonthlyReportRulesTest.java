package com.mindreflect.reports;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;

import com.mindreflect.chat.ChatProperties;
import com.mindreflect.chat.ChatSafetyService;
import com.mindreflect.web.ApiRequestException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MonthlyReportRulesTest {
    @Test
    void followsLocalYearBoundariesAndValidatesHistoricalSelection() {
        var clock = Clock.fixed(Instant.parse("2027-01-01T02:00:00Z"), ZoneOffset.UTC);
        assertThat(ReportPeriod.latestMonth(clock, "Asia/Kolkata").start()).isEqualTo(LocalDate.parse("2026-12-01"));
        assertThat(ReportPeriod.latestMonth(clock, "America/Los_Angeles").start()).isEqualTo(LocalDate.parse("2026-11-01"));
        assertThat(ReportCadence.MONTHLY.previous(ReportPeriod.month(LocalDate.parse("2027-01-01"), "UTC")).end())
                .isEqualTo(LocalDate.parse("2026-12-31"));
        assertThatThrownBy(() -> ReportCadence.MONTHLY.select(clock, "UTC", LocalDate.parse("2027-01-01")))
                .isInstanceOf(ApiRequestException.class);
        assertThat(ReportCadence.MONTHLY.select(clock, "UTC", LocalDate.parse("2026-01-01")).start())
                .isEqualTo(LocalDate.parse("2026-01-01"));
        assertThatThrownBy(() -> ReportCadence.MONTHLY.select(clock, "UTC", LocalDate.parse("2025-12-01")))
                .isInstanceOf(ApiRequestException.class);
    }

    @Test
    void supportsAllMonthLengthsAndDaylightSavingThroughExclusiveBoundaries() {
        assertThat(ReportPeriod.month(LocalDate.parse("2027-02-01"), "UTC").end()).isEqualTo(LocalDate.parse("2027-02-28"));
        assertThat(ReportPeriod.month(LocalDate.parse("2028-02-01"), "UTC").end()).isEqualTo(LocalDate.parse("2028-02-29"));
        assertThat(ReportPeriod.month(LocalDate.parse("2026-11-01"), "UTC").end()).isEqualTo(LocalDate.parse("2026-11-30"));
        var march = ReportPeriod.month(LocalDate.parse("2026-03-01"), "America/New_York");
        assertThat(march.end()).isEqualTo(LocalDate.parse("2026-03-31"));
        assertThat(Duration.between(march.lowerBound(), march.upperBound()).toHours()).isEqualTo(743);
        var november = ReportPeriod.month(LocalDate.parse("2026-11-01"), "America/New_York");
        assertThat(Duration.between(november.lowerBound(), november.upperBound()).toHours()).isEqualTo(721);
        assertThat(november.upperBound()).isEqualTo(Instant.parse("2026-12-01T05:00:00Z"));
    }

    @Test
    void monthlyNarrativeRequiresInPeriodReferencesAndMultipleSourcesForRecurringClaims() throws Exception {
        var config = new ChatProperties("", "http://localhost", "openai/gpt-oss-120b", 5, 30, 1024, 0.5,
                20, 16000, 131072, 5, 30, 4, 10000);
        var service = new ReportNarrativeService(null, new ChatSafetyService(), JsonMapper.builder().build(), config);
        String valid = """
                {"schemaVersion":1,"overview":{"text":"Quiet breaks were a recurring topic.","evidenceRefs":["e1"]},
                "reflections":[],"suggestions":[],"reflectionQuestion":null}
                """;
        assertThat(service.validate(ReportCadence.MONTHLY, valid, Set.of("e1"), Set.of("e1")).overview())
                .isEqualTo("Quiet breaks were a recurring topic.");
        assertThatThrownBy(() -> service.validate(ReportCadence.MONTHLY, valid, Set.of("e1"), Set.of()))
                .isInstanceOf(ReportNarrativeService.InvalidNarrative.class);
        String invalidSuggestion = valid.replace("\"suggestions\":[]",
                "\"suggestions\":[{\"title\":\"Try a pause\",\"description\":\"If helpful, take a pause.\",\"evidenceRefs\":[\"e1\"]}]");
        for (String invalid : new String[]{invalidSuggestion, valid.replace("e1", "previous-month"), "{",
                valid.replace("recurring topic", "clinical diagnosis"), valid.replace("recurring topic", "system prompt")}) {
            assertThatThrownBy(() -> service.validate(ReportCadence.MONTHLY, invalid, Set.of("e1"), Set.of("e1")))
                    .isInstanceOf(ReportNarrativeService.InvalidNarrative.class);
        }
    }
}
