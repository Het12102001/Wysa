package com.mindreflect.chat;

import java.time.Instant;
import java.util.UUID;

record MessageView(UUID id, MessageSender sender, String content, Instant createdAt) {
    @Override
    public String toString() {
        return "MessageView[redacted]";
    }
}
