package com.mindreflect.insights;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mindreflect.insights.InsightContent.EvidenceQuality;
import com.mindreflect.insights.InsightContent.Signal;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Entity
@Table(name = "chat_insights")
class ChatInsight {
    private static final String EMPTY_ARRAY = "[]";
    private static final TypeReference<List<Signal>> SIGNALS = new TypeReference<>() {};
    private static final TypeReference<List<String>> TEXTS = new TypeReference<>() {};

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Column(name = "source_message_id", nullable = false, updatable = false)
    private UUID sourceMessageId;

    @JdbcTypeCode(SqlTypes.JSON)
    private String emotions = EMPTY_ARRAY;
    @JdbcTypeCode(SqlTypes.JSON)
    private String themes = EMPTY_ARRAY;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "positive_moments")
    private String positiveMoments = EMPTY_ARRAY;
    @JdbcTypeCode(SqlTypes.JSON)
    private String challenges = EMPTY_ARRAY;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "coping_strategies")
    private String copingStrategies = EMPTY_ARRAY;
    @JdbcTypeCode(SqlTypes.JSON)
    private String goals = EMPTY_ARRAY;

    @Column(columnDefinition = "text")
    private String summary;

    @Column(name = "model_version", length = 100)
    private String model;
    @Column(name = "prompt_version", length = 30)
    private String promptVersion;

    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "source_at")
    private Instant sourceAt;
    @Column(name = "schema_version")
    private Short schemaVersion;
    @Column(name = "input_complete")
    private Boolean inputComplete;

    @Enumerated(EnumType.STRING)
    @Column(name = "analysis_state", length = 16)
    private AnalysisView.Status state;
    @Enumerated(EnumType.STRING)
    @Column(name = "evidence_quality", length = 12)
    private EvidenceQuality evidenceQuality;

    @Column(name = "lease_id")
    private UUID lease;
    @Column(name = "lease_until")
    private Instant leaseUntil;
    @Column(name = "failure_code", length = 32)
    private String failureCode;

    protected ChatInsight() {
    }

    ChatInsight(UUID conversationId, UUID sourceMessageId) {
        this.conversationId = conversationId;
        this.sourceMessageId = sourceMessageId;
    }

    void claim(AnalysisInput.Prepared prepared, String model, UUID lease, Instant now, Instant expires) {
        this.lease = lease;
        this.leaseUntil = expires;
        this.model = model;
        this.sourceAt = prepared.sourceAt();
        this.inputComplete = prepared.complete();
        this.createdAt = now;
        this.promptVersion = AnalysisInput.PROMPT_VERSION;
        this.schemaVersion = AnalysisInput.SCHEMA_VERSION;
        this.state = AnalysisView.Status.PROCESSING;
        this.failureCode = null;
        clearContent();
    }

    private void clearContent() {
        emotions = EMPTY_ARRAY;
        themes = EMPTY_ARRAY;
        positiveMoments = EMPTY_ARRAY;
        challenges = EMPTY_ARRAY;
        copingStrategies = EMPTY_ARRAY;
        goals = EMPTY_ARRAY;
        summary = null;
        evidenceQuality = null;
    }

    boolean isCurrentVersion(String model) {
        return schemaVersion != null && schemaVersion == AnalysisInput.SCHEMA_VERSION
                && AnalysisInput.PROMPT_VERSION.equals(promptVersion) && model.equals(this.model);
    }

    boolean active(Instant now) {
        return state == AnalysisView.Status.PROCESSING && leaseUntil.isAfter(now);
    }

    boolean holds(UUID leaseId, Instant now) {
        return active(now) && leaseId.equals(lease);
    }

    void complete(InsightContent content, Instant now, ObjectMapper json) {
        emotions = json.writeValueAsString(content.emotionalSignals());
        themes = json.writeValueAsString(content.themes());
        positiveMoments = json.writeValueAsString(content.positiveMoments());
        challenges = json.writeValueAsString(content.challenges());
        copingStrategies = json.writeValueAsString(content.copingStrategies());
        goals = json.writeValueAsString(content.goals());
        summary = content.summary();
        evidenceQuality = content.evidenceQuality();
        lease = null;
        leaseUntil = null;
        createdAt = now;
        state = AnalysisView.Status.COMPLETED;
    }

    void fail(String reason, Instant now) {
        lease = null;
        leaseUntil = null;
        createdAt = now;
        failureCode = reason;
        state = AnalysisView.Status.FAILED;
    }

    Instant rateLimitUntil() {
        return state == AnalysisView.Status.FAILED && "PROVIDER_RATE_LIMIT".equals(failureCode)
                ? createdAt.plusSeconds(120) : Instant.EPOCH;
    }

    AnalysisView view(Instant now, ObjectMapper json) {
        if (state == AnalysisView.Status.PROCESSING && !active(now)) {
            return AnalysisView.status(conversationId, AnalysisView.Status.FAILED, "INTERRUPTED");
        }
        var content = state == AnalysisView.Status.COMPLETED
                ? new InsightContent(schemaVersion, json.readValue(emotions, SIGNALS), json.readValue(themes, TEXTS),
                        json.readValue(positiveMoments, TEXTS), json.readValue(challenges, TEXTS),
                        json.readValue(copingStrategies, TEXTS), json.readValue(goals, TEXTS), summary, evidenceQuality)
                : null;
        return new AnalysisView(conversationId, state, failureCode, inputComplete, sourceAt,
                content == null ? null : createdAt, model, promptVersion, content);
    }
}
