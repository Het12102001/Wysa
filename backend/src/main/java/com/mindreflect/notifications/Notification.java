package com.mindreflect.notifications;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.mindreflect.reports.ReportDeliveryAccess.Cadence;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "notifications")
class Notification {
    @Id UUID id;
    @Column(name = "user_id", nullable = false) UUID owner;
    @Column(nullable = false) String type;
    @Column(nullable = false) String title;
    @Column(nullable = false) String message;
    @Column(name = "period_start") LocalDate start;
    @Column(name = "period_end") LocalDate end;
    @Column(name = "created_at", nullable = false) Instant created;
    @Column(name = "read_at") Instant readAt;
    @Column(name = "in_app", nullable = false) boolean inApp;
    @Column(name = "email_group_id") UUID emailGroup;
    @Column(name = "email_state", nullable = false) String emailState;
    @Column(name = "email_attempts", nullable = false) short emailAttempts;
    @Column(name = "email_uncertain", nullable = false) boolean emailUncertain;
    @Column(name = "clicked_at") Instant clickedAt;
    @Column(name = "email_clicked_at") Instant emailClickedAt;

    protected Notification() { }

    Cadence cadence() { return type.equals("WEEKLY_REPORT_AVAILABLE") ? Cadence.WEEKLY : Cadence.MONTHLY; }

    static String title(Cadence cadence) {
        return cadence == Cadence.WEEKLY ? "Your weekly reflection is available" : "Your monthly reflection is available";
    }

    static String message(Cadence cadence) {
        return cadence == Cadence.WEEKLY ? "Take a moment to reflect on your past week whenever you’re ready."
                : "Explore the moments, routines, and experiences you recorded last month.";
    }

    @Override public String toString() { return "Notification[redacted]"; }
}
