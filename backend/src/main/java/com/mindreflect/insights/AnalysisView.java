package com.mindreflect.insights;

import java.time.Instant;
import java.util.UUID;

public record AnalysisView(UUID conversationId, Status status, String reason, Boolean inputComplete, Instant sourceAt,
        Instant analyzedAt, String model, String promptVersion, InsightContent insight) {

    public enum Status { READY, PROCESSING, COMPLETED, SKIPPED, FAILED }

    static AnalysisView status(UUID conversation, Status status, String reason) {
        return new AnalysisView(conversation, status, reason, null, null, null, null, null, null);
    }
}
