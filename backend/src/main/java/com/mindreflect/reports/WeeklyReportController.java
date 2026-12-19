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
    private final WeeklyReportStore store;
    private final WeeklyReportService reports;

    WeeklyReportController(WeeklyReportStore store, WeeklyReportService reports) {
        this.store = store;
        this.reports = reports;
    }

    @GetMapping("/availability")
    ResponseEntity<WeeklyReportView> availability(Principal principal) {
        return ok(store.availability(owner(principal)));
    }

    @GetMapping
    ResponseEntity<WeeklyReportStore.History> history(Principal principal, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ok(store.history(owner(principal), page, size));
    }

    @GetMapping("/{id}")
    ResponseEntity<WeeklyReportView> detail(Principal principal, @PathVariable UUID id) {
        return ok(store.detail(owner(principal), id));
    }

    @PostMapping("/generate")
    ResponseEntity<WeeklyReportView> generate(Principal principal, @RequestBody(required = false) Generate request) {
        return accepted(reports.generate(owner(principal), request == null ? null : request.weekStart()));
    }

    @PostMapping("/{id}/retry")
    ResponseEntity<WeeklyReportView> retry(Principal principal, @PathVariable UUID id) {
        return accepted(reports.retry(owner(principal), id));
    }

    @PutMapping("/{id}/feedback")
    ResponseEntity<WeeklyFeedback.Request> feedback(Principal principal, @PathVariable UUID id,
            @Valid @RequestBody WeeklyFeedback.Request request) {
        var result = store.submitFeedback(owner(principal), id, request);
        WeeklyReportEvents.log("weekly_report_feedback_submitted", "SAVED");
        return ok(result);
    }

    @PostMapping("/{id}/events")
    ResponseEntity<Void> event(Principal principal, @PathVariable UUID id, @Valid @RequestBody Event request) {
        WeeklyReportEvents.log(store.event(owner(principal), id, request.type()), "ACCEPTED");
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private ResponseEntity<WeeklyReportView> accepted(WeeklyReportView view) {
        return ResponseEntity.status(view.status() == WeeklyReportView.Status.PROCESSING ? 202 : 200)
                .cacheControl(CacheControl.noStore()).body(view);
    }

    private <T> ResponseEntity<T> ok(T value) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value); }
    private UUID owner(Principal principal) { return UUID.fromString(principal.getName()); }
    record Generate(LocalDate weekStart) { }
    record Event(@NotNull WeeklyReportEvents.Event type) { }
}
