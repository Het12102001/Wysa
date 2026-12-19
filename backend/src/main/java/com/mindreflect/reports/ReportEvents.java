package com.mindreflect.reports;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class ReportEvents {
    private static final Logger LOG = LoggerFactory.getLogger(ReportEvents.class);
    enum Event { OPENED, ENGAGED, COMPARISON_VIEWED }

    private ReportEvents() { }

    static void log(String event, String outcome) {
        if (event != null) LOG.info("product_event={} outcome={}", event, outcome);
    }
}
