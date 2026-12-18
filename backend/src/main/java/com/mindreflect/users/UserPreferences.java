package com.mindreflect.users;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import org.hibernate.annotations.Generated;

import static org.hibernate.generator.EventType.INSERT;
import static org.hibernate.generator.EventType.UPDATE;

@Entity
@Table(name = "user_preferences")
public class UserPreferences {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true, updatable = false)
    private User user;

    @Generated(event = INSERT)
    @Column(nullable = false, length = 64)
    private String timezone;

    @Generated(event = INSERT)
    @Column(name = "weekly_report_enabled", nullable = false)
    private boolean weeklyReportEnabled;

    @Generated(event = INSERT)
    @Column(name = "monthly_report_enabled", nullable = false)
    private boolean monthlyReportEnabled;

    @Generated(event = INSERT)
    @Column(name = "notifications_enabled", nullable = false)
    private boolean notificationsEnabled;

    @Generated(event = INSERT)
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Generated(event = {INSERT, UPDATE})
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserPreferences() {
    }

    public UserPreferences(User user) {
        this.user = user;
    }

    public String getTimezone() {
        return timezone;
    }

    public boolean isWeeklyReportEnabled() {
        return weeklyReportEnabled;
    }

    public boolean isMonthlyReportEnabled() {
        return monthlyReportEnabled;
    }

    public boolean isNotificationsEnabled() {
        return notificationsEnabled;
    }

    public void update(String timezone, boolean weeklyReportEnabled, boolean monthlyReportEnabled,
            boolean notificationsEnabled) {
        this.timezone = timezone;
        this.weeklyReportEnabled = weeklyReportEnabled;
        this.monthlyReportEnabled = monthlyReportEnabled;
        this.notificationsEnabled = notificationsEnabled;
    }
}
