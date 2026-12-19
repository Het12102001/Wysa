package com.mindreflect.reports;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.mindreflect.consent.ConsentService;
import com.mindreflect.consent.ConsentService.WeeklyAuthorization;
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

import static com.mindreflect.reports.WeeklyReportView.Status.*;

@Service
class WeeklyReportStore {
    private static final String TYPE = "WEEKLY";
    private final WeeklyReportRepository reports;
    private final WeeklyFeedbackRepository feedback;
    private final UserRepository users;
    private final ConsentService consent;
    private final PreferencesService preferences;
    private final WeeklyAggregation aggregation;
    private final WeeklyReportCapacity capacity;
    private final Clock clock;
    private final ObjectMapper json;

    WeeklyReportStore(WeeklyReportRepository reports, WeeklyFeedbackRepository feedback, UserRepository users,
            ConsentService consent, PreferencesService preferences, WeeklyAggregation aggregation, WeeklyReportCapacity capacity,
            Clock clock, ObjectMapper json) {
        this.reports = reports;
        this.feedback = feedback;
        this.users = users;
        this.consent = consent;
        this.preferences = preferences;
        this.aggregation = aggregation;
        this.capacity = capacity;
        this.clock = clock;
        this.json = json;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    WeeklyReportView availability(UUID owner) {
        var latest = latest(owner);
        var permission = consent.weeklyAuthorization(owner);
        if (permission == null) return WeeklyReportView.available(latest, CONSENT_REQUIRED);
        return reports.findByOwnerAndTypeAndStartAndSchemaVersion(owner, TYPE, latest.start(), WeeklyReport.SCHEMA_VERSION)
                .map(row -> view(row, permission, false, null))
                .orElseGet(() -> WeeklyReportView.available(latest,
                        aggregation.eligible(owner, latest, permission.allowsInsights()) ? NOT_GENERATED : INSUFFICIENT_DATA));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    History history(UUID owner, int page, int size) {
        var permission = requirePrivacy(owner);
        if (page < 0 || size < 1 || size > 30 || (long) page * size > Integer.MAX_VALUE) {
            throw new ApiRequestException(400, "INVALID_PAGINATION", "Choose a valid report page.");
        }
        var items = reports.findByOwnerAndTypeAndSchemaVersion(owner, TYPE, WeeklyReport.SCHEMA_VERSION,
                PageRequest.of(page, size, Sort.by(Sort.Order.desc("start"), Sort.Order.desc("id"))));
        return new History(items.stream().map(row -> view(row, permission, false, null)).toList(),
                page, size, items.getTotalElements(), items.hasNext());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    WeeklyReportView detail(UUID owner, UUID id) {
        var row = owned(owner, id);
        var permission = requirePrivacy(owner);
        var saved = feedback.findByReportIdAndOwnerId(id, owner).map(WeeklyFeedback::view).orElse(null);
        return view(row, permission, true, saved);
    }

    @Transactional
    Submission generate(UUID owner, LocalDate weekStart) {
        lock(owner);
        var permission = requirePrivacy(owner);
        var latest = latest(owner);
        var requested = weekStart == null ? latest : ReportPeriod.week(weekStart, latest.timezone());
        if (requested.start().isAfter(latest.start()) || requested.start().isBefore(latest.start().minusWeeks(7))) {
            throw new ApiRequestException(400, "INVALID_REPORT_WEEK", "Choose one of the eight most recently completed weeks.");
        }
        var row = reports.findByOwnerAndTypeAndStartAndSchemaVersion(owner, TYPE, requested.start(), WeeklyReport.SCHEMA_VERSION)
                .orElseGet(() -> new WeeklyReport(owner, requested));
        return claim(owner, row, permission, false);
    }

    @Transactional
    Submission retry(UUID owner, UUID id) {
        lock(owner);
        var row = owned(owner, id);
        return claim(owner, row, requirePrivacy(owner), true);
    }

    private Submission claim(UUID owner, WeeklyReport row, WeeklyAuthorization permission, boolean retry) {
        var now = clock.instant();
        if (!row.mayShow(permission.allowsInsights())) row.stale();
        if (row.active(now) || !row.canStart(retry, now)) return new Submission(view(row, permission, false, null), null);
        if (row.retryAt() != null && row.retryAt().isAfter(now)) {
            throw new ApiRequestException(429, "WEEKLY_RETRY_LATER", "Wait a moment before retrying the report.",
                    Duration.between(now, row.retryAt()).toSeconds() + 1);
        }
        if (!aggregation.eligible(owner, row.period(), permission.allowsInsights())) {
            return new Submission(WeeklyReportView.available(row.period(), INSUFFICIENT_DATA), null);
        }
        capacity.admit(owner);
        if (row.id() != null && row.record(STALE)) feedback.deleteByReportIdAndOwnerId(row.id(), owner);
        UUID token = row.claim(permission.allowsInsights(), now);
        reports.saveAndFlush(row);
        return new Submission(view(row, permission, false, null), new Job(owner, row.id(), token, row.period(), permission));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    WeeklyAggregation.Sources prepare(Job job) {
        if (!authorized(job) || !holds(job)) return null;
        return aggregation.collect(job.owner(), job.period(), job.permission().allowsInsights());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    boolean mayDispatch(Job job, WeeklyAggregation.Sources from) {
        return authorized(job) && holds(job)
                && from.fingerprint().equals(aggregation.collect(job.owner(), job.period(), true).fingerprint());
    }

    @Transactional
    boolean finish(Job job, WeeklyAggregation.Sources prepared, WeeklyNarrative narrative, String reason, String model) {
        if (!lockIfActive(job.owner())) return false;
        var row = find(job.owner(), job.id());
        if (row == null || !row.holds(job.token(), clock.instant())) return false;
        if (!authorized(job) || !prepared.eligible()
                || !prepared.fingerprint().equals(aggregation.collect(job.owner(), job.period(), job.permission().allowsInsights()).fingerprint())) {
            row.stale();
            return false;
        }
        row.save(prepared, narrative, reason, model, clock.instant(), json);
        return true;
    }

    @Transactional
    void discard(Job job) {
        if (!lockIfActive(job.owner())) return;
        var row = find(job.owner(), job.id());
        if (row != null && row.holds(job.token(), clock.instant())) row.stale();
    }

    @Transactional
    void fail(Job job, String reason) {
        if (!lockIfActive(job.owner())) return;
        var row = find(job.owner(), job.id());
        if (row == null || !row.holds(job.token(), clock.instant())) return;
        if (authorized(job)) row.fail(reason, clock.instant());
        else row.stale();
    }

    @Transactional
    WeeklyFeedback.Request submitFeedback(UUID owner, UUID id, WeeklyFeedback.Request request) {
        lock(owner);
        readable(owner, id);
        var saved = feedback.findByReportIdAndOwnerId(id, owner);
        var item = saved.orElseGet(() -> new WeeklyFeedback(owner, id));
        item.update(request);
        feedback.saveAndFlush(item);
        return item.view();
    }

    @Transactional
    String event(UUID owner, UUID id, WeeklyReportEvents.Event event) {
        lock(owner);
        return readable(owner, id).mark(event, clock.instant());
    }

    private WeeklyReport readable(UUID owner, UUID id) {
        var row = owned(owner, id);
        if (!row.mayShow(requirePrivacy(owner).allowsInsights()) || !row.readable()) {
            throw new ApiRequestException(409, "REPORT_NOT_AVAILABLE", "This report is no longer available.");
        }
        return row;
    }

    private boolean authorized(Job job) {
        return job.permission().equals(consent.weeklyAuthorization(job.owner()))
                && users.findByIdAndActiveTrue(job.owner()).isPresent();
    }

    private boolean holds(Job job) {
        var row = find(job.owner(), job.id());
        return row != null && row.holds(job.token(), clock.instant());
    }

    private ReportPeriod latest(UUID owner) { return ReportPeriod.latest(clock, preferences.get(owner).timezone()); }

    private WeeklyReport find(UUID owner, UUID id) {
        return reports.findByOwnerAndTypeAndIdAndSchemaVersion(owner, TYPE, id, WeeklyReport.SCHEMA_VERSION).orElse(null);
    }

    private WeeklyReport owned(UUID owner, UUID id) {
        var row = find(owner, id);
        if (row == null) throw new ApiRequestException(404, "WEEKLY_REPORT_NOT_FOUND", "Weekly report not found.");
        return row;
    }

    private WeeklyAuthorization requirePrivacy(UUID owner) {
        var permission = consent.weeklyAuthorization(owner);
        if (permission == null) throw new ApiRequestException(403, "REPORT_PRIVACY_REQUIRED", "Acknowledge the current privacy notice first.");
        return permission;
    }

    private boolean lockIfActive(UUID owner) { return users.lockById(owner).filter(User::isActive).isPresent(); }

    private void lock(UUID owner) {
        if (!lockIfActive(owner)) throw ApiRequestException.authenticationRequired();
    }

    private WeeklyReportView view(WeeklyReport row, WeeklyAuthorization permission, boolean detail, WeeklyFeedback.Request value) {
        return row.mayShow(permission.allowsInsights()) ? row.view(clock.instant(), detail, json, value) : row.hidden();
    }

    record History(List<WeeklyReportView> items, int page, int size, long totalElements, boolean hasNext) { }
    record Submission(WeeklyReportView view, Job job) { }
    record Job(UUID owner, UUID id, UUID token, ReportPeriod period, WeeklyAuthorization permission) {
        @Override public String toString() { return "WeeklyReportJob[redacted]"; }
    }
}
