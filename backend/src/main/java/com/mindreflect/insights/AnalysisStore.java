package com.mindreflect.insights;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.mindreflect.chat.ChatProperties;
import com.mindreflect.analytics.ProductAnalytics;
import com.mindreflect.chat.ConversationAnalysisSource;
import com.mindreflect.consent.ConsentService;
import com.mindreflect.consent.ConsentService.AnalysisAuthorization;
import com.mindreflect.conversations.ConversationService;
import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;
import com.mindreflect.web.ApiRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static com.mindreflect.insights.AnalysisView.Status.*;

@Service
class AnalysisStore {
    private final ChatInsightRepository insights;
    private final ConversationService conversations;
    private final ConversationAnalysisSource messages;
    private final UserRepository users;
    private final ConsentService consent;
    private final AnalysisInput input;
    private final AnalysisCapacity capacity;
    private final String model;
    private final Clock clock;
    private final ObjectMapper json;
    private final ProductAnalytics analytics;

    AnalysisStore(ChatInsightRepository insights, ConversationService conversations, ConversationAnalysisSource messages,
            UserRepository users, ConsentService consent, AnalysisInput input, AnalysisCapacity capacity, ChatProperties chat,
            Clock clock, ObjectMapper json, ProductAnalytics analytics) {
        this.insights = insights;
        this.conversations = conversations;
        this.messages = messages;
        this.users = users;
        this.consent = consent;
        this.input = input;
        this.capacity = capacity;
        this.model = chat.model();
        this.clock = clock;
        this.json = json;
        this.analytics = analytics;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    AnalysisView status(UUID owner, UUID conversation) {
        conversations.get(owner, conversation);
        if (consent.analysisAuthorization(owner) == null) {
            return AnalysisView.status(conversation, SKIPPED, "CONSENT_REQUIRED");
        }
        Instant now = clock.instant();
        var current = messages.latestUserMessage(owner, conversation)
                .flatMap(revision -> insights.findByConversationIdAndSourceMessageId(conversation, revision));
        if (current.isPresent()) {
            var row = current.get();
            if (row.isCurrentVersion(model)) return row.view(now, json);
            if (row.active(now)) return AnalysisView.status(conversation, PROCESSING, null);
        }
        return eligibility(conversation, input.prepare(owner, conversation));
    }

    @Transactional
    Submission claim(UUID owner, UUID conversation) {
        conversations.lockAccount(owner);
        conversations.get(owner, conversation);
        var auth = consent.analysisAuthorization(owner);
        if (auth == null) {
            throw new ApiRequestException(403, "ANALYSIS_CONSENT_REQUIRED", "Enable conversation analysis in Settings first.");
        }
        var prepared = input.prepare(owner, conversation);
        var eligibility = eligibility(conversation, prepared);
        if (prepared.revision() == null) return new Submission(eligibility, null);

        Instant now = clock.instant();
        var row = insights.findByConversationIdAndSourceMessageId(conversation, prepared.revision())
                .orElseGet(() -> new ChatInsight(conversation, prepared.revision()));
        if (row.isCurrentVersion(model)) {
            var status = row.view(now, json);
            if (status.status() == PROCESSING || status.status() == COMPLETED) return new Submission(status, null);
            if (row.rateLimitUntil().isAfter(now)) {
                long seconds = Duration.between(now, row.rateLimitUntil()).toSeconds() + 1;
                throw new ApiRequestException(429, "ANALYSIS_RATE_LIMITED", "The analysis provider is busy. Try again shortly.", seconds);
            }
        } else if (row.active(now)) {
            return new Submission(AnalysisView.status(conversation, PROCESSING, null), null);
        }
        if (eligibility.status() == SKIPPED) return new Submission(eligibility, null);

        if (model.length() > 100) {
            throw new ApiRequestException(503, "ANALYSIS_UNAVAILABLE", "Conversation analysis is temporarily unavailable.");
        }
        capacity.admit(owner);
        UUID lease = UUID.randomUUID();
        row.claim(prepared, model, lease, now, now.plus(Duration.ofMinutes(10)));
        insights.saveAndFlush(row);
        return new Submission(row.view(now, json), new Job(owner, conversation, lease, auth, prepared));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    boolean mayDispatch(Job job) {
        return users.findByIdAndActiveTrue(job.owner()).isPresent()
                && consentMatches(job) && current(job) && attempt(job) != null;
    }

    @Transactional
    boolean complete(Job job, InsightContent content) {
        if (users.lockById(job.owner()).filter(User::isActive).isEmpty()) return false;
        if (!consentMatches(job) || !current(job)) return false;
        var row = attempt(job);
        if (row == null) return false;
        row.complete(content, clock.instant(), json);
        analytics.action(job.owner(), ProductAnalytics.Feature.INSIGHTS);
        return true;
    }

    @Transactional
    void fail(Job job, String reason) {
        if (users.lockById(job.owner()).filter(User::isActive).isEmpty()) return;
        if (!consentMatches(job)) return;
        var row = attempt(job);
        if (row != null) row.fail(reason, clock.instant());
    }

    private boolean consentMatches(Job job) {
        return job.authorization().equals(consent.analysisAuthorization(job.owner()));
    }

    private boolean current(Job job) {
        return messages.latestUserMessage(job.owner(), job.conversation()).filter(job.input().revision()::equals).isPresent();
    }

    private ChatInsight attempt(Job job) {
        return insights.findByConversationIdAndSourceMessageId(job.conversation(), job.input().revision())
                .filter(row -> row.holds(job.lease(), clock.instant())).orElse(null);
    }

    private AnalysisView eligibility(UUID conversation, AnalysisInput.Prepared prepared) {
        return prepared.eligible() ? AnalysisView.status(conversation, READY, null)
                : AnalysisView.status(conversation, SKIPPED,
                        prepared.revision() == null ? "EMPTY_CONVERSATION" : "INSUFFICIENT_CONTENT");
    }

    record Submission(AnalysisView view, Job job) { }

    record Job(UUID owner, UUID conversation, UUID lease, AnalysisAuthorization authorization, AnalysisInput.Prepared input) {
        @Override
        public String toString() {
            return "Job[redacted]";
        }
    }
}
