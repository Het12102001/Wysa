package com.mindreflect.reports;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class WeeklyReportEvents {
    private static final Logger LOG = LoggerFactory.getLogger(WeeklyReportEvents.class);
    enum Event { OPENED, ENGAGED }

    private WeeklyReportEvents() { }

    static void log(String event, String outcome) {
        if (event != null) LOG.info("product_event={} outcome={}", event, outcome);
    }
}
