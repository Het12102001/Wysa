package com.mindreflect.chat;

import java.security.Principal;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/conversations/{conversationId}/messages")
class MessageController {

    private final MessageHistory history;
    private final ChatService chat;

    MessageController(MessageHistory history, ChatService chat) {
        this.history = history;
        this.chat = chat;
    }

    @GetMapping
    ResponseEntity<MessageHistory.HistoryPage> history(Principal principal, @PathVariable UUID conversationId,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "30") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(history.page(UUID.fromString(principal.getName()), conversationId, cursor, size));
    }

    @PostMapping
    ResponseEntity<ChatStore.Turn> send(Principal principal, @PathVariable UUID conversationId,
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody SendMessage request) {
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore())
                .body(chat.send(UUID.fromString(principal.getName()), conversationId, key, request.content()));
    }

    private record SendMessage(
            @NotBlank(message = "Enter a message.")
            @CodePointLength(max = 4000, message = "Use no more than 4,000 characters.")
            String content
    ) {
        @Override
        public String toString() {
            return "SendMessage[redacted]";
        }
    }
}
