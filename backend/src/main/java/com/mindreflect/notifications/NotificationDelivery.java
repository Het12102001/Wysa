package com.mindreflect.notifications;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mindreflect.consent.ConsentService;
import com.mindreflect.analytics.ProductAnalytics;
import com.mindreflect.notifications.NotificationEmailProvider.Message;
import com.mindreflect.notifications.NotificationEmailProvider.Outcome;
import com.mindreflect.notifications.NotificationSchedule.Period;
import com.mindreflect.notifications.NotificationSchedule.Settings;
import com.mindreflect.reports.ReportDeliveryAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class NotificationDelivery {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final int MAX_ATTEMPTS = 3;
    private final NotificationRepository rows;
    private final ConsentService consent;
    private final ReportDeliveryAccess reports;
    private final NotificationEmailProvider email;
    private final Clock clock;
    private final NotificationEvents events;
    private final ProductAnalytics analytics;

    NotificationDelivery(NotificationRepository rows, ConsentService consent,
            ReportDeliveryAccess reports, NotificationEmailProvider email, Clock clock, NotificationEvents events,
            ProductAnalytics analytics) {
        this.rows = rows;
        this.consent = consent;
        this.reports = reports;
        this.email = email;
        this.clock = clock;
        this.events = events;
        this.analytics = analytics;
    }

    @Transactional
    void process(UUID owner) {
        Instant now = clock.instant();
        if (!rows.tryLock(owner) || !rows.due(owner, now)) return;
        var settings = rows.settings(owner).orElse(null);
        if (settings == null || (!settings.inApp() && !settings.email())) return;
        var plan = NotificationSchedule.plan(settings, now);
        if (plan.next() != null) rows.next(owner, plan.next());
        if (plan.due().isEmpty() || !consent.hasCurrentPrivacyAcknowledgement(owner)) return;

        boolean emailEnabled = settings.email() && settings.emailVerified() && email.configured()
                && email.accepts(rows.address(owner));
        var periods = plan.due().stream().filter(period -> eligible(owner, period)).toList();
        if (periods.isEmpty()) return;
        if (settings.email() && !emailEnabled) {
            for (var period : periods) events.record("suppressed", period.cadence(), "EMAIL", "UNAVAILABLE");
        }
        if (!settings.inApp() && !emailEnabled) return;
        UUID group = emailEnabled ? UUID.randomUUID() : null;
        for (int index = 0; index < periods.size(); index++) {
            var period = periods.get(index);
            if (settings.inApp()) events.record("eligible", period.cadence(), "IN_APP", "ELIGIBLE");
            if (emailEnabled) events.record("eligible", period.cadence(), "EMAIL", "ELIGIBLE");
            boolean leader = emailEnabled && index == 0;
            UUID id = leader ? group : UUID.randomUUID();
            if (rows.insert(owner, id, period, now, settings.inApp(), group, leader)) {
                events.record("created", period.cadence(), "ALL", "AVAILABLE");
                if (settings.inApp()) events.record("available", period.cadence(), "IN_APP", "PUBLISHED");
            }
        }
    }

    private boolean eligible(UUID owner, Period period) {
        if (rows.exists(owner, period)) return false;
        var report = reports.resolve(owner, period.cadence(), period.start());
        if (report.available()) analytics.report(owner, period.cadence().name(), period.start(), ProductAnalytics.Stage.ELIGIBLE);
        if (!report.available() || report.opened()) {
            events.record("suppressed", period.cadence(), "ALL", report.opened() ? "ALREADY_OPENED" : "UNAVAILABLE");
            return false;
        }
        events.record("eligible", period.cadence(), "ALL", "ELIGIBLE");
        return true;
    }

    @Transactional
    Job claim(NotificationRepository.EmailCandidate candidate) {
        Instant now = clock.instant();
        UUID id = candidate.id();
        UUID owner = candidate.owner();
        if (!rows.tryLock(owner) || !rows.emailDue(id, now)) return null;
        var leader = rows.owned(owner, id, now.minus(NotificationService.RETENTION)).orElse(null);
        if (leader == null) return null;
        var settings = rows.settings(owner).orElse(null);
        var members = rows.emailMembers(owner, id);
        String cadence = members.size() > 1 ? "BOTH" : leader.cadence().name();
        boolean uncertain = leader.emailUncertain || leader.emailState.equals("PROCESSING");
        if (!canEmail(owner, settings, members) || !now.isBefore(leader.created.plus(NotificationSchedule.CATCH_UP))) {
            suppress(id, cadence, uncertain);
            return null;
        }
        var allowed = nextEmailTime(now, settings, members);
        if (!allowed.equals(now)) {
            if (allowed.isBefore(leader.created.plus(NotificationSchedule.CATCH_UP))) {
                rows.updateEmail(id, "RETRYABLE", allowed, uncertain);
            } else {
                suppress(id, cadence, uncertain);
            }
            return null;
        }
        if (leader.emailAttempts >= MAX_ATTEMPTS) {
            rows.updateEmail(id, uncertain ? "UNCERTAIN" : "FAILED", null, uncertain);
            events.record("email_failed", cadence, "EMAIL", uncertain ? "UNCERTAIN" : "ATTEMPTS_EXHAUSTED");
            return null;
        }
        var token = rows.claimEmail(id, now.plus(LEASE), uncertain);
        var items = members.stream().map(row -> new NotificationEmailProvider.Item(row.id, row.cadence())).toList();
        return new Job(owner, id, token, cadence, leader.emailAttempts + 1, leader.created, uncertain,
                new Message(id, rows.address(owner), items));
    }

    @Transactional(readOnly = true)
    boolean ready(Job job) {
        var settings = rows.settings(job.owner()).orElse(null);
        var members = rows.emailMembers(job.owner(), job.id());
        Instant now = clock.instant();
        return rows.holdsEmail(job.id(), job.token(), now) && now.isBefore(job.created().plus(NotificationSchedule.CATCH_UP))
                && canEmail(job.owner(), settings, members)
                && rows.address(job.owner()).equals(job.message().recipient())
                && nextEmailTime(now, settings, members).equals(now);
    }

    @Transactional
    void finish(Job job, Outcome outcome) {
        Instant now = clock.instant();
        boolean uncertain = job.uncertain() || outcome == Outcome.UNCERTAIN;
        boolean retryable = outcome == Outcome.UNCERTAIN || outcome == Outcome.RETRYABLE;
        Instant next = now.plus(Duration.ofMinutes(job.attempt() == 1 ? 2 : 10));
        boolean retry = retryable && job.attempt() < MAX_ATTEMPTS
                && next.isBefore(job.created().plus(NotificationSchedule.CATCH_UP));
        String state = outcome == Outcome.ACCEPTED ? "ACCEPTED" : retry ? "RETRYABLE" : uncertain ? "UNCERTAIN" : "FAILED";
        if (rows.finishEmail(job.id(), job.token(), state, retry ? next : null, uncertain)) {
            events.record(outcome == Outcome.ACCEPTED ? "email_accepted" : "email_failed",
                    job.cadence(), "EMAIL", outcome == Outcome.UNCERTAIN && retry ? "UNCERTAIN_RETRY" : state);
        }
    }

    @Transactional
    void cancel(Job job) {
        Instant now = clock.instant();
        var settings = rows.settings(job.owner()).orElse(null);
        var members = rows.emailMembers(job.owner(), job.id());
        boolean eligible = canEmail(job.owner(), settings, members);
        Instant next = eligible ? nextEmailTime(now, settings, members) : now;
        boolean defer = next.isAfter(now) && next.isBefore(job.created().plus(NotificationSchedule.CATCH_UP))
                && job.attempt() < MAX_ATTEMPTS;
        String state = defer ? "RETRYABLE" : job.uncertain() ? "UNCERTAIN" : "SUPPRESSED";
        if (rows.finishEmail(job.id(), job.token(), state, defer ? next : null, job.uncertain())) {
            events.record("suppressed", job.cadence(), "EMAIL", state);
        }
    }

    private boolean canEmail(UUID owner, Settings settings, List<Notification> members) {
        return settings != null && settings.email() && settings.emailVerified() && email.configured()
                && email.accepts(rows.address(owner)) && consent.hasCurrentPrivacyAcknowledgement(owner)
                && !members.isEmpty() && members.stream().allMatch(row -> {
                    if (!settings.enabled(row.cadence())) return false;
                    var report = reports.resolve(owner, row.cadence(), row.start);
                    return report.available() && !report.opened();
                });
    }

    private Instant nextEmailTime(Instant now, Settings settings, List<Notification> members) {
        Instant permitted = now;
        for (var member : members) {
            Instant due = NotificationSchedule.delivery(member.end.plusDays(1), settings);
            if (due.isAfter(permitted)) permitted = due;
        }
        return NotificationSchedule.outsideQuiet(permitted, settings);
    }

    private void suppress(UUID id, String cadence, boolean uncertain) {
        rows.updateEmail(id, uncertain ? "UNCERTAIN" : "SUPPRESSED", null, uncertain);
        events.record("suppressed", cadence, "EMAIL", uncertain ? "UNCERTAIN" : "INELIGIBLE");
    }

    void emailAttempted(Job job) { events.record("email_attempted", job.cadence(), "EMAIL", "DISPATCHED"); }
    void heartbeat(boolean healthy) { events.heartbeat(healthy); }

    record Job(UUID owner, UUID id, UUID token, String cadence, int attempt, Instant created,
               boolean uncertain, Message message) {
        @Override public String toString() { return "NotificationDeliveryJob[redacted]"; }
    }
}
