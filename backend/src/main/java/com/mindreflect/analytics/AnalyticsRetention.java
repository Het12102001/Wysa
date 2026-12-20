package com.mindreflect.analytics;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
class AnalyticsRetention {
    private final JdbcClient jdbc;
    private final Clock clock;

    AnalyticsRetention(JdbcClient jdbc,Clock clock) {
        this.jdbc=jdbc;
        this.clock=clock;
    }

    @Scheduled(initialDelayString="PT15M",fixedDelayString="PT15M")
    void prune() {
        var cutoff=clock.instant().minus(Duration.ofDays(180)).atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                DELETE FROM analytics_activity WHERE (subject,day,feature) IN (
                    SELECT subject,day,feature FROM analytics_activity WHERE day<:cutoff
                    ORDER BY day LIMIT 5000 FOR UPDATE SKIP LOCKED
                )
                """).param("cutoff",cutoff.toLocalDate()).update();
        jdbc.sql("""
                DELETE FROM analytics_report_periods WHERE (subject,cadence,period_start) IN (
                    SELECT subject,cadence,period_start FROM analytics_report_periods WHERE observed_at<:cutoff
                    ORDER BY observed_at LIMIT 5000 FOR UPDATE SKIP LOCKED
                )
                """).param("cutoff",cutoff).update();
        jdbc.sql("""
                DELETE FROM analytics_operations WHERE id IN (
                    SELECT id FROM analytics_operations WHERE kind IN ('AI','NOTIFICATION','REPORT') AND occurred_at<:cutoff
                    ORDER BY occurred_at LIMIT 5000 FOR UPDATE SKIP LOCKED
                )
                """).param("cutoff",cutoff).update();
    }
}
