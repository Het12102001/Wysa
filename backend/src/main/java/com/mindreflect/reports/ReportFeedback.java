package com.mindreflect.reports;

import java.util.UUID;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;

@Entity
@Table(name = "report_feedback")
class ReportFeedback {
    enum Reason {
        RELEVANT, NOTICED_PATTERN, USEFUL_SUGGESTIONS, TOO_GENERIC, DID_NOT_REFLECT_EXPERIENCE, UNCOMFORTABLE, OTHER
    }

    record Request(@NotNull Boolean helpful, Reason reason) { }

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "report_id", nullable = false, updatable = false)
    private UUID reportId;
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID ownerId;
    @Column(name = "helpfulness_rating", nullable = false)
    private short rating;
    @Column(name = "feedback", columnDefinition = "text")
    private String reason;

    protected ReportFeedback() { }

    ReportFeedback(UUID owner, UUID report) {
        reportId = report;
        ownerId = owner;
    }

    void update(Request request) {
        rating = (short) (request.helpful() ? 5 : 1);
        reason = request.reason() == null ? null : request.reason().name();
    }

    Request view() { return new Request(rating == 5, reason == null ? null : Reason.valueOf(reason)); }
}
