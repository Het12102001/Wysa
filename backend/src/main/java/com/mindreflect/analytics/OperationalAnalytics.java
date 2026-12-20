package com.mindreflect.analytics;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.function.Supplier;

import com.mindreflect.chat.ChatProperties;
import com.mindreflect.web.ApiRequestException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class OperationalAnalytics {
    private static final Logger LOG = LoggerFactory.getLogger(OperationalAnalytics.class);
    private final JdbcClient jdbc;
    private final Clock clock;
    private final ChatProperties chat;

    public OperationalAnalytics(JdbcClient jdbc, Clock clock, ChatProperties chat) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.chat = chat;
    }

    public <T> T measure(String scope, boolean retry, Supplier<T> action) {
        if (chat.apiKey() == null || chat.apiKey().isBlank()) {
            record("AI", scope, "BLOCKED", "NOT_CONFIGURED", "AI", null);
            return action.get();
        }
        long started = System.nanoTime();
        String outcome = "SUCCESS";
        try {
            return action.get();
        } catch (ApiRequestException failure) {
            outcome = switch (failure.error().code()) {
                case "AI_SERVICE_TIMEOUT" -> "TIMEOUT";
                case "AI_RATE_LIMITED" -> "RATE_LIMIT";
                case "INVALID_AI_RESPONSE" -> "VALIDATION";
                case "AI_SERVICE_UNAVAILABLE" -> "PROVIDER_FAILURE";
                default -> "UNAVAILABLE";
            };
            throw failure;
        } catch (RuntimeException failure) {
            outcome = "VALIDATION";
            throw failure;
        } finally {
            record("AI", scope, retry ? "RETRY" : "REQUEST", outcome, "AI",
                    (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - started) / 1_000_000));
        }
    }

    public void report(String cadence, String event, String outcome) {
        record("REPORT", cadence, event, outcome, "ALL", null);
    }

    public void notification(String event, Object cadence, String channel, String outcome) {
        record("NOTIFICATION", cadence.toString(), event.toUpperCase(Locale.ROOT), outcome, channel, null);
    }

    public void heartbeat(String scope, boolean healthy) {
        try {
            jdbc.sql("""
                    INSERT INTO analytics_operations (kind,scope,event,outcome,channel,occurred_at)
                    VALUES ('HEARTBEAT',:scope,'TICK',:outcome,'ALL',:at)
                    ON CONFLICT (scope) WHERE kind = 'HEARTBEAT'
                    DO UPDATE SET occurred_at=excluded.occurred_at,outcome=excluded.outcome
                    """).param("scope", scope).param("outcome", healthy ? "SUCCESS" : "FAILED")
                    .param("at", clock.instant().atOffset(ZoneOffset.UTC)).update();
        } catch (RuntimeException unavailable) {
            LOG.warn("analytics_heartbeat_unavailable");
        }
    }

    private void record(String kind, String scope, String event, String outcome, String channel, Integer latency) {
        try {
            jdbc.sql("""
                    INSERT INTO analytics_operations (kind,scope,event,outcome,channel,occurred_at,latency_ms)
                    VALUES (:kind,:scope,:event,:outcome,:channel,:at,:latency)
                    """).param("kind", kind).param("scope", scope).param("event", event).param("outcome", outcome)
                    .param("channel", channel).param("at", clock.instant().atOffset(ZoneOffset.UTC))
                    .param("latency", latency).update();
        } catch (RuntimeException unavailable) {
            LOG.warn("analytics_operation_unavailable");
        }
    }
}
