package com.mindreflect.moods;

import java.security.Principal;
import java.util.UUID;

import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/moods")
class MoodController {

    private final MoodService moods;
    private final MoodSummaryService summaries;
    private final MoodMutationLimiter limiter;

    MoodController(MoodService moods, MoodSummaryService summaries, MoodMutationLimiter limiter) {
        this.moods = moods;
        this.summaries = summaries;
        this.limiter = limiter;
    }

    @GetMapping("/today")
    ResponseEntity<MoodService.Today> today(Principal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(moods.today(owner(principal)));
    }

    @PutMapping("/today")
    ResponseEntity<MoodService.Today> saveToday(Principal principal, @Valid @RequestBody MoodRequest request) {
        UUID owner = owner(principal);
        limiter.check(owner);
        var saved = moods.saveToday(owner, request);
        return ResponseEntity.status(saved.created() ? 201 : 200).cacheControl(CacheControl.noStore()).body(saved.today());
    }

    @GetMapping
    ResponseEntity<MoodService.History> history(Principal principal, @RequestParam(required = false) String from,
            @RequestParam(required = false) String to, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(moods.history(owner(principal), from, to, page, size));
    }

    @GetMapping("/summary")
    ResponseEntity<MoodSummaryResponse> summary(Principal principal, @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(summaries.recentOrRange(owner(principal), from, to));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(Principal principal, @PathVariable UUID id) {
        UUID owner = owner(principal);
        limiter.check(owner);
        moods.delete(owner, id);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private UUID owner(Principal principal) {
        return UUID.fromString(principal.getName());
    }
}
