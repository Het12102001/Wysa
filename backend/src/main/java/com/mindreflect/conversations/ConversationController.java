package com.mindreflect.conversations;

import java.security.Principal;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/conversations")
class ConversationController {

    private final ConversationService conversations;

    ConversationController(ConversationService conversations) {
        this.conversations = conversations;
    }

    @PostMapping
    ResponseEntity<ConversationView> create(Principal principal, @RequestBody(required = false) CreateConversation request) {
        var value = conversations.create(userId(principal), request == null ? null : request.title());
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(value);
    }

    @GetMapping
    ResponseEntity<ConversationService.ConversationPage> list(Principal principal,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) ConversationStatus status) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(conversations.list(userId(principal), page, size, status));
    }

    @GetMapping("/{conversationId}")
    ResponseEntity<ConversationView> get(Principal principal, @PathVariable UUID conversationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(conversations.get(userId(principal), conversationId));
    }

    @PatchMapping("/{conversationId}")
    ResponseEntity<ConversationView> update(Principal principal, @PathVariable UUID conversationId,
            @RequestBody UpdateConversation request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(conversations.update(userId(principal), conversationId, request.title(), request.status()));
    }

    @DeleteMapping("/{conversationId}")
    ResponseEntity<Void> delete(Principal principal, @PathVariable UUID conversationId) {
        conversations.delete(userId(principal), conversationId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private UUID userId(Principal principal) {
        return UUID.fromString(principal.getName());
    }

    private record CreateConversation(String title) {
    }

    private record UpdateConversation(String title, ConversationStatus status) {
    }
}
