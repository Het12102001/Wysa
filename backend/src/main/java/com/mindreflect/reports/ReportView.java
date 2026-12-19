package com.mindreflect.reports;

import java.time.Instant;
import java.util.UUID;

record ReportView(UUID id, ReportPeriod period, Status status, String reason, Instant generatedAt,
        boolean retryable, Instant retryAt, ReportSnapshot statistics, ReportNarrative reflection, ReportFeedback.Request feedback) {
    enum Status { NOT_GENERATED, PROCESSING, COMPLETED, PARTIAL, INSUFFICIENT_DATA, FAILED, STALE, PENDING, CONSENT_REQUIRED }

    static ReportView available(ReportPeriod period, Status status) {
        return new ReportView(null, period, status, null, null, false, null, null, null, null);
    }

    @Override public String toString() { return "ReportView[redacted]"; }
}
