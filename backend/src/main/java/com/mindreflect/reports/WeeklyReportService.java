package com.mindreflect.reports;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import com.mindreflect.chat.ChatProperties;
import com.mindreflect.reports.WeeklyReportStore.Job;
import com.mindreflect.reports.WeeklyReportStore.Submission;
import com.mindreflect.web.ApiRequestException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class WeeklyReportService {
    private static final Logger LOG = LoggerFactory.getLogger(WeeklyReportService.class);
    private final WeeklyReportStore store;
    private final WeeklyReportCapacity capacity;
    private final WeeklyNarrativeService narrative;
    private final ChatProperties chat;

    WeeklyReportService(WeeklyReportStore store, WeeklyReportCapacity capacity, WeeklyNarrativeService narrative, ChatProperties chat) {
        this.store = store;
        this.capacity = capacity;
        this.narrative = narrative;
        this.chat = chat;
    }

    WeeklyReportView generate(UUID owner, LocalDate start) { return submit(store.generate(owner, start)); }
    WeeklyReportView retry(UUID owner, UUID id) { return submit(store.retry(owner, id)); }

    private WeeklyReportView submit(Submission submission) {
        if (submission.job() == null) return submission.view();
        try {
            capacity.submit(() -> process(submission.job()));
            WeeklyReportEvents.log("weekly_report_generation_requested", "ACCEPTED");
            return submission.view();
        } catch (RejectedExecutionException busy) {
            store.fail(submission.job(), "BUSY");
            WeeklyReportEvents.log("weekly_report_generation_failed", "BUSY");
            throw new ApiRequestException(429, "WEEKLY_BUSY", "Weekly reflections are busy. Try again shortly.", 5);
        }
    }

    private void process(Job job) {
        try {
            var prepared = store.prepare(job);
            if (prepared == null || !prepared.eligible()) {
                store.discard(job);
                WeeklyReportEvents.log("weekly_report_generation_failed", "STALE");
                return;
            }
            var snapshot = prepared.snapshot();
            WeeklyNarrative result = null;
            String reason = snapshot.coverage().includesConversationActivity() ? "NO_SCOPED_INSIGHTS" : "MOOD_ONLY";
            String model = null;
            if (snapshot.coverage().qualitativeAvailable()) {
                if (!store.mayDispatch(job, prepared)) {
                    store.discard(job);
                    WeeklyReportEvents.log("weekly_report_generation_failed", "STALE");
                    return;
                }
                model = chat.model().length() > 100 ? "unavailable" : chat.model();
                try {
                    if (chat.model().length() > 100) throw new WeeklyNarrativeService.InvalidNarrative();
                    result = narrative.generate(snapshot.evidence());
                    reason = null;
                } catch (WeeklyNarrativeService.InvalidNarrative invalid) {
                    reason = "INVALID_PROVIDER_OUTPUT";
                } catch (ApiRequestException provider) {
                    reason = switch (provider.error().code()) {
                        case "AI_SERVICE_TIMEOUT" -> "PROVIDER_TIMEOUT";
                        case "AI_RATE_LIMITED" -> "PROVIDER_RATE_LIMIT";
                        case "INVALID_AI_RESPONSE" -> "INVALID_PROVIDER_OUTPUT";
                        default -> "PROVIDER_UNAVAILABLE";
                    };
                }
            }
            boolean saved = store.finish(job, prepared, result, reason, model);
            WeeklyReportEvents.log(saved ? "weekly_report_generation_completed" : "weekly_report_generation_failed",
                    !saved ? "STALE" : result == null ? "PARTIAL" : "PERSONALIZED");
        } catch (RuntimeException failure) {
            LOG.warn("weekly_report_worker_failure type={}", failure.getClass().getSimpleName());
            WeeklyReportEvents.log("weekly_report_generation_failed", "PERSISTENCE_ERROR");
            try { store.fail(job, "PERSISTENCE_ERROR"); }
            catch (RuntimeException unavailable) { LOG.warn("weekly_report_lease_recovery type={}", unavailable.getClass().getSimpleName()); }
        }
    }
}
