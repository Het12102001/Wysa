package com.mindreflect.notifications;

import com.mindreflect.analytics.OperationalAnalytics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.stereotype.Component;

@Component
final class NotificationEvents {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationEvents.class);
    private final OperationalAnalytics analytics;

    NotificationEvents(OperationalAnalytics analytics) { this.analytics = analytics; }

    void record(String event, Object cadence, String channel, String outcome) {
        analytics.notification(event, cadence, channel, outcome);
        Runnable write = () -> LOG.info("product_event=notification_{} cadence={} channel={} outcome={}", event, cadence, channel, outcome);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { write.run(); }
            });
        } else {
            write.run();
        }
    }

    void heartbeat(boolean healthy) { analytics.heartbeat("NOTIFICATIONS", healthy); }
}
