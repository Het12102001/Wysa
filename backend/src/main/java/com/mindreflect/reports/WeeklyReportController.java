package com.mindreflect.reports;

import java.security.Principal;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/reports/weekly")
class WeeklyReportController {
    private static final ReportCadence CADENCE = ReportCadence.WEEKLY;
    private final ReportStore store;
    private final ReportService reports;

    WeeklyReportController(ReportStore store, ReportService reports) {
        this.store = store;
        this.reports = reports;
    }

    @GetMapping("/availability")
    ResponseEntity<ReportView> availability(Principal principal, @RequestParam(required = false) LocalDate weekStart) {
        var user = owner(principal);
        var availability = store.availability(user, CADENCE, weekStart);
        store.observeAvailability(user, CADENCE, availability);
        return ok(availability);
    }

    @GetMapping
    ResponseEntity<ReportStore.History> history(Principal principal, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ok(store.history(owner(principal), CADENCE, page, size));
    }

    @GetMapping("/{id}")
    ResponseEntity<ReportView> detail(Principal principal, @PathVariable UUID id) {
        return ok(store.detail(owner(principal), CADENCE, id));
    }

    @PostMapping("/generate")
    ResponseEntity<ReportView> generate(Principal principal, @RequestBody(required = false) Generate request) {
        return accepted(reports.generate(owner(principal), CADENCE, request == null ? null : request.weekStart()));
    }

    @PostMapping("/{id}/retry")
    ResponseEntity<ReportView> retry(Principal principal, @PathVariable UUID id) {
        return accepted(reports.retry(owner(principal), CADENCE, id));
    }

    @PutMapping("/{id}/feedback")
    ResponseEntity<ReportFeedback.Request> feedback(Principal principal, @PathVariable UUID id,
            @Valid @RequestBody ReportFeedback.Request request) {
        var result = store.submitFeedback(owner(principal), CADENCE, id, request);
        ReportEvents.log("weekly_report_feedback_submitted", "SAVED");
        return ok(result.value());
    }

    @PostMapping("/{id}/events")
    ResponseEntity<Void> event(Principal principal, @PathVariable UUID id, @Valid @RequestBody Event request) {
        ReportEvents.log(store.event(owner(principal), CADENCE, id, request.type()), "ACCEPTED");
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private ResponseEntity<ReportView> accepted(ReportView view) {
        return ResponseEntity.status(view.status() == ReportView.Status.PROCESSING ? 202 : 200)
                .cacheControl(CacheControl.noStore()).body(view);
    }

    private <T> ResponseEntity<T> ok(T value) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value); }
    private UUID owner(Principal principal) { return UUID.fromString(principal.getName()); }
    record Generate(LocalDate weekStart) { }
    record Event(@NotNull ReportEvents.Event type) { }
}
