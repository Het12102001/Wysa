package com.mindreflect.admin;

import java.security.Principal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import com.mindreflect.web.ApiRequestException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin")
class AdminController {
    private final AdminAccounts accounts;
    private final AdminAnalytics analytics;
    private final AdminHealth health;
    private final AdminQuota quota;
    private final Clock clock;

    AdminController(AdminAccounts accounts,AdminAnalytics analytics,AdminHealth health,AdminQuota quota,Clock clock) {
        this.accounts=accounts;
        this.analytics=analytics;
        this.health=health;
        this.quota=quota;
        this.clock=clock;
    }

    @GetMapping("/overview")
    ResponseEntity<AdminAnalytics.Dashboard> overview(Principal principal,
            @RequestParam(required=false) LocalDate start,@RequestParam(required=false) LocalDate end) {
        actor(principal,5);
        return ok(analytics.overview(AnalyticsWindow.select(start,end,clock)));
    }

    @GetMapping("/analytics/{section}")
    ResponseEntity<AdminAnalytics.Dashboard> analytics(Principal principal,@PathVariable String section,
            @RequestParam(required=false) LocalDate start,@RequestParam(required=false) LocalDate end,
            @RequestParam(defaultValue="ALL") AdminAnalytics.Cadence cadence,
            @RequestParam(defaultValue="ALL") AdminAnalytics.Channel channel) {
        actor(principal,5);
        return ok(analytics.section(section,AnalyticsWindow.select(start,end,clock),cadence,channel));
    }

    @GetMapping("/users")
    ResponseEntity<AdminAccounts.Page> accounts(Principal principal,@RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="ALL") AdminAccounts.Status status,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size) {
        actor(principal,2);
        return ok(accounts.list(search,status,page,size));
    }

    @GetMapping("/users/{id}")
    ResponseEntity<AdminAccounts.Account> detail(Principal principal,@PathVariable UUID id) {
        actor(principal,2);
        return ok(accounts.detail(id));
    }

    @PatchMapping("/users/{id}/status")
    ResponseEntity<AdminAccounts.Account> status(Principal principal,@PathVariable UUID id,@RequestBody @Valid StatusChange request) {
        var change=accounts.change(actor(principal,10),id,request.active(),request.reason());
        return switch(change.outcome()) {
            case CHANGED,UNCHANGED -> ok(change.account());
            case ACTOR_UNAVAILABLE -> throw new ApiRequestException(403,"ACCESS_DENIED","Administrator access is required.");
            case NOT_FOUND -> throw AdminAccounts.missing();
            case SELF_PROTECTED -> throw new ApiRequestException(409,"ADMIN_SELF_SUSPENSION","Your own account cannot be suspended here.");
            case LAST_ADMIN -> throw new ApiRequestException(409,"ADMIN_LAST_ACTIVE","An active administrator is required.");
        };
    }

    @GetMapping("/audit-history")
    ResponseEntity<AdminAccounts.AuditPage> audit(Principal principal,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size) {
        actor(principal,2);
        return ok(accounts.audit(page,size));
    }

    @GetMapping("/system-health")
    ResponseEntity<AdminHealth.Snapshot> health(Principal principal) {
        actor(principal,3);
        return ok(health.read());
    }

    private UUID actor(Principal principal,int cost) {
        UUID id=UUID.fromString(principal.getName());
        quota.require(id,cost);
        return id;
    }

    private static <T> ResponseEntity<T> ok(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);
    }

    record StatusChange(@NotNull Boolean active,@NotNull AdminAccounts.Reason reason) { }
}
