package com.mindreflect.notifications;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "app.notifications.scheduler-enabled", havingValue = "true", matchIfMissing = true)
class NotificationScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationScheduler.class);
    private final NotificationRepository rows;
    private final NotificationDelivery delivery;
    private final NotificationEmailProvider email;
    private final Clock clock;

    NotificationScheduler(NotificationRepository rows, NotificationDelivery delivery,
            NotificationEmailProvider email, Clock clock) {
        this.rows = rows;
        this.delivery = delivery;
        this.email = email;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.notifications.scan-interval}", initialDelayString = "${app.notifications.scan-interval}")
    void scan() {
        boolean healthy = true;
        for (var owner : rows.dueOwners(clock.instant(), 100)) {
            try {
                delivery.process(owner);
            } catch (RuntimeException failure) {
                healthy = false;
                LOG.warn("report_reminder_processing_error type={}", failure.getClass().getSimpleName());
            }
        }
        for (var candidate : rows.dueEmail(clock.instant(), 8)) {
            try {
                var job = delivery.claim(candidate);
                if (job == null) continue;
                if (!delivery.ready(job)) {
                    delivery.cancel(job);
                    continue;
                }
                delivery.emailAttempted(job);
                delivery.finish(job, email.send(job.message()));
            } catch (RuntimeException failure) {
                healthy = false;
                LOG.warn("report_email_processing_error type={}", failure.getClass().getSimpleName());
            }
        }
        delivery.heartbeat(healthy);
    }

    @Scheduled(fixedDelayString = "PT15M", initialDelayString = "PT15M")
    void purgeExpired() { rows.purge(clock.instant().minus(NotificationService.RETENTION)); }
}
