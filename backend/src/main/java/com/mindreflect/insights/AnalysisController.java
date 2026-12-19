package com.mindreflect.insights;

import java.security.Principal;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/conversations/{conversationId}/analysis")
class AnalysisController {
    private final AnalysisService analysis;
    private final AnalysisQueryService queries;

    AnalysisController(AnalysisService analysis, AnalysisQueryService queries) {
        this.analysis = analysis;
        this.queries = queries;
    }

    @GetMapping
    ResponseEntity<AnalysisView> status(Principal principal, @PathVariable UUID conversationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(queries.status(UUID.fromString(principal.getName()), conversationId));
    }

    @PostMapping
    ResponseEntity<AnalysisView> request(Principal principal, @PathVariable UUID conversationId) {
        var result = analysis.request(UUID.fromString(principal.getName()), conversationId);
        return ResponseEntity.status(result.status() == AnalysisView.Status.PROCESSING ? 202 : 200)
                .cacheControl(CacheControl.noStore()).body(result);
    }
}
