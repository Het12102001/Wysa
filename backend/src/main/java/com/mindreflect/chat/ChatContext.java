package com.mindreflect.chat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.mindreflect.chat.GroqClient.ProviderMessage;
import com.mindreflect.web.ApiRequestException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
class ChatContext {

    private static final int FRAME_BUDGET = 32;
    private static final int REQUEST_MARGIN = 256;
    private final ChatProperties config;
    private final ChatSafetyService safety;
    private final ProviderMessage system;

    ChatContext(ChatProperties config, ChatSafetyService safety) throws IOException {
        this.config = config;
        this.safety = safety;
        try (var resource = new ClassPathResource("prompts/wellness-prompt-v1.txt").getInputStream()) {
            this.system = new ProviderMessage("system", new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    List<ProviderMessage> build(List<MessageView> newestFirst, String input) {
        var current = new ProviderMessage("user", safety.redactForProvider(input));
        int remaining = config.modelContextTokens() - config.maxCompletionTokens() - REQUEST_MARGIN
                - cost(system.content()) - cost(current.content());
        if (remaining < 0) {
            throw new ApiRequestException(400, "CHAT_CONTEXT_TOO_LARGE", "Shorten your message and try again.");
        }

        int characters = config.contextMaxCharacters();
        List<ProviderMessage> recent = new ArrayList<>();
        for (int index = 0; index + 1 < newestFirst.size() && recent.size() + 2 <= config.contextMaxMessages();) {
            MessageView assistant = newestFirst.get(index);
            MessageView user = newestFirst.get(index + 1);
            if (assistant.sender() != MessageSender.ASSISTANT || user.sender() != MessageSender.USER) {
                index += 1;
                continue;
            }
            if (safety.imminentRisk(user.content())) {
                index += 2;
                continue;
            }
            String answer = safety.redactForProvider(assistant.content());
            String question = safety.redactForProvider(user.content());
            int pairCharacters = answer.codePointCount(0, answer.length()) + question.codePointCount(0, question.length());
            int pairCost = cost(answer) + cost(question);
            if (pairCharacters > characters || pairCost > remaining) {
                break;
            }
            characters -= pairCharacters;
            remaining -= pairCost;
            recent.add(new ProviderMessage("assistant", answer));
            recent.add(new ProviderMessage("user", question));
            index += 2;
        }
        List<ProviderMessage> result = new ArrayList<>(recent.size() + 2);
        result.add(system);
        result.addAll(recent.reversed());
        result.add(current);
        return result;
    }

    private int cost(String text) {
        // UTF-8 bytes plus framing provide a conservative budget for Groq's byte-based tokenizers.
        return text.getBytes(StandardCharsets.UTF_8).length + FRAME_BUDGET;
    }
}
