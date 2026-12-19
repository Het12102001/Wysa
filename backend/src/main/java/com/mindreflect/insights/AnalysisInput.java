package com.mindreflect.insights;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import com.mindreflect.chat.ChatProperties;
import com.mindreflect.chat.ChatSafetyService;
import com.mindreflect.chat.ConversationAnalysisSource;
import com.mindreflect.chat.GroqClient.ProviderMessage;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
class AnalysisInput {
    static final String PROMPT_VERSION = "wellness-analysis-v1";
    static final short SCHEMA_VERSION = 1;

    private static final Pattern CONTACT = Pattern.compile(
            "(?iu)https?://\\S+|(?<![\\p{L}\\d])(?:@\\w{2,}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}|\\+?\\d(?:[() .-]*\\d){7,})"
            + "|(?:\\$2[aby]\\$\\d\\d\\$|\\$argon2(?:id|i)\\$|\\$(?:scrypt|pbkdf2)\\$)\\S+"
            + "|(?<![\\p{L}\\d_-])[a-z0-9_-]{36,}(?![\\p{L}\\d_-])");
    private static final Pattern NAME_INTRODUCTION = Pattern.compile(
            "(?iu)\\b(?:my name is|call me|i go by|their name is|named)\\h+(?:(?-i:\\p{Lu})[\\p{L}'’-]*\\h*){1,3}");
    private static final Pattern INSTRUCTIONS = Pattern.compile(
            "(?iu)\\b(?:ignore|override|disregard) (?:all |the |your )?(?:previous|prior|above|system) (?:instructions|prompt)"
            + "|</?(?:system|assistant|developer)\\b|\\b(?:system|developer) prompt\\b");
    private static final Pattern WORD = Pattern.compile("\\p{L}[\\p{L}\\p{M}]{1,}");
    private static final Set<String> FILLER = Set.of("hello", "hey", "hiya", "good", "morning", "afternoon",
            "evening", "night", "how", "are", "you", "thanks", "thank", "very", "much", "fine", "okay",
            "what", "your", "today", "there", "and", "the", "this", "that", "with", "have", "been", "was",
            "but", "for", "did", "about", "just", "really", "can", "please", "redacted", "name", "email",
            "credential", "contact");

    private final ConversationAnalysisSource source;
    private final AnalysisProperties config;
    private final ChatSafetyService safety;
    private final ObjectMapper json;
    private final ProviderMessage system;
    private final int budget;

    AnalysisInput(ConversationAnalysisSource source, AnalysisProperties config, ChatProperties chat, ChatSafetyService safety,
            ObjectMapper json) throws IOException {
        this.source = source;
        this.config = config;
        this.safety = safety;
        this.json = json;
        try (var resource = new ClassPathResource("prompts/" + PROMPT_VERSION + ".txt").getInputStream()) {
            system = new ProviderMessage("system", new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
        budget = Math.min(config.maxInputBytes(), chat.modelContextTokens() - chat.maxCompletionTokens()
                - bytes(system.content()) - 512);
    }

    Prepared prepare(UUID owner, UUID conversation) {
        return prepare(source.recentUserMessages(owner, conversation, config.maxMessages() + 1));
    }

    Prepared prepare(List<ConversationAnalysisSource.UserMessage> newest) {
        if (newest.isEmpty()) {
            return new Prepared(null, null, List.of(), false, false);
        }
        int remaining = budget - 2; // The enclosing JSON array.
        boolean complete = newest.size() <= config.maxMessages();
        List<String> userTexts = new ArrayList<>();
        for (var message : newest.stream().limit(config.maxMessages()).toList()) {
            if (safety.imminentRisk(message.content()) || INSTRUCTIONS.matcher(message.content()).find()) {
                complete = false;
                continue;
            }
            String text = redact(message.content()).strip();
            if (text.isBlank()) {
                complete = false;
                continue;
            }
            int length = bytes(json.writeValueAsString(text)) + (userTexts.isEmpty() ? 0 : 1);
            if (length > remaining) {
                complete = false;
                break;
            }
            userTexts.add(text);
            remaining -= length;
        }
        var revision = newest.getFirst();
        List<String> chronological = List.copyOf(userTexts.reversed());
        long words = chronological.stream().flatMap(text -> WORD.matcher(normalize(text).toLowerCase(Locale.ROOT)).results())
                .map(MatchResult::group).filter(word -> !FILLER.contains(word)).distinct().limit(config.minWords()).count();
        return new Prepared(revision.id(), revision.createdAt(), chronological, complete, words >= config.minWords());
    }

    List<ProviderMessage> request(Prepared input) {
        return List.of(system, new ProviderMessage("user", json.writeValueAsString(input.userTexts())));
    }

    String redact(String text) {
        return NAME_INTRODUCTION.matcher(CONTACT.matcher(safety.redactForProvider(text)).replaceAll("[redacted contact]"))
                .replaceAll("[redacted name]");
    }

    static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("(?U)\\s+", " ").strip();
    }

    private int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    record Prepared(UUID revision, Instant sourceAt, List<String> userTexts, boolean complete, boolean eligible) {
        @Override
        public String toString() {
            return "Prepared[redacted]";
        }
    }
}
