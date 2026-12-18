package com.mindreflect.chat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import com.mindreflect.conversations.ConversationService;
import com.mindreflect.web.ApiRequestException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class MessageHistory {

    private final ConversationService conversations;
    private final MessageRepository messages;

    MessageHistory(ConversationService conversations, MessageRepository messages) {
        this.conversations = conversations;
        this.messages = messages;
    }

    @Transactional(readOnly = true)
    HistoryPage page(UUID owner, UUID conversation, String cursor, int size) {
        conversations.get(owner, conversation);
        if (size < 1 || size > 100) {
            throw invalidCursor();
        }
        var limit = PageRequest.of(0, size + 1);
        List<Message> rows;
        if (cursor == null) {
            rows = messages.recent(conversation, limit);
        } else {
            Cursor boundary = decode(cursor);
            rows = messages.older(conversation, boundary.time(), boundary.id(), limit);
        }
        boolean more = rows.size() > size;
        var items = rows.stream().limit(size).map(Message::view).toList();
        String next = more ? encode(items.getLast()) : null;
        return new HistoryPage(Collections.unmodifiableList(items.reversed()), next);
    }

    private String encode(MessageView boundary) {
        String value = boundary.createdAt() + "|" + boundary.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.US_ASCII));
    }

    private Cursor decode(String encoded) {
        if (encoded.length() > 128) {
            throw invalidCursor();
        }
        try {
            var cursor = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.US_ASCII).split("\\|", -1);
            if (cursor.length != 2) {
                throw invalidCursor();
            }
            Instant time = Instant.parse(cursor[0]);
            if (time.isBefore(Instant.parse("0001-01-01T00:00:00Z")) || time.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) {
                throw invalidCursor();
            }
            return new Cursor(time, UUID.fromString(cursor[1]));
        } catch (IllegalArgumentException | java.time.DateTimeException failure) {
            throw invalidCursor();
        }
    }

    private ApiRequestException invalidCursor() {
        return new ApiRequestException(400, "INVALID_PAGINATION", "Use a valid history cursor and a size from 1 to 100.");
    }

    record HistoryPage(List<MessageView> items, String nextCursor) {
    }

    private record Cursor(Instant time, UUID id) {
    }
}
