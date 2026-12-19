package com.mindreflect.chat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

@Component
public class ConversationAnalysisSource {
    private final MessageRepository messages;

    ConversationAnalysisSource(MessageRepository messages) {
        this.messages = messages;
    }

    public List<UserMessage> recentUserMessages(UUID owner, UUID conversation, int limit) {
        return messages.analysisMessages(owner, conversation, MessageSender.USER, PageRequest.of(0, limit))
                .stream().map(Message::view)
                .map(row -> new UserMessage(row.id(), row.createdAt(), row.content())).toList();
    }

    public Optional<UUID> latestUserMessage(UUID owner, UUID conversation) {
        return messages.latestIds(owner, conversation, MessageSender.USER, PageRequest.of(0, 1)).stream().findFirst();
    }

    public record UserMessage(UUID id, Instant createdAt, String content) {
        @Override
        public String toString() {
            return "UserMessage[redacted]";
        }
    }
}
