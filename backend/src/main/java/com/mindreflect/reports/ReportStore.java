package com.mindreflect.reports;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import com.mindreflect.analytics.ProductAnalytics;
import com.mindreflect.analytics.ProductAnalytics.Stage;

import com.mindreflect.consent.ConsentService;
import com.mindreflect.consent.ConsentService.ReportAuthorization;
import com.mindreflect.preferences.PreferencesService;
import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;
import com.mindreflect.web.ApiRequestException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static com.mindreflect.reports.ReportView.Status.*;

@Service
class ReportStore {
    private final ReportRepository reports;
    private final ReportFeedbackRepository feedback;
    private final UserRepository users;
    private final ConsentService consent;
    private final PreferencesService preferences;
    private final ReportAggregation aggregation;
    private final ReportCapacity capacity;
    private final Clock clock;
    private final ObjectMapper json;
    private final ProductAnalytics analytics;

    ReportStore(ReportRepository reports, ReportFeedbackRepository feedback, UserRepository users,
            ConsentService consent, PreferencesService preferences, ReportAggregation aggregation, ReportCapacity capacity,
            Clock clock, ObjectMapper json, ProductAnalytics analytics) {
        this.reports = reports;
        this.feedback = feedback;
        this.users = users;
        this.consent = consent;
        this.preferences = preferences;
        this.aggregation = aggregation;
        this.capacity = capacity;
        this.clock = clock;
        this.json = json;
        this.analytics = analytics;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    ReportView availability(UUID owner, ReportCadence cadence, LocalDate start) {
        var latest = select(owner, cadence, start);
        var permission = consent.reportAuthorization(owner);
        if (permission == null) return ReportView.available(latest, CONSENT_REQUIRED);
        return reports.findByOwnerAndTypeAndStartAndSchemaVersion(owner, cadence.name(), latest.start(), Report.SCHEMA_VERSION)
                .map(row -> view(row, permission, false, null))
                .orElseGet(() -> ReportView.available(latest,
                        aggregation.eligible(owner, latest, permission.allowsInsights()) ? NOT_GENERATED : INSUFFICIENT_DATA));
    }

    void observeAvailability(UUID owner, ReportCadence cadence, ReportView result) {
        if (result.status() != NOT_GENERATED) return;
        try {
            analytics.observe(owner, cadence.name(), result.period().start());
        } catch (RuntimeException unavailable) {
            org.slf4j.LoggerFactory.getLogger(ReportStore.class).debug("report_eligibility_observation_unavailable");
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    History history(UUID owner, ReportCadence cadence, int page, int size) {
        var permission = requirePrivacy(owner);
        if (page < 0 || size < 1 || size > 30 || (long) page * size > Integer.MAX_VALUE) {
            throw new ApiRequestException(400, "INVALID_PAGINATION", "Choose a valid report page.");
        }
        var items = reports.findByOwnerAndTypeAndSchemaVersion(owner, cadence.name(), Report.SCHEMA_VERSION,
                PageRequest.of(page, size, Sort.by(Sort.Order.desc("start"), Sort.Order.desc("id"))));
        return new History(items.stream().map(row -> view(row, permission, false, null)).toList(),
                page, size, items.getTotalElements(), items.hasNext());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    ReportView detail(UUID owner, ReportCadence cadence, UUID id) {
        var row = owned(owner, cadence, id);
        var permission = requirePrivacy(owner);
        var saved = feedback.findByReportIdAndOwnerId(id, owner).map(ReportFeedback::view).orElse(null);
        return view(row, permission, true, saved);
    }

    @Transactional
    Submission generate(UUID owner, ReportCadence cadence, LocalDate start) {
        lock(owner);
        var permission = requirePrivacy(owner);
        var requested = select(owner, cadence, start);
        var row = reports.findByOwnerAndTypeAndStartAndSchemaVersion(owner, cadence.name(), requested.start(), Report.SCHEMA_VERSION)
                .orElseGet(() -> new Report(owner, cadence, requested));
        return claim(owner, row, permission, false);
    }

    @Transactional
    Submission retry(UUID owner, ReportCadence cadence, UUID id) {
        lock(owner);
        var row = owned(owner, cadence, id);
        return claim(owner, row, requirePrivacy(owner), true);
    }

    private Submission claim(UUID owner, Report row, ReportAuthorization permission, boolean retry) {
        var now = clock.instant();
        if (!row.mayShow(permission.allowsInsights())) row.stale();
        if (row.active(now) || !row.canStart(retry, now)) return new Submission(view(row, permission, false, null), null);
        if (row.retryAt() != null && row.retryAt().isAfter(now)) {
            throw new ApiRequestException(429, row.cadence().name() + "_RETRY_LATER", "Wait a moment before retrying the report.",
                    Duration.between(now, row.retryAt()).toSeconds() + 1);
        }
        if (!aggregation.eligible(owner, row.period(), permission.allowsInsights())) {
            return new Submission(ReportView.available(row.period(), INSUFFICIENT_DATA), null);
        }
        capacity.admit(owner, row.cadence());
        if (row.id() != null && row.record(STALE)) feedback.deleteByReportIdAndOwnerId(row.id(), owner);
        UUID token = row.claim(permission.allowsInsights(), now);
        reports.saveAndFlush(row);
        analytics.report(owner, row.cadence().name(), row.period().start(), Stage.ELIGIBLE);
        return new Submission(view(row, permission, false, null), new Job(owner, row.id(), token, row.cadence(), row.period(), permission, retry));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    ReportAggregation.Sources prepare(Job job) {
        if (!authorized(job) || !holds(job)) return null;
        return aggregation.collect(job.owner(), job.cadence(), job.period(), job.permission().allowsInsights());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    boolean mayDispatch(Job job, ReportAggregation.Sources from) {
        return authorized(job) && holds(job)
                && from.fingerprint().equals(aggregation.collect(job.owner(), job.cadence(), job.period(), true).fingerprint());
    }

    @Transactional
    void observeAiRequest(Job job) {
        if (lockIfActive(job.owner()) && authorized(job) && holds(job)) {
            track(job, Stage.AI_ELIGIBLE);
            track(job, Stage.AI_REQUESTED);
        }
    }

    String cancellation(Job job) {
        return authorized(job) ? "STALE_SOURCE" : "CONSENT_OR_ACCOUNT";
    }

    @Transactional
    boolean finish(Job job, ReportAggregation.Sources prepared, ReportNarrative narrative, String reason, String model) {
        if (!lockIfActive(job.owner())) return false;
        var row = find(job.owner(), job.cadence(), job.id());
        if (row == null || !row.holds(job.token(), clock.instant())) return false;
        if (!authorized(job) || !prepared.eligible()
                || !prepared.fingerprint().equals(aggregation.collect(job.owner(), job.cadence(), job.period(), job.permission().allowsInsights()).fingerprint())) {
            row.stale();
            return false;
        }
        row.save(prepared, narrative, reason, model, clock.instant(), json);
        track(job, Stage.GENERATED);
        if (model == null) track(job, Stage.STATISTICS);
        if (narrative != null) track(job, Stage.AI_COMPLETED);
        return true;
    }

    @Transactional
    void discard(Job job) {
        if (!lockIfActive(job.owner())) return;
        var row = find(job.owner(), job.cadence(), job.id());
        if (row != null && row.holds(job.token(), clock.instant())) row.stale();
    }

    @Transactional
    void fail(Job job, String reason) {
        if (!lockIfActive(job.owner())) return;
        var row = find(job.owner(), job.cadence(), job.id());
        if (row == null || !row.holds(job.token(), clock.instant())) return;
        if (authorized(job)) row.fail(reason, clock.instant());
        else row.stale();
    }

    @Transactional
    FeedbackResult submitFeedback(UUID owner, ReportCadence cadence, UUID id, ReportFeedback.Request request) {
        lock(owner);
        var row = readable(owner, cadence, id);
        var saved = feedback.findByReportIdAndOwnerId(id, owner);
        var item = saved.orElseGet(() -> new ReportFeedback(owner, id));
        item.update(request);
        feedback.saveAndFlush(item);
        analytics.report(owner, cadence.name(), row.period().start(), Stage.FEEDBACK);
        if (saved.isEmpty()) analytics.action(owner, ProductAnalytics.Feature.FEEDBACK);
        return new FeedbackResult(item.view(), saved.isPresent());
    }

    @Transactional
    String event(UUID owner, ReportCadence cadence, UUID id, ReportEvents.Event event) {
        lock(owner);
        if (event == ReportEvents.Event.COMPARISON_VIEWED && cadence != ReportCadence.MONTHLY) {
            throw new ApiRequestException(400, "INVALID_REPORT_EVENT", "This report event is available for monthly reports.");
        }
        var row = readable(owner, cadence, id);
        var signal = row.mark(event, clock.instant());
        if (event == ReportEvents.Event.OPENED) {
            analytics.actionOncePerDay(owner, ProductAnalytics.Feature.valueOf(cadence.name()));
            analytics.report(owner, cadence.name(), row.period().start(), Stage.OPENED);
            if (row.hasNarrative()) analytics.report(owner, cadence.name(), row.period().start(), Stage.AI_VIEWED);
            if (cadence.event("returned_to").equals(signal)) {
                analytics.report(owner, cadence.name(), row.period().start(), Stage.RETURNED);
            }
        } else if (signal != null) {
            analytics.report(owner, cadence.name(), row.period().start(), Stage.ENGAGED);
        }
        return signal;
    }

    private void track(Job job, Stage stage) {
        analytics.report(job.owner(), job.cadence().name(), job.period().start(), stage);
    }

    private Report readable(UUID owner, ReportCadence cadence, UUID id) {
        var row = owned(owner, cadence, id);
        if (!row.mayShow(requirePrivacy(owner).allowsInsights()) || !row.readable()) {
            throw new ApiRequestException(409, "REPORT_NOT_AVAILABLE", "This report is no longer available.");
        }
        return row;
    }

    private boolean authorized(Job job) {
        return job.permission().equals(consent.reportAuthorization(job.owner()))
                && users.findByIdAndActiveTrue(job.owner()).isPresent();
    }

    private boolean holds(Job job) {
        var row = find(job.owner(), job.cadence(), job.id());
        return row != null && row.holds(job.token(), clock.instant());
    }

    private ReportPeriod select(UUID owner, ReportCadence cadence, LocalDate start) {
        return cadence.select(clock, preferences.get(owner).timezone(), start);
    }

    private Report find(UUID owner, ReportCadence cadence, UUID id) {
        return reports.findByOwnerAndTypeAndIdAndSchemaVersion(owner, cadence.name(), id, Report.SCHEMA_VERSION).orElse(null);
    }

    private Report owned(UUID owner, ReportCadence cadence, UUID id) {
        var row = find(owner, cadence, id);
        if (row == null) throw new ApiRequestException(404, cadence.name() + "_REPORT_NOT_FOUND", "Wellness report not found.");
        return row;
    }

    private ReportAuthorization requirePrivacy(UUID owner) {
        var permission = consent.reportAuthorization(owner);
        if (permission == null) throw new ApiRequestException(403, "REPORT_PRIVACY_REQUIRED", "Acknowledge the current privacy notice first.");
        return permission;
    }

    private boolean lockIfActive(UUID owner) { return users.lockById(owner).filter(User::isActive).isPresent(); }

    private void lock(UUID owner) {
        if (!lockIfActive(owner)) throw ApiRequestException.authenticationRequired();
    }

    private ReportView view(Report row, ReportAuthorization permission, boolean detail, ReportFeedback.Request value) {
        return row.mayShow(permission.allowsInsights()) ? row.view(clock.instant(), detail, json, value) : row.hidden();
    }

    record FeedbackResult(ReportFeedback.Request value, boolean updated) { }
    record History(List<ReportView> items, int page, int size, long totalElements, boolean hasNext) { }
    record Submission(ReportView view, Job job) { }
    record Job(UUID owner, UUID id, UUID token, ReportCadence cadence, ReportPeriod period, ReportAuthorization permission, boolean retry) {
        @Override public String toString() { return "WeeklyReportJob[redacted]"; }
    }
}
