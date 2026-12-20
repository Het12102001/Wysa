package com.mindreflect.chat;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import com.mindreflect.consent.ConsentService;
import com.mindreflect.analytics.ProductAnalytics;
import com.mindreflect.conversations.ConversationService;
import com.mindreflect.conversations.ConversationStatus;
import com.mindreflect.conversations.ConversationView;
import com.mindreflect.web.ApiRequestException;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class ChatStore {

    private static final DateTimeFormatter TITLE_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
            .withZone(ZoneOffset.UTC);

    private final ConversationService conversations;
    private final MessageRepository messages;
    private final ConsentService consent;
    private final EntityManager entityManager;
    private final ChatProperties config;
    private final Clock clock;
    private final ProductAnalytics analytics;

    ChatStore(ConversationService conversations, MessageRepository messages, ConsentService consent,
            EntityManager entityManager, ChatProperties config, Clock clock, ProductAnalytics analytics) {
        this.conversations = conversations;
        this.messages = messages;
        this.consent = consent;
        this.entityManager = entityManager;
        this.config = config;
        this.clock = clock;
        this.analytics = analytics;
    }

    @Transactional(readOnly = true)
    Prepared prepare(UUID owner, UUID id, UUID key, String input, boolean loadHistory) {
        var conversation = active(owner, id);
        var authorization = consent.requireAiAuthorization(owner);
        Turn replay = replay(id, key, input);
        List<MessageView> previous = loadHistory && replay == null && config.contextMaxMessages() > 0
                ? messages.recent(id, PageRequest.of(0, config.contextMaxMessages() + 1))
                        .stream().map(Message::view).toList()
                : List.of();
        return new Prepared(conversation, authorization, previous, replay);
    }

    @Transactional(readOnly = true)
    void checkBeforeDispatch(UUID owner, UUID id, Prepared prepared) {
        verifySnapshot(owner, id, prepared);
    }

    @Transactional
    Turn finish(UUID owner, UUID id, UUID key, String input, String reply, Prepared prepared) {
        conversations.lockAccount(owner);
        var current = active(owner, id);
        verifyAuthorization(owner, prepared);
        Turn prior = replay(id, key, input);
        if (prior != null) {
            return prior;
        }
        verifyRevision(current, prepared);

        var last = messages.recent(id, PageRequest.of(0, 1));
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!last.isEmpty() && !last.getFirst().view().createdAt().isBefore(now)) {
            now = last.getFirst().view().createdAt().plus(1, ChronoUnit.MICROS);
        }

        var user = new Message(messageId(id, key, MessageSender.USER), id, MessageSender.USER, input, now);
        var assistant = new Message(messageId(id, key, MessageSender.ASSISTANT), id, MessageSender.ASSISTANT,
                reply, now.plus(1, ChronoUnit.MICROS));
        entityManager.persist(user);
        entityManager.persist(assistant);
        String title = current.title();
        if (last.isEmpty() && ConversationService.DEFAULT_TITLE.equals(title) && current.createdAt().equals(current.updatedAt())) {
            title = "Reflection · " + TITLE_DATE.format(now);
        }
        // The bulk update flushes the two inserts and fires the database timestamp trigger.
        conversations.revise(owner, id, title, current.status());
        analytics.action(owner, ProductAnalytics.Feature.CHAT);
        return new Turn(id, user.view(), assistant.view());
    }

    private void verifySnapshot(UUID owner, UUID id, Prepared prepared) {
        var current = active(owner, id);
        verifyAuthorization(owner, prepared);
        verifyRevision(current, prepared);
    }

    private void verifyAuthorization(UUID owner, Prepared prepared) {
        if (!consent.requireAiAuthorization(owner).equals(prepared.authorization())) {
            throw new ApiRequestException(403, "CONSENT_REQUIRED", "AI permissions changed. Review your settings before sending again.");
        }
    }

    private void verifyRevision(ConversationView current, Prepared prepared) {
        if (!Objects.equals(current.updatedAt(), prepared.conversation().updatedAt())) {
            throw new ApiRequestException(409, "CONVERSATION_CHANGED", "The conversation changed. Try sending your message again.");
        }
    }

    private ConversationView active(UUID owner, UUID id) {
        var conversation = conversations.get(owner, id);
        if (conversation.status() != ConversationStatus.ACTIVE) {
            throw new ApiRequestException(409, "CONVERSATION_ARCHIVED", "Restore this conversation before sending a message.");
        }
        return conversation;
    }

    private Turn replay(UUID id, UUID key, String input) {
        UUID userId = messageId(id, key, MessageSender.USER);
        UUID assistantId = messageId(id, key, MessageSender.ASSISTANT);
        var saved = messages.findByConversationIdAndIdIn(id, List.of(userId, assistantId));
        if (saved.isEmpty()) {
            return null;
        }
        var user = saved.stream().map(Message::view).filter(message -> message.id().equals(userId)).findFirst();
        var assistant = saved.stream().map(Message::view).filter(message -> message.id().equals(assistantId)).findFirst();
        if (user.isPresent() && assistant.isPresent() && user.get().sender() == MessageSender.USER
                && assistant.get().sender() == MessageSender.ASSISTANT && user.get().content().equals(input)) {
            return new Turn(id, user.get(), assistant.get());
        }
        throw new ApiRequestException(409, "IDEMPOTENCY_CONFLICT", "This message key was already used.");
    }

    private UUID messageId(UUID conversation, UUID key, MessageSender role) {
        byte[] input = ByteBuffer.allocate(34).put((byte) 1)
                .putLong(conversation.getMostSignificantBits()).putLong(conversation.getLeastSignificantBits())
                .putLong(key.getMostSignificantBits()).putLong(key.getLeastSignificantBits())
                .put((byte) (role == MessageSender.USER ? 1 : 2)).array();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input);
            digest[6] = (byte) ((digest[6] & 0x0f) | 0x80);
            digest[8] = (byte) ((digest[8] & 0x3f) | 0x80);
            var bytes = ByteBuffer.wrap(digest);
            return new UUID(bytes.getLong(), bytes.getLong());
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable.", failure);
        }
    }

    record Prepared(ConversationView conversation, ConsentService.AiAuthorization authorization,
                    List<MessageView> previous, Turn replay) {
    }

    record Turn(UUID conversationId, MessageView userMessage, MessageView assistantMessage) {
    }
}
