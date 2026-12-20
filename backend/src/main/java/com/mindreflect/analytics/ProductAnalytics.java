package com.mindreflect.analytics;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.mindreflect.consent.ConsentService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductAnalytics {
    public enum Feature { CHAT, MOOD, INSIGHTS, WEEKLY, MONTHLY, NOTIFICATIONS, FEEDBACK }
    public enum Stage {
        ELIGIBLE(null), OPENED("opened_at"), ENGAGED("engaged_at"), FEEDBACK("feedback_at"),
        RETURNED("returned_at"), GENERATED("generated_at"), STATISTICS("statistics_at"),
        AI_ELIGIBLE("ai_eligible_at"), AI_REQUESTED("ai_requested_at"),
        AI_COMPLETED("ai_completed_at"), AI_VIEWED("ai_viewed_at");

        private final String column;
        Stage(String column) { this.column = column; }
    }

    private static final String ELIGIBLE_SUBJECT = """
            SELECT u.analytics_subject FROM users u JOIN user_preferences p ON p.user_id = u.id
            WHERE u.id = :owner AND u.role = 'USER' AND u.is_active AND p.analytics_enabled_at <= :at
            AND EXISTS (SELECT 1 FROM (
                SELECT granted, policy_version FROM consent_events
                WHERE user_id = u.id AND consent_type = 'PRIVACY_POLICY' ORDER BY created_at DESC, id ASC LIMIT 1
            ) privacy WHERE privacy.granted AND privacy.policy_version = :policy)
            """;
    private final JdbcClient jdbc;
    private final Clock clock;

    ProductAnalytics(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void action(UUID owner, Feature feature) {
        action(owner, feature, false);
    }

    public void actionOncePerDay(UUID owner, Feature feature) {
        action(owner, feature, true);
    }

    private void action(UUID owner, Feature feature, boolean oncePerDay) {
        var now = clock.instant().atOffset(ZoneOffset.UTC);
        String conflict = oncePerDay ? "DO NOTHING" : """
                DO UPDATE SET first_at = LEAST(analytics_activity.first_at, excluded.first_at),
                    last_at = GREATEST(analytics_activity.last_at, excluded.last_at),
                    uses = analytics_activity.uses + 1
                """;
        values("""
                INSERT INTO analytics_activity (subject, day, feature, first_at, last_at, uses)
                SELECT candidate.analytics_subject, CAST(:day AS DATE), :feature, :at, :at, 1
                FROM (%s) candidate
                ON CONFLICT (subject, day, feature) %s
                """.formatted(ELIGIBLE_SUBJECT, conflict), owner, now)
                .param("day", now.toLocalDate()).param("feature", feature.name()).update();
    }

    @Transactional
    public void observe(UUID owner, String cadence, java.time.LocalDate start) {
        if (jdbc.sql("SELECT id FROM users WHERE id=:owner AND is_active FOR SHARE")
                .param("owner", owner).query(UUID.class).optional().isPresent()) {
            report(owner, cadence, start, Stage.ELIGIBLE);
        }
    }

    public void report(UUID owner, String cadence, java.time.LocalDate start, Stage stage) {
        var now = clock.instant().atOffset(ZoneOffset.UTC);
        String field = stage.column;
        String columns = field == null ? "" : ", " + field;
        String append = field == null ? "" : ", :at";
        String conflict = field == null ? "DO NOTHING"
                : "DO UPDATE SET " + field + " = LEAST(analytics_report_periods." + field + ", excluded." + field + ")";
        values("""
                INSERT INTO analytics_report_periods (subject, cadence, period_start, observed_at%s)
                SELECT candidate.analytics_subject, :cadence, :start, :at%s FROM (%s) candidate
                ON CONFLICT (subject, cadence, period_start) %s
                """.formatted(columns, append, ELIGIBLE_SUBJECT, conflict), owner, now)
                .param("cadence", cadence).param("start", start).update();
    }

    @Transactional
    public void clear(UUID owner) {
        for (String table : java.util.List.of("analytics_activity", "analytics_report_periods")) {
            jdbc.sql("DELETE FROM " + table + " WHERE subject = (SELECT analytics_subject FROM users WHERE id=:owner)")
                    .param("owner", owner).update();
        }
    }

    private JdbcClient.StatementSpec values(String sql, UUID owner, OffsetDateTime now) {
        return jdbc.sql(sql).param("owner", owner).param("at", now).param("policy", ConsentService.POLICY_VERSION);
    }
}
