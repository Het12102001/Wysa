package com.mindreflect.reports;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import com.mindreflect.chat.ChatProperties;
import com.mindreflect.reports.ReportStore.Job;
import com.mindreflect.reports.ReportStore.Submission;
import com.mindreflect.web.ApiRequestException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class ReportService {
    private static final Logger LOG = LoggerFactory.getLogger(ReportService.class);
    private final ReportStore store;
    private final ReportCapacity capacity;
    private final ReportNarrativeService narrative;
    private final ChatProperties chat;

    ReportService(ReportStore store, ReportCapacity capacity, ReportNarrativeService narrative, ChatProperties chat) {
        this.store = store;
        this.capacity = capacity;
        this.narrative = narrative;
        this.chat = chat;
    }

    ReportView generate(UUID owner, ReportCadence cadence, LocalDate start) { return submit(store.generate(owner, cadence, start)); }
    ReportView retry(UUID owner, ReportCadence cadence, UUID id) { return submit(store.retry(owner, cadence, id)); }

    private ReportView submit(Submission submission) {
        if (submission.job() == null) return submission.view();
        try {
            capacity.submit(() -> process(submission.job()));
            ReportEvents.log(submission.job().cadence().event("generation_requested"), "ACCEPTED");
            return submission.view();
        } catch (RejectedExecutionException busy) {
            store.fail(submission.job(), "BUSY");
            ReportEvents.log(submission.job().cadence().event("generation_failed"), "BUSY");
            throw new ApiRequestException(429, submission.job().cadence().name() + "_BUSY", "Reflections are busy. Try again shortly.", 5);
        }
    }

    private void process(Job job) {
        try {
            var prepared = store.prepare(job);
            if (prepared == null || !prepared.eligible()) {
                store.discard(job);
                ReportEvents.log(job.cadence().event("generation_failed"), "STALE");
                return;
            }
            var snapshot = prepared.snapshot();
            ReportNarrative result = null;
            String reason = snapshot.coverage().includesConversationActivity() ? "NO_SCOPED_INSIGHTS" : "MOOD_ONLY";
            String model = null;
            if (snapshot.coverage().qualitativeAvailable()) {
                if (!store.mayDispatch(job, prepared)) {
                    store.discard(job);
                    ReportEvents.log(job.cadence().event("generation_failed"), "STALE");
                    return;
                }
                model = chat.model().length() > 100 ? "unavailable" : chat.model();
                try {
                    if (chat.model().length() > 100) throw new ReportNarrativeService.InvalidNarrative();
                    result = narrative.generate(job.cadence(), snapshot.evidence());
                    reason = null;
                } catch (ReportNarrativeService.InvalidNarrative invalid) {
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
            boolean statisticsOnly = job.cadence() == ReportCadence.MONTHLY && model == null;
            ReportEvents.log(job.cadence().event(saved ? "generation_completed" : "generation_failed"),
                    !saved ? "STALE" : result != null ? "PERSONALIZED" : statisticsOnly ? "STATISTICS_ONLY" : "PARTIAL");
        } catch (RuntimeException failure) {
            LOG.warn("report_worker_failure cadence={} type={}", job.cadence().name(), failure.getClass().getSimpleName());
            ReportEvents.log(job.cadence().event("generation_failed"), "PERSISTENCE_ERROR");
            try { store.fail(job, "PERSISTENCE_ERROR"); }
            catch (RuntimeException unavailable) { LOG.warn("report_lease_recovery cadence={} type={}", job.cadence().name(), unavailable.getClass().getSimpleName()); }
        }
    }
}
