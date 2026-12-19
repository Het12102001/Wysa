package com.mindreflect.notifications;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

final class NotificationEvents {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationEvents.class);

    static void record(String event, Object cadence, String channel, String outcome) {
        Runnable write = () -> LOG.info("product_event=notification_{} cadence={} channel={} outcome={}", event, cadence, channel, outcome);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { write.run(); }
            });
        } else {
            write.run();
        }
    }

    private NotificationEvents() { }
}
