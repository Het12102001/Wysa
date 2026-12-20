package com.mindreflect.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class AnalyticsQueries {
    private final JdbcClient jdbc;

    AnalyticsQueries(JdbcClient jdbc) { this.jdbc = jdbc; }

    Instant trackingSince() {
        return jdbc.sql("SELECT min(occurred_at) FROM analytics_operations WHERE kind='BASELINE'")
                .query((row, index) -> row.getObject(1, OffsetDateTime.class).toInstant()).single();
    }

    Acquisition acquisition(AnalyticsWindow window) {
        return dates("""
                SELECT count(*) total, count(*) FILTER (WHERE created_at >= :from) added
                FROM users WHERE role='USER' AND created_at < :to
                """, window).query((row, index) -> new Acquisition(row.getLong(1), row.getLong(2))).single();
    }

    List<RegistrationDay> registrations(AnalyticsWindow window) {
        return dates("""
                WITH daily AS (
                    SELECT (created_at AT TIME ZONE 'UTC')::date AS day,count(*) added
                    FROM users WHERE role='USER' AND created_at>=:from AND created_at<:to GROUP BY 1
                ), baseline AS (
                    SELECT count(*) total FROM users WHERE role='USER' AND created_at<:from
                )
                SELECT dates.day::date AS day,coalesce(daily.added,0) added,
                    baseline.total + sum(coalesce(daily.added,0)) OVER (ORDER BY dates.day) total
                FROM generate_series(CAST(:start AS date),CAST(:end AS date)-1,interval '1 day') dates(day)
                LEFT JOIN daily ON daily.day=dates.day::date CROSS JOIN baseline ORDER BY dates.day
                """, window).query((row, index) -> new RegistrationDay(row.getObject(1, LocalDate.class),
                row.getLong(2), row.getLong(3))).list();
    }

    Activation activation(AnalyticsWindow window, Instant tracking) {
        return dates("""
                WITH mature AS (
                    SELECT u.id,u.analytics_subject,u.created_at
                    FROM users u JOIN user_preferences p ON p.user_id=u.id
                    WHERE u.role='USER' AND u.created_at>=:from AND u.created_at>=:tracking
                      AND u.created_at+interval '7 days'<=:to
                      AND p.analytics_enabled_at < u.created_at+interval '7 days'
                ), stages AS (
                    SELECT mature.*, earliest.first_at,
                        EXISTS (SELECT 1 FROM consent_events c WHERE c.user_id=mature.id AND c.consent_type='PRIVACY_POLICY'
                            AND c.granted AND c.created_at<mature.created_at+interval '7 days') acknowledged
                    FROM mature
                    LEFT JOIN LATERAL (
                        SELECT min(a.first_at) first_at FROM analytics_activity a
                        WHERE a.subject=mature.analytics_subject AND a.feature IN ('CHAT','MOOD')
                          AND a.day BETWEEN (mature.created_at AT TIME ZONE 'UTC')::date
                            AND (mature.created_at AT TIME ZONE 'UTC')::date+7
                          AND a.first_at>=mature.created_at AND a.first_at<mature.created_at+interval '7 days'
                    ) earliest ON true
                )
                SELECT count(*),count(*) FILTER (WHERE acknowledged),
                    count(*) FILTER (WHERE first_at IS NOT NULL AND acknowledged),
                    CAST(avg(extract(epoch FROM first_at-created_at)/3600) FILTER (WHERE acknowledged) AS double precision)
                FROM stages
                """, window).param("tracking", at(tracking)).query((row,index) ->
                new Activation(row.getLong(1),row.getLong(2),row.getLong(3),row.getObject(4,Double.class))).single();
    }

    Active active(AnalyticsWindow window) {
        return dates("""
                SELECT count(DISTINCT subject) FILTER (WHERE day=CAST(:end AS date)-1),
                       count(DISTINCT subject) FILTER (WHERE day>=CAST(:end AS date)-7),
                       count(DISTINCT subject)
                FROM analytics_activity WHERE day>=CAST(:end AS date)-30 AND day<:end
                """,window).query((row,index)->new Active(row.getLong(1),row.getLong(2),row.getLong(3))).single();
    }

    List<ActiveDay> activity(AnalyticsWindow window) {
        return dates("""
                WITH unique_days AS (
                    SELECT DISTINCT day,subject FROM analytics_activity WHERE day>=:start AND day<:end
                ), daily AS (
                    SELECT d.day,count(*) active,count(*) FILTER (WHERE EXISTS (
                        SELECT 1 FROM analytics_activity a WHERE a.subject=d.subject AND a.day<d.day AND a.day>=d.day-30
                    )) AS returning_count FROM unique_days d GROUP BY d.day
                )
                SELECT dates.day::date,coalesce(daily.active,0),coalesce(daily.returning_count,0)
                FROM generate_series(CAST(:start AS date),CAST(:end AS date)-1,interval '1 day') dates(day)
                LEFT JOIN daily ON daily.day=dates.day::date ORDER BY dates.day
                """,window).query((row,index)->new ActiveDay(row.getObject(1,LocalDate.class),row.getLong(2),row.getLong(3))).list();
    }

    List<Retention> retention(AnalyticsWindow window, Instant tracking) {
        return dates("""
                WITH cohort AS (
                    SELECT u.analytics_subject subject,(u.created_at AT TIME ZONE 'UTC')::date registered,
                           date_trunc('week',u.created_at AT TIME ZONE 'UTC')::date week
                    FROM users u JOIN user_preferences p ON u.id=p.user_id
                    WHERE u.role='USER' AND u.created_at>=:from AND u.created_at>=:tracking AND u.created_at<:to
                      AND p.analytics_enabled_at < u.created_at+interval '1 day'
                ), offsets(label,first_day,last_day) AS (
                    VALUES ('Day 1',1,1),('Day 7',7,7),('Day 30',30,30),('Week 1',7,13),('Week 4',28,34)
                )
                SELECT week,label,count(*) AS size,
                    count(*) FILTER (WHERE registered+last_day<:end) AS mature,
                    count(*) FILTER (WHERE registered+last_day<:end AND EXISTS (
                        SELECT 1 FROM analytics_activity a WHERE a.subject=cohort.subject
                          AND a.day BETWEEN registered+first_day AND registered+last_day
                    )) AS returning_count
                FROM cohort CROSS JOIN offsets GROUP BY week,label ORDER BY week DESC,label
                """,window).param("tracking",at(tracking)).query((row,index)->new Retention(row.getObject(1,LocalDate.class),
                row.getString(2),row.getLong(3), row.getLong(4),row.getLong(5))).list();
    }

    List<Feature> features(AnalyticsWindow window) {
        return dates("""
                WITH flags AS (
                    SELECT u.analytics_subject subject,
                           exists(SELECT 1 FROM consent_events c WHERE c.user_id=u.id AND c.consent_type='AI_PROCESSING'
                               AND c.id=(SELECT current_ai.id FROM consent_events current_ai WHERE current_ai.user_id=u.id
                                   AND current_ai.consent_type='AI_PROCESSING' AND current_ai.created_at<:to
                                   ORDER BY current_ai.created_at DESC,current_ai.id ASC LIMIT 1)
                               AND c.granted AND c.policy_version=:policy) ai,
                           exists(SELECT 1 FROM consent_events c WHERE c.user_id=u.id AND c.consent_type='CONVERSATION_ANALYSIS'
                               AND c.id=(SELECT current_insight.id FROM consent_events current_insight WHERE current_insight.user_id=u.id
                                   AND current_insight.consent_type='CONVERSATION_ANALYSIS' AND current_insight.created_at<:to
                                   ORDER BY current_insight.created_at DESC,current_insight.id ASC LIMIT 1)
                               AND c.granted AND c.policy_version=:policy) insights
                    FROM users u JOIN user_preferences p ON p.user_id=u.id
                    WHERE u.role='USER' AND p.analytics_enabled_at<:to AND u.created_at<:to
                    AND EXISTS (SELECT 1 FROM (
                        SELECT granted,policy_version FROM consent_events c WHERE c.user_id=u.id AND c.consent_type='PRIVACY_POLICY'
                        AND c.created_at<:to ORDER BY c.created_at DESC,c.id ASC LIMIT 1
                    ) privacy WHERE privacy.granted AND privacy.policy_version=:policy)
                ), totals AS (
                    SELECT count(*) all_users,count(*) FILTER (WHERE ai) chat_users,count(*) FILTER (WHERE ai AND insights) insights_users FROM flags
                ), events AS (
                    SELECT a.feature,a.subject,sum(a.uses) uses FROM analytics_activity a JOIN flags f USING(subject)
                    WHERE a.day>=:start AND a.day<:end
                      AND (a.feature NOT IN ('CHAT','INSIGHTS') OR f.ai AND (a.feature='CHAT' OR f.insights))
                    GROUP BY a.feature,a.subject
                )
                SELECT catalog.feature,count(e.subject) users,coalesce(sum(e.uses),0) uses,
                    count(e.subject) FILTER (WHERE e.uses>=2) repeated,
                    CASE catalog.feature WHEN 'CHAT' THEN totals.chat_users WHEN 'INSIGHTS' THEN totals.insights_users ELSE totals.all_users END eligible
                FROM (VALUES ('CHAT'),('MOOD'),('INSIGHTS'),('WEEKLY'),('MONTHLY'),('NOTIFICATIONS'),('FEEDBACK')) catalog(feature)
                LEFT JOIN events e USING(feature) CROSS JOIN totals
                GROUP BY catalog.feature,totals.all_users,totals.chat_users,totals.insights_users
                """,window).param("policy",com.mindreflect.consent.ConsentService.POLICY_VERSION)
                .query((row,index)->new Feature(row.getString(1),row.getLong(2),row.getLong(3),row.getLong(4),row.getLong(5))).list();
    }

    List<FeatureTrend> featureTrend(AnalyticsWindow window) {
        return dates("""
                SELECT date_trunc('week',day::timestamp)::date week,feature,count(DISTINCT subject) users
                FROM analytics_activity WHERE day>=:start AND day<:end
                GROUP BY 1,2 ORDER BY 1,2
                """,window).query((row,index)->new FeatureTrend(row.getObject(1,LocalDate.class),row.getString(2),row.getLong(3))).list();
    }

    Reports reports(AnalyticsWindow window,String cadence) {
        return dates("""
                SELECT count(*),count(*) FILTER (WHERE opened_at<:to),
                    count(*) FILTER (WHERE returned_at<:to),
                    count(*) FILTER (WHERE generated_at<:to),
                    count(*) FILTER (WHERE statistics_at<:to),
                    count(*) FILTER (WHERE (generated_at<:to OR opened_at<:to)),
                    count(*) FILTER (WHERE opened_at<=engaged_at AND engaged_at<:to),
                    count(*) FILTER (WHERE opened_at<=engaged_at AND engaged_at<=feedback_at AND feedback_at<:to),
                    count(*) FILTER (WHERE ai_eligible_at<:to),
                    count(*) FILTER (WHERE ai_eligible_at<=ai_requested_at AND ai_requested_at<:to),
                    count(*) FILTER (WHERE ai_eligible_at<=ai_requested_at AND ai_requested_at<=ai_completed_at AND ai_completed_at<:to),
                    count(*) FILTER (WHERE ai_eligible_at<=ai_requested_at AND ai_requested_at<=ai_completed_at
                          AND ai_completed_at<=ai_viewed_at AND ai_viewed_at<:to)
                FROM analytics_report_periods WHERE observed_at>=:from AND observed_at<:to
                    AND (:cadence='ALL' OR cadence=:cadence)
                """,window).param("cadence",cadence).query((row,index)->new Reports(row.getLong(1),row.getLong(2),
                row.getLong(3),row.getLong(4),row.getLong(5),row.getLong(6),row.getLong(7),row.getLong(8),row.getLong(9),
                row.getLong(10),row.getLong(11),row.getLong(12))).single();
    }

    Feedback feedback(AnalyticsWindow window,String cadence) {
        return dates("""
                SELECT count(*),count(f.id),count(f.id) FILTER (WHERE f.helpfulness_rating>=4)
                FROM reports r JOIN users u ON u.id=r.user_id JOIN user_preferences p ON p.user_id=u.id
                LEFT JOIN report_feedback f ON f.report_id=r.id AND f.user_id=r.user_id
                WHERE u.role='USER' AND r.generated_at>=:from AND r.generated_at<:to AND p.analytics_enabled_at<=r.generated_at
                  AND r.status IN ('COMPLETED','PARTIAL') AND (:cadence='ALL' OR r.report_type=:cadence)
                """,window).param("cadence",cadence).query((row,index)->new Feedback(row.getLong(1),row.getLong(2),row.getLong(3))).single();
    }

    NotificationFacts notifications(AnalyticsWindow window,String cadence,String channel) {
        return dates("""
                WITH observed AS (
                    SELECT n.*,(lead.email_state='ACCEPTED') email_available
                    FROM notifications n LEFT JOIN notifications lead ON lead.user_id=n.user_id AND lead.id=n.email_group_id
                    JOIN users u ON u.id=n.user_id
                    WHERE n.period_start IS NOT NULL AND n.created_at>=:from AND n.created_at<:to AND u.role='USER'
                       AND (:cadence='ALL' OR n.type=:cadence||'_REPORT_AVAILABLE')
                )
                SELECT count(*) FILTER (WHERE in_app),count(*) FILTER (WHERE in_app AND read_at<:to),
                    count(*) FILTER (WHERE email_available),
                    count(*) FILTER (WHERE in_app AND clicked_at<:to),
                    count(*) FILTER (WHERE email_available AND email_clicked_at<:to),
                    count(*) FILTER (WHERE attributed_at<:to AND (
                        (:channel='ALL' AND (in_app OR email_available))
                        OR (:channel='IN_APP' AND in_app AND attributed_channel='IN_APP')
                        OR (:channel='EMAIL' AND email_available AND attributed_channel='EMAIL')))
                FROM observed
                """,window).param("cadence",cadence).param("channel",channel).query((row,index)->new NotificationFacts(
                row.getLong(1),row.getLong(2),row.getLong(3),row.getLong(4),row.getLong(5),row.getLong(6))).single();
    }

    Map<String,Long> operations(AnalyticsWindow window,String kind,String scope,String channel) {
        return dates("""
                SELECT event||':'||outcome metric,count(*) n FROM analytics_operations
                WHERE kind=:kind AND occurred_at>=:from AND occurred_at<:to
                  AND (:scope='ALL' OR scope=:scope)
                  AND (:channel='ALL' OR channel=:channel)
                  AND NOT (kind='NOTIFICATION' AND event='ELIGIBLE' AND :channel='ALL' AND channel<>'ALL')
                GROUP BY event,outcome
                """,window).param("kind",kind).param("scope",scope).param("channel",channel)
                .query((row,index)->Map.entry(row.getString(1),row.getLong(2))).list().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,Map.Entry::getValue));
    }

    List<Ai> ai(AnalyticsWindow window) {
        return dates("""
                SELECT scope,count(*) attempts,count(*) FILTER (WHERE outcome='SUCCESS') success,
                    count(*) FILTER (WHERE outcome='TIMEOUT') timeouts,count(*) FILTER (WHERE outcome='RATE_LIMIT') rate_limited,
                    count(*) FILTER (WHERE outcome='VALIDATION') invalid,count(*) FILTER (WHERE event='RETRY') retries,
                    avg(latency_ms)::double precision,percentile_cont(0.5) WITHIN GROUP (ORDER BY latency_ms),
                    percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms)
                FROM analytics_operations WHERE kind='AI' AND event IN ('REQUEST','RETRY') AND occurred_at>=:from AND occurred_at<:to
                GROUP BY GROUPING SETS ((scope),()) ORDER BY scope NULLS FIRST
                """,window).query((row,index)->new Ai(row.getString(1)==null?"ALL":row.getString(1),row.getLong(2),
                row.getLong(3),row.getLong(4),row.getLong(5),row.getLong(6),row.getLong(7),row.getObject(8,Double.class),
                row.getObject(9,Double.class),row.getObject(10,Double.class))).list();
    }

    private JdbcClient.StatementSpec dates(String sql,AnalyticsWindow window) {
        return jdbc.sql(sql).param("start",window.start()).param("end",window.end())
                .param("from",window.start().atStartOfDay().atOffset(ZoneOffset.UTC))
                .param("to",window.end().atStartOfDay().atOffset(ZoneOffset.UTC));
    }

    private static OffsetDateTime at(Instant instant) { return instant.atOffset(ZoneOffset.UTC); }

    record Acquisition(long total,long added) { }
    record RegistrationDay(LocalDate day,long added,long total) { }
    record Activation(long mature,long acknowledged,long activated,Double hours) { }
    record Active(long daily,long weekly,long monthly) { }
    record ActiveDay(LocalDate day,long active,long returning) { }
    record Retention(LocalDate week,String label,long size,long mature,long returning) { }
    record Feature(String name,long users,long uses,long repeated,long eligible) { }
    record FeatureTrend(LocalDate week,String feature,long users) { }
    record Reports(long eligible,long opened,long returned,long generated,long statistics,long available,
                   long engaged,long funnelFeedback,long aiEligible,long aiRequested,long aiCompleted,long aiViewed) { }
    record Feedback(long generated,long votes,long helpful) { }
    record NotificationFacts(long inApp,long read,long emailAvailable,long inAppActions,long emailActions,long attributed) { }
    record Ai(String scope,long attempts,long success,long timeouts,long limited,long invalid,long retries,
              Double average,Double median,Double p95) { }
}
