package com.mindreflect.reports;

import java.time.Clock;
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

class WeeklyReportRulesTest {
    @Test
    void usesTheLastCompletedLocalWeekAndCrossesYearBoundaries() {
        var clock = Clock.fixed(Instant.parse("2026-01-05T03:00:00Z"), ZoneOffset.UTC);
        assertThat(ReportPeriod.latest(clock, "Asia/Kolkata").start()).isEqualTo(LocalDate.parse("2025-12-29"));
        assertThat(ReportPeriod.latest(clock, "America/New_York").start()).isEqualTo(LocalDate.parse("2025-12-22"));
        assertThatThrownBy(() -> ReportPeriod.week(LocalDate.parse("2026-01-04"), "UTC")).isInstanceOf(ApiRequestException.class);
    }

    @Test
    void usesCalendarWeeksAcrossLeapDaysAndDstTransitions() {
        var leap = ReportPeriod.week(LocalDate.parse("2024-02-26"), "UTC");
        assertThat(leap.end()).isEqualTo(LocalDate.parse("2024-03-03"));
        var march = ReportPeriod.week(LocalDate.parse("2026-03-02"), "America/New_York");
        var october = ReportPeriod.week(LocalDate.parse("2026-10-26"), "America/New_York");
        assertThat(java.time.Duration.between(march.lowerBound(), march.upperBound()).toHours()).isEqualTo(167);
        assertThat(java.time.Duration.between(october.lowerBound(), october.upperBound()).toHours()).isEqualTo(169);
        assertThat(march.upperBound()).isEqualTo(Instant.parse("2026-03-09T04:00:00Z"));
        assertThat(march.previous().upperBound()).isEqualTo(march.lowerBound());
    }

    @Test
    void keepsValidQualitativeNarrativeAndRejectsInvalidEvidenceAndNumericalClaims() throws Exception {
        var config = new ChatProperties("", "http://localhost", "openai/gpt-oss-120b", 5, 30, 1024, 0.5,
                20, 16000, 131072, 5, 30, 4, 10000);
        var service = new WeeklyNarrativeService(null, new ChatSafetyService(), JsonMapper.builder().build(), config);
        String good = """
                {"schemaVersion":1,"overview":{"text":"You discussed work this week. You also made space for a quiet break.",
                "evidenceRefs":["e1"]},"reflections":[],"suggestions":[],"reflectionQuestion":null}
                """;
        assertThat(service.validate(good, Set.of("e1")).overview()).contains("quiet break");
        for (String invalid : new String[] {"{", good.replace("e1", "outside"), good.replace("\"e1\"", "\"e1\",\"e1\""),
                good.replace("quiet break", "30% improvement"), good.replace("quiet break", "clinical diagnosis"),
                good.replace("\"schemaVersion\":1", "\"schemaVersion\":2"), good + "{}"}) {
            assertThatThrownBy(() -> service.validate(invalid, Set.of("e1")))
                    .isInstanceOf(WeeklyNarrativeService.InvalidNarrative.class);
        }
    }
}
