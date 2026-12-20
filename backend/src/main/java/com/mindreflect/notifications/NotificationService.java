package com.mindreflect.notifications;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mindreflect.consent.ConsentService;
import com.mindreflect.analytics.ProductAnalytics;
import com.mindreflect.reports.ReportDeliveryAccess;
import com.mindreflect.reports.ReportDeliveryAccess.Cadence;
import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;
import com.mindreflect.web.ApiRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class NotificationService {
    static final Duration RETENTION = Duration.ofDays(90);
    private static final Duration ATTRIBUTION = Duration.ofDays(7);
    private final NotificationRepository notifications;
    private final UserRepository users;
    private final ConsentService consent;
    private final ReportDeliveryAccess reports;
    private final NotificationEmailProvider email;
    private final Clock clock;
    private final NotificationEvents events;
    private final ProductAnalytics analytics;

    NotificationService(NotificationRepository notifications, UserRepository users, ConsentService consent,
            ReportDeliveryAccess reports, NotificationEmailProvider email, Clock clock, NotificationEvents events,
            ProductAnalytics analytics) {
        this.notifications = notifications;
        this.users = users;
        this.consent = consent;
        this.reports = reports;
        this.email = email;
        this.clock = clock;
        this.events = events;
        this.analytics = analytics;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page list(UUID owner, int page, int size) {
        requirePrivacy(owner);
        if (page < 0 || size < 1 || size > 30) {
            throw new ApiRequestException(400, "INVALID_PAGINATION", "Choose a valid notification page.");
        }
        var available = visible(owner);
        int start = (int) Math.min((long) page * size, available.size());
        int end = Math.min(start + size, available.size());
        return new Page(available.subList(start, end).stream().map(NotificationService::view).toList(),
                page, end < available.size(), unread(available));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    long unreadCount(UUID owner) {
        requirePrivacy(owner);
        return unread(visible(owner));
    }

    @Transactional
    void markRead(UUID owner, UUID id) {
        lock(owner);
        var row = owned(owner, id);
        if (!row.inApp || !reports.resolve(owner, row.cadence(), row.start).eligible()) throw notFound();
        read(row, clock.instant());
    }

    @Transactional
    void markAllRead(UUID owner) {
        lock(owner);
        Instant now = clock.instant();
        visible(owner).stream().filter(row -> row.readAt == null).forEach(row -> read(row, now));
    }

    @Transactional
    Destination open(UUID owner, UUID id, Channel channel) {
        lock(owner);
        var row = owned(owner, id);
        requireChannel(row, channel);
        var report = reports.resolve(owner, row.cadence(), row.start);
        if (!report.available()) {
            throw new ApiRequestException(409, "NOTIFICATION_REPORT_UNAVAILABLE", "This reflection is no longer available.");
        }
        Instant now = clock.instant();
        if (notifications.click(owner, id, now, channel == Channel.EMAIL)) {
            if (channel == Channel.IN_APP) analytics.actionOncePerDay(owner, ProductAnalytics.Feature.NOTIFICATIONS);
            events.record("action_clicked", row.cadence(), channel.name(), "OPENED_DESTINATION");
        }
        if (row.inApp) read(row, now);
        return new Destination(row.cadence(), row.start, report.reportId());
    }

    @Transactional
    void attributed(UUID owner, UUID id, UUID report, Channel channel) {
        lock(owner);
        var row = owned(owner, id);
        requireChannel(row, channel);
        Instant clicked = channel == Channel.EMAIL ? row.emailClickedAt : row.clickedAt;
        if (clicked != null && clicked.plus(ATTRIBUTION).isAfter(clock.instant())
                && reports.readable(owner, row.cadence(), row.start, report)
                && notifications.attribute(owner, id, clock.instant(), channel.name())) {
            events.record("report_opened", row.cadence(), channel.name(), "ATTRIBUTED");
        }
    }

    @Transactional(readOnly = true)
    NotificationPreferences getPreferences(UUID owner) {
        requirePrivacy(owner);
        return NotificationPreferences.view(settings(owner), email.configured());
    }

    @Transactional
    NotificationPreferences updatePreferences(UUID owner, NotificationPreferences.Change request) {
        lock(owner);
        if (List.of(request.deliveryTime(), request.quietStart(), request.quietEnd()).stream()
                .anyMatch(time -> time.getSecond() != 0 || time.getNano() != 0)) {
            throw new ApiRequestException(Map.of("deliveryTime", "Use local times with hour and minute precision."));
        }
        var prior = settings(owner);
        if (request.email() && !prior.email() && (!prior.emailVerified() || !email.configured())) {
            throw new ApiRequestException(409, "NOTIFICATION_EMAIL_UNAVAILABLE", "Email reminders require a verified address and enabled delivery.");
        }
        notifications.updateSettings(owner, request, request.email());
        var current = settings(owner);
        if (!current.equals(prior)) {
            events.record("preference_updated", "ALL", "PREFERENCES", "SAVED");
            if (prior.email() != current.email()) {
                events.record(current.email() ? "email_opt_in" : "email_opt_out", "ALL", "EMAIL", "SAVED");
            }
            if (prior.inApp() && !current.inApp()) {
                events.record("channel_opt_out", "ALL", "IN_APP", "SAVED");
            }
        }
        return NotificationPreferences.view(current, email.configured());
    }

    private NotificationSchedule.Settings settings(UUID owner) {
        return notifications.settings(owner).orElseThrow(ApiRequestException::authenticationRequired);
    }

    private Notification owned(UUID owner, UUID id) {
        return notifications.owned(owner, id, clock.instant().minus(RETENTION)).orElseThrow(NotificationService::notFound);
    }

    private void requireChannel(Notification row, Channel channel) {
        boolean allowed = channel == Channel.IN_APP ? row.inApp : row.emailGroup != null
                && notifications.owned(row.owner, row.emailGroup, clock.instant().minus(RETENTION))
                    .filter(group -> group.emailState.equals("ACCEPTED") || group.emailUncertain).isPresent();
        if (!allowed) throw notFound();
    }

    private List<Notification> visible(UUID owner) {
        return notifications.recent(owner, clock.instant().minus(RETENTION)).stream()
                .filter(row -> reports.resolve(owner, row.cadence(), row.start).eligible()).toList();
    }

    private void read(Notification row, Instant now) {
        if (notifications.markRead(row.owner, row.id, now).isPresent()) {
            analytics.actionOncePerDay(row.owner, ProductAnalytics.Feature.NOTIFICATIONS);
            events.record("read", row.cadence(), "IN_APP", "READ");
        }
    }

    private static long unread(List<Notification> rows) {
        return rows.stream().filter(row -> row.readAt == null).count();
    }

    private void requirePrivacy(UUID owner) {
        if (!consent.hasCurrentPrivacyAcknowledgement(owner)) {
            throw new ApiRequestException(403, "NOTIFICATION_PRIVACY_REQUIRED", "Acknowledge the current privacy notice first.");
        }
    }

    private void lock(UUID owner) {
        users.lockById(owner).filter(User::isActive).orElseThrow(ApiRequestException::authenticationRequired);
        requirePrivacy(owner);
    }

    private static ApiRequestException notFound() {
        return new ApiRequestException(404, "NOTIFICATION_NOT_FOUND", "Notification not found.");
    }

    private static View view(Notification row) {
        return new View(row.id, row.cadence(), row.start, row.end, row.title, row.message, row.created, row.readAt);
    }

    enum Channel { IN_APP, EMAIL }
    record Page(List<View> items, int page, boolean hasNext, long unreadCount) { }
    record View(UUID id, Cadence cadence, LocalDate periodStart, LocalDate periodEnd, String title,
                String message, Instant createdAt, Instant readAt) { }
    record Destination(Cadence cadence, LocalDate periodStart, UUID reportId) { }
}
