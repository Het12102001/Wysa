package com.mindreflect.chat;

import java.util.UUID;

import com.mindreflect.web.ApiRequestException;
import com.mindreflect.analytics.OperationalAnalytics;
import org.springframework.stereotype.Service;

@Service
class ChatService {

    private final ChatStore store;
    private final ChatCapacity capacity;
    private final ChatSafetyService safety;
    private final ChatContext context;
    private final GroqClient groq;
    private final OperationalAnalytics operations;

    ChatService(ChatStore store, ChatCapacity capacity, ChatSafetyService safety, ChatContext context, GroqClient groq,
            OperationalAnalytics operations) {
        this.store = store;
        this.capacity = capacity;
        this.safety = safety;
        this.context = context;
        this.groq = groq;
        this.operations = operations;
    }

    ChatStore.Turn send(UUID owner, UUID conversation, String key, String input) {
        UUID idempotencyKey = parseKey(key);
        if (!safety.validApplicationText(input)
                || input.codePoints().allMatch(value -> Character.isWhitespace(value) || Character.isSpaceChar(value))) {
            throw new ApiRequestException(400, "INVALID_MESSAGE", "Enter valid text for your message.");
        }
        ChatStore.Prepared prepared = store.prepare(owner, conversation, idempotencyKey, input, false);
        if (prepared.replay() != null) {
            return prepared.replay();
        }
        try (var lease = capacity.claim(conversation)) {
            // Another completed send may have released its lease after our preliminary lookup.
            prepared = store.prepare(owner, conversation, idempotencyKey, input, true);
            if (prepared.replay() != null) {
                return prepared.replay();
            }
            capacity.countAttempt(owner);
            String reply;
            if (safety.imminentRisk(input)) {
                reply = ChatSafetyService.CRISIS_REPLY;
            } else {
                var request = context.build(prepared.previous(), input);
                store.checkBeforeDispatch(owner, conversation, prepared);
                // Each store call ends its transaction before this network call.
                try {
                    reply = operations.measure("CHAT", false, () -> {
                        String response = groq.complete(request);
                        if (!safety.acceptableOutput(response)) throw new RejectedOutput();
                        return response;
                    });
                } catch (RejectedOutput unsafe) {
                    reply = ChatSafetyService.SAFE_FALLBACK;
                }
            }
            return store.finish(owner, conversation, idempotencyKey, input, reply, prepared);
        }
    }

    private static final class RejectedOutput extends RuntimeException { }

    private UUID parseKey(String key) {
        try {
            UUID value = UUID.fromString(key);
            if (value.toString().equals(key)) {
                return value;
            }
        } catch (IllegalArgumentException ignored) {
            // The header must contain a canonical UUID.
        }
        throw new ApiRequestException(400, "INVALID_IDEMPOTENCY_KEY", "Send a valid Idempotency-Key UUID.");
    }
}
