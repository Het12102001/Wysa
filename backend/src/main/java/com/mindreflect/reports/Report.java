package com.mindreflect.reports;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.ObjectMapper;

import static com.mindreflect.reports.ReportView.Status.*;

@Entity
@Table(name = "reports")
class Report {
    static final short SCHEMA_VERSION = 1;
    static final int ATTEMPT_LIMIT = 3;
    private static final Duration LEASE = Duration.ofMinutes(8);

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID owner;
    @Column(name = "report_type", nullable = false, updatable = false, length = 20)
    private String type;
    @Column(name = "period_start", nullable = false, updatable = false)
    private LocalDate start;
    @Column(name = "period_end", nullable = false, updatable = false)
    private LocalDate end;
    @Column(nullable = false, updatable = false, length = 64)
    private String timezone;
    @Column(length = 200)
    private String title;
    @Column(columnDefinition = "text")
    private String summary;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 30)
    private ReportView.Status status = PENDING;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "statistics")
    private String statistics = "{}";
    @JdbcTypeCode(SqlTypes.JSON)
    private String narrative;
    @Column(name = "schema_version")
    private Short schemaVersion = SCHEMA_VERSION;
    @Column(name = "includes_conversations", nullable = false)
    private boolean includesConversations;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "source_conversations", nullable = false)
    private String sourceConversations = "[]";
    @Column(name = "source_fingerprint", length = 64)
    private String fingerprint;
    @Column(name = "model_version", length = 100)
    private String model;
    @Column(name = "prompt_version", length = 30)
    private String promptVersion;
    @Column(name = "retry_count", nullable = false)
    private int attempts;
    @Column(name = "next_retry_at")
    private Instant retryAt;
    @Column(name = "processing_started_at")
    private Instant processingStarted;
    @Column(name = "processing_token")
    private UUID token;
    @Column(name = "error_code", length = 100)
    private String reason;
    @Column(name = "generated_at")
    private Instant generatedAt;
    @Column(name = "opened_at")
    private Instant openedAt;
    @Column(name = "completed_at")
    private Instant engagedAt;
    @Column(name = "returned_at")
    private Instant returnedAt;
    @Column(name = "comparison_viewed_at")
    private Instant comparisonViewedAt;

    protected Report() { }

    Report(UUID owner, ReportCadence cadence, ReportPeriod period) {
        this.owner = owner;
        type = cadence.name();
        start = period.start();
        end = period.end();
        timezone = period.timezone();
    }

    UUID id() { return id; }
    ReportCadence cadence() { return ReportCadence.valueOf(type); }
    ReportPeriod period() { return new ReportPeriod(start, end, timezone); }

    boolean mayShow(boolean insightsAllowed) {
        return schemaVersion != null && schemaVersion == SCHEMA_VERSION && (!includesConversations || insightsAllowed);
    }

    boolean active(Instant now) {
        return status == PROCESSING && processingStarted.plus(LEASE).isAfter(now);
    }

    boolean holds(UUID claim, Instant now) {
        return active(now) && claim.equals(token);
    }

    boolean canRetry(Instant now) {
        return status == STALE || status == INSUFFICIENT_DATA
                || (attempts < ATTEMPT_LIMIT && ((status == PROCESSING && !active(now)) || status == FAILED
                || (status == PARTIAL && retryAt != null)));
    }

    boolean canStart(boolean retry, Instant now) {
        return status == PENDING || status == INSUFFICIENT_DATA || (retry && canRetry(now));
    }

    Instant retryAt() { return retryAt; }

    UUID claim(boolean withInsights, Instant now) {
        if (status == STALE || status == INSUFFICIENT_DATA) attempts = 0;
        attempts++;
        status = PROCESSING;
        includesConversations = withInsights;
        processingStarted = now;
        token = UUID.randomUUID();
        retryAt = null;
        return token;
    }

    void save(ReportAggregation.Sources source, ReportNarrative result, String outcome, String modelName, Instant now,
            ObjectMapper json) {
        title = "Your " + cadence().label() + " reflection";
        generatedAt = now;
        fingerprint = source.fingerprint();
        sourceConversations = json.writeValueAsString(source.conversations());
        statistics = json.writeValueAsString(source.snapshot());
        narrative = result == null ? null : json.writeValueAsString(result.details());
        summary = result == null ? null : result.overview();
        model = modelName;
        promptVersion = modelName == null ? null : cadence().promptVersion();
        status = result == null ? PARTIAL : COMPLETED;
        reason = outcome;
        retryAt = (result == null && modelName != null)
                ? now.plusSeconds("PROVIDER_RATE_LIMIT".equals(outcome) ? 120 : 5) : null;
        clearLease();
    }

    void fail(String failure, Instant now) {
        reason = failure;
        status = readable() ? PARTIAL : FAILED;
        retryAt = now.plusSeconds(5);
        clearLease();
    }

    void stale() {
        status = STALE;
        statistics = "{}";
        narrative = null;
        summary = null;
        title = null;
        fingerprint = null;
        sourceConversations = "[]";
        reason = null;
        retryAt = null;
        clearLease();
    }

    private void clearLease() {
        processingStarted = null;
        token = null;
    }

    boolean readable() {
        return status == COMPLETED || status == PARTIAL || (status == PROCESSING && generatedAt != null && !statistics.equals("{}"));
    }

    boolean record(ReportView.Status expected) { return status == expected; }

    boolean wasOpened() { return openedAt != null; }
    boolean hasNarrative() { return narrative != null; }

    String mark(ReportEvents.Event event, Instant now) {
        if (event == ReportEvents.Event.OPENED) {
            if (openedAt == null) {
                openedAt = now;
                return cadence().event("opened");
            }
            if (returnedAt == null && !now.isBefore(openedAt.plus(Duration.ofMinutes(30)))) {
                returnedAt = now;
                return cadence().event("returned_to");
            }
        } else if (event == ReportEvents.Event.ENGAGED && engagedAt == null) {
            if (openedAt == null) openedAt = now;
            engagedAt = now;
            return cadence().event("engaged");
        } else if (event == ReportEvents.Event.COMPARISON_VIEWED && comparisonViewedAt == null) {
            comparisonViewedAt = now;
            return cadence().event("comparison_viewed");
        }
        return null;
    }

    ReportView view(Instant now, boolean detail, ObjectMapper json, ReportFeedback.Request feedback) {
        var effective = status == PROCESSING && !active(now) ? (readable() ? PARTIAL : FAILED) : status;
        String displayedReason = effective != status ? "INTERRUPTED" : reason;
        boolean show = detail && readable();
        return new ReportView(id, period(), effective, displayedReason, generatedAt, canRetry(now), retryAt,
                show ? json.readValue(statistics, ReportSnapshot.class) : null,
                show && narrative != null ? new ReportNarrative(summary, json.readValue(narrative, ReportNarrative.Details.class)) : null,
                show ? feedback : null);
    }

    ReportView hidden() {
        return new ReportView(id, period(), STALE, "PERMISSION_CHANGED", generatedAt, true, null, null, null, null);
    }
}
