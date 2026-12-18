package com.mindreflect.conversations;

import java.time.Instant;
import java.util.UUID;

public record ConversationView(UUID id, String title, ConversationStatus status, Instant createdAt, Instant updatedAt) {
}
