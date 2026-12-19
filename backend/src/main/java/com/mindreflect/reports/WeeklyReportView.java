package com.mindreflect.reports;

import java.time.Instant;
import java.util.UUID;

record WeeklyReportView(UUID id, ReportPeriod period, Status status, String reason, Instant generatedAt,
        boolean retryable, Instant retryAt, WeeklySnapshot statistics, WeeklyNarrative reflection, WeeklyFeedback.Request feedback) {
    enum Status { NOT_GENERATED, PROCESSING, COMPLETED, PARTIAL, INSUFFICIENT_DATA, FAILED, STALE, PENDING, CONSENT_REQUIRED }

    static WeeklyReportView available(ReportPeriod period, Status status) {
        return new WeeklyReportView(null, period, status, null, null, false, null, null, null, null);
    }

    @Override public String toString() { return "WeeklyReportView[redacted]"; }
}
