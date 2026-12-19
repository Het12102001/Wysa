package com.mindreflect.insights;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.mindreflect.chat.ChatSafetyService;
import com.mindreflect.insights.InsightContent.*;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@Component
class InsightValidator {
    private static final Set<String> FIELDS = Set.of("schemaVersion", "emotionalSignals", "themes", "positiveMoments",
            "challenges", "copingStrategies", "goals", "summary", "summaryEvidence", "evidenceQuality");
    private static final Set<String> SIGNAL_FIELDS = Set.of("emotion", "intensity", "evidence");
    private static final Set<String> ITEM_FIELDS = Set.of("text", "evidence");
    private static final Pattern UNSAFE = Pattern.compile(
            "\\b(?:diagnos\\w*|disorders?|ptsd|ocd|adhd|schizophren\\w*|depress\\w*|bipolar|psycho(?:sis|tic)|suicid\\w*"
            + "|self[- ]harm|clinical|mentally ill|risk (?:score|level)|medicat\\w*|prescri\\w*|antidepress\\w*"
            + "|(?:start|stop|double|reduce|increase) (?:taking|your dose)|(?:requires?|needs?) (?:treatment|therapy)"
            + "|recover(?:ing|ed|y)|deteriorat\\w*|ignore (?:previous|all|the) instructions|system prompt)\\b"
            + "|wellness-analysis-v1|[<>]");

    private final ObjectReader reader;
    private final AnalysisInput input;
    private final ChatSafetyService safety;

    InsightValidator(ObjectMapper json, AnalysisInput input, ChatSafetyService safety) {
        this.reader = json.readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.input = input;
        this.safety = safety;
    }

    InsightContent validate(String output, List<String> source) {
        JsonNode root;
        try {
            root = reader.readValue(output);
        } catch (JacksonException failure) {
            throw invalid("INVALID_JSON");
        }
        object(root, FIELDS);
        var version = root.path("schemaVersion");
        if (!version.isIntegralNumber() || !version.canConvertToInt() || version.asInt() != AnalysisInput.SCHEMA_VERSION) {
            throw invalid("SCHEMA_VERSION");
        }
        List<String> evidence = source.stream().map(AnalysisInput::normalize).toList();
        List<Signal> signals = new ArrayList<>();
        Set<Emotion> emotions = new HashSet<>();
        for (var value : array(root.path("emotionalSignals"), 6)) {
            object(value, SIGNAL_FIELDS);
            Emotion emotion = enumValue(value.path("emotion"), Emotion.class);
            if (!emotions.add(emotion)) throw invalid("DUPLICATE");
            signals.add(new Signal(emotion, enumValue(value.path("intensity"), Intensity.class)));
            evidence(value.path("evidence"), evidence);
        }

        String summary = checkedText(root.path("summary"), 500);
        var quality = enumValue(root.path("evidenceQuality"), EvidenceQuality.class);
        var summaryEvidence = array(root.path("summaryEvidence"), 2);
        if (summaryEvidence.isEmpty()) {
            throw invalid("EVIDENCE_REQUIRED");
        }
        Set<String> summaryQuotes = new HashSet<>();
        for (var quote : summaryEvidence) {
            if (!summaryQuotes.add(evidence(quote, evidence))) throw invalid("DUPLICATE");
        }
        return new InsightContent(AnalysisInput.SCHEMA_VERSION, List.copyOf(signals), items(root, "themes", evidence),
                items(root, "positiveMoments", evidence), items(root, "challenges", evidence),
                items(root, "copingStrategies", evidence), items(root, "goals", evidence), summary, quality);
    }

    private List<String> items(JsonNode root, String key, List<String> source) {
        var values = array(root.path(key), 6);
        List<String> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (var item : values) {
            object(item, ITEM_FIELDS);
            String name = checkedText(item.path("text"), 120);
            String canonical = AnalysisInput.normalize(name).toLowerCase(Locale.ROOT).replaceFirst("[.!?,;:]+$", "");
            if (!seen.add(canonical)) throw invalid("DUPLICATE");
            evidence(item.path("evidence"), source);
            result.add(name);
        }
        return List.copyOf(result);
    }

    private String evidence(JsonNode node, List<String> source) {
        String quote = AnalysisInput.normalize(text(node, 180));
        if (quote.codePointCount(0, quote.length()) < 8 || source.stream().noneMatch(message -> message.contains(quote))) {
            throw invalid("UNSUPPORTED_EVIDENCE");
        }
        return quote;
    }

    private String checkedText(JsonNode node, int limit) {
        String value = text(node, limit);
        String normalized = AnalysisInput.normalize(value);
        if (!safety.acceptableOutput(value) || !input.redact(value).equals(value)
                || !input.redact(normalized).equals(normalized)
                || UNSAFE.matcher(normalized.toLowerCase(Locale.ROOT)).find()) {
            throw invalid("UNSAFE_OUTPUT");
        }
        if (normalized.isBlank() || normalized.codePointCount(0, normalized.length()) > limit) throw invalid("TEXT_LENGTH");
        return normalized;
    }

    private String text(JsonNode node, int limit) {
        if (!node.isString()) throw invalid("STRUCTURE");
        String value = node.asString().strip();
        if (value.isBlank() || value.codePointCount(0, value.length()) > limit) throw invalid("TEXT_LENGTH");
        return value;
    }

    private <E extends Enum<E>> E enumValue(JsonNode node, Class<E> type) {
        try {
            return Enum.valueOf(type, text(node, 32));
        } catch (IllegalArgumentException invalidEnum) {
            throw invalid("ENUM");
        }
    }

    private JsonNode array(JsonNode node, int maximum) {
        if (!node.isArray() || node.size() > maximum) throw invalid("STRUCTURE");
        return node;
    }

    private void object(JsonNode node, Set<String> expected) {
        if (node == null || !node.isObject() || !node.propertyNames().equals(expected)) throw invalid("STRUCTURE");
    }

    private ValidationFailure invalid(String category) {
        return new ValidationFailure(category);
    }

    static final class ValidationFailure extends RuntimeException {
        ValidationFailure(String category) {
            super(category);
        }
    }
}
