package com.mindreflect.reports;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import com.mindreflect.consent.ConsentService;
import com.mindreflect.preferences.PreferencesService;
import com.mindreflect.web.ApiRequestException;
import org.springframework.stereotype.Service;

@Service
public class ReportDeliveryAccess {
    public enum Cadence { WEEKLY, MONTHLY }

    public record Destination(boolean eligible, boolean opened, boolean canGenerate, UUID reportId) {
        public boolean available() { return eligible && (canGenerate || reportId != null); }
    }

    private final ReportRepository reports;
    private final ReportAggregation aggregation;
    private final ConsentService consent;
    private final PreferencesService preferences;
    private final Clock clock;

    ReportDeliveryAccess(ReportRepository reports, ReportAggregation aggregation, ConsentService consent,
            PreferencesService preferences, Clock clock) {
        this.reports = reports;
        this.aggregation = aggregation;
        this.consent = consent;
        this.preferences = preferences;
        this.clock = clock;
    }

    public Destination resolve(UUID owner, Cadence kind, LocalDate start) {
        var authorization = consent.reportAuthorization(owner);
        if (authorization == null) return new Destination(false, false, false, null);
        var cadence = ReportCadence.valueOf(kind.name());
        var row = reports.findByOwnerAndTypeAndStartAndSchemaVersion(owner, cadence.name(), start, Report.SCHEMA_VERSION).orElse(null);
        String zone = preferences.get(owner).timezone();
        var period = row != null ? row.period() : kind == Cadence.MONTHLY
                ? ReportPeriod.month(start, zone) : ReportPeriod.week(start, zone);
        boolean eligible = !period.upperBound().isAfter(clock.instant())
                && aggregation.eligible(owner, period, authorization.allowsInsights());
        boolean selectable = false;
        try {
            cadence.select(clock, zone, start);
            selectable = true;
        } catch (ApiRequestException outsideWindow) {
            // A saved report can outlive the date selection window.
        }
        return new Destination(eligible, row != null && row.wasOpened(), selectable, row == null ? null : row.id());
    }

    public boolean readable(UUID owner, Cadence kind, LocalDate start, UUID id) {
        var permission = consent.reportAuthorization(owner);
        return permission != null && reports.findByOwnerAndTypeAndIdAndSchemaVersion(owner, kind.name(), id, Report.SCHEMA_VERSION)
                .filter(row -> row.period().start().equals(start) && row.mayShow(permission.allowsInsights()) && row.readable())
                .isPresent();
    }
}
