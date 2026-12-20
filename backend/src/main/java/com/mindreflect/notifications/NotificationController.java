package com.mindreflect.notifications;

import java.security.Principal;
import java.util.UUID;

import com.mindreflect.security.AuthRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/notifications")
class NotificationController {
    private final NotificationService notifications;
    private final AuthRateLimiter limiter;

    NotificationController(NotificationService notifications, AuthRateLimiter limiter) {
        this.notifications = notifications;
        this.limiter = limiter;
    }

    @GetMapping
    ResponseEntity<NotificationService.Page> list(Principal principal, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size) {
        return ok(notifications.list(owner(principal), page, size));
    }

    @GetMapping("/unread-count")
    ResponseEntity<Unread> unread(Principal principal) { return ok(new Unread(notifications.unreadCount(owner(principal)))); }

    @PatchMapping("/{id}/read")
    ResponseEntity<Void> read(Principal principal, @PathVariable UUID id) {
        notifications.markRead(owner(principal), id);
        return empty();
    }

    @PatchMapping("/read-all")
    ResponseEntity<Void> readAll(Principal principal) {
        notifications.markAllRead(owner(principal));
        return empty();
    }

    @PostMapping("/{id}/open")
    ResponseEntity<NotificationService.Destination> open(Principal principal, @PathVariable UUID id,
            @RequestBody @Valid Open request) {
        return ok(notifications.open(owner(principal), id, request.channel()));
    }

    @PostMapping("/{id}/report-opened")
    ResponseEntity<Void> attributed(Principal principal, @PathVariable UUID id, @RequestBody @Valid Attributed request) {
        notifications.attributed(owner(principal), id, request.reportId(), request.channel());
        return empty();
    }

    @GetMapping("/preferences")
    ResponseEntity<NotificationPreferences> preferences(Principal principal) {
        return ok(notifications.getPreferences(owner(principal)));
    }

    @PutMapping("/preferences")
    ResponseEntity<NotificationPreferences> update(Principal principal, @RequestBody @Valid NotificationPreferences.Change request,
            HttpServletRequest servletRequest) {
        limiter.check(AuthRateLimiter.Action.NOTIFICATION_PREFERENCES, servletRequest.getRemoteAddr(), principal.getName());
        return ok(notifications.updatePreferences(owner(principal), request));
    }

    private static ResponseEntity<Void> empty() { return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build(); }
    private static <T> ResponseEntity<T> ok(T value) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value); }
    private static UUID owner(Principal principal) { return UUID.fromString(principal.getName()); }

    record Unread(long count) { }
    record Open(@NotNull NotificationService.Channel channel) { }
    record Attributed(@NotNull NotificationService.Channel channel, @NotNull UUID reportId) { }
}
