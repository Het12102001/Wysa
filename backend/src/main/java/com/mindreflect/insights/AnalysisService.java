package com.mindreflect.insights;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import com.mindreflect.chat.GroqClient;
import com.mindreflect.analytics.OperationalAnalytics;
import com.mindreflect.insights.AnalysisStore.Job;
import com.mindreflect.insights.InsightValidator.ValidationFailure;
import com.mindreflect.web.ApiRequestException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class AnalysisService {
    private static final Logger LOG = LoggerFactory.getLogger(AnalysisService.class);

    private final AnalysisStore store;
    private final AnalysisCapacity capacity;
    private final AnalysisInput input;
    private final GroqClient groq;
    private final InsightValidator validator;
    private final OperationalAnalytics operations;

    AnalysisService(AnalysisStore store, AnalysisCapacity capacity, AnalysisInput input, GroqClient groq,
            InsightValidator validator, OperationalAnalytics operations) {
        this.store = store;
        this.capacity = capacity;
        this.input = input;
        this.groq = groq;
        this.validator = validator;
        this.operations = operations;
    }

    AnalysisView request(UUID owner, UUID conversation) {
        var submission = store.claim(owner, conversation);
        if (submission.job() == null) {
            LOG.debug("analysis request status={} reason={} reused={}", submission.view().status(), submission.view().reason(),
                    submission.view().status() != AnalysisView.Status.SKIPPED);
            return submission.view();
        }
        try {
            capacity.execute(() -> process(submission.job()));
            return submission.view();
        } catch (RejectedExecutionException busy) {
            failSafely(submission.job(), "BUSY");
            throw new ApiRequestException(429, "ANALYSIS_BUSY", "Conversation analysis is busy. Try again shortly.", 5);
        }
    }

    private void process(Job job) {
        long started = System.nanoTime();
        int retries = 0;
        String outcome = "FAILED";
        String reason = "PERSISTENCE_ERROR";
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                if (Thread.currentThread().isInterrupted() || !store.mayDispatch(job)) {
                    outcome = "DISCARDED";
                    reason = "SOURCE_OR_PERMISSION_CHANGED";
                    break;
                }
                InsightContent content;
                try {
                    content = operations.measure("INSIGHTS", attempt > 0,
                            () -> validator.validate(groq.completeJson(input.request(job.input()), GroqClient.Structure.CONVERSATION_INSIGHT),
                                    job.input().userTexts()));
                } catch (ValidationFailure invalid) {
                    LOG.debug("analysis validation category={} attempt={}", invalid.getMessage(), attempt + 1);
                    reason = "INVALID_PROVIDER_OUTPUT";
                    if (attempt == 0) { retries++; continue; }
                    break;
                } catch (ApiRequestException provider) {
                    reason = switch (provider.error().code()) {
                        case "AI_SERVICE_TIMEOUT" -> "PROVIDER_TIMEOUT";
                        case "AI_RATE_LIMITED" -> "PROVIDER_RATE_LIMIT";
                        case "INVALID_AI_RESPONSE" -> "INVALID_PROVIDER_OUTPUT";
                        default -> "PROVIDER_UNAVAILABLE";
                    };
                    if (attempt == 0 && "INVALID_PROVIDER_OUTPUT".equals(reason)) { retries++; continue; }
                    break;
                }
                if (store.complete(job, content)) {
                    outcome = "COMPLETED";
                    reason = null;
                    return;
                }
                outcome = "DISCARDED";
                reason = "SOURCE_OR_PERMISSION_CHANGED";
                break;
            }
        } catch (RuntimeException failure) {
            LOG.warn("analysis worker error type={}", failure.getClass().getSimpleName());
            reason = "PERSISTENCE_ERROR";
        } finally {
            if (reason != null) failSafely(job, reason);
            LOG.info("analysis outcome={} category={} retries={} durationMs={}", outcome, reason, retries,
                    Duration.ofNanos(System.nanoTime() - started).toMillis());
        }
    }

    private void failSafely(Job job, String reason) {
        try {
            store.fail(job, reason);
        } catch (RuntimeException failure) {
            LOG.debug("analysis failure state not recorded type={}", failure.getClass().getSimpleName());
        }
    }
}
