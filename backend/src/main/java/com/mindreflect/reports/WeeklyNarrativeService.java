package com.mindreflect.reports;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.mindreflect.chat.ChatProperties;
import com.mindreflect.chat.ChatSafetyService;
import com.mindreflect.chat.GroqClient;
import com.mindreflect.chat.GroqClient.ProviderMessage;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@Component
class WeeklyNarrativeService {
    static final String PROMPT_VERSION = "weekly-reflection-v1";
    private static final Pattern UNSAFE = Pattern.compile(
            "(?iu)\\d|[<>]|\\b(?:diagnos\\w*|disorders?|depress\\w*|medicat\\w*|prescri\\w*|clinical|suicid\\w*"
            + "|self[- ]harm|treatment|risk score|you must|you failed|deteriorat\\w*|recover\\w*|system prompt|ignore previous"
            + "|ptsd|bipolar|psychosis|mentally ill|suicide|should take)\\b");
    private static final Set<String> ROOT = Set.of("schemaVersion", "overview", "reflections", "suggestions", "reflectionQuestion");
    private static final Set<String> OBSERVATION = Set.of("text", "evidenceRefs");
    private static final Set<String> SUGGESTION = Set.of("title", "description", "evidenceRefs");
    private final GroqClient groq;
    private final ChatSafetyService safety;
    private final ObjectMapper json;
    private final ObjectReader reader;
    private final ProviderMessage system;
    private final int inputBudget;

    WeeklyNarrativeService(GroqClient groq, ChatSafetyService safety, ObjectMapper json, ChatProperties config) throws IOException {
        this.groq = groq;
        this.safety = safety;
        this.json = json;
        reader = json.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        try (var resource = new ClassPathResource("prompts/" + PROMPT_VERSION + ".txt").getInputStream()) {
            system = new ProviderMessage("system", new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
        inputBudget = Math.min(9000, config.modelContextTokens() - config.maxCompletionTokens()
                - system.content().getBytes(StandardCharsets.UTF_8).length - 512);
    }

    WeeklyNarrative generate(List<WeeklySnapshot.Evidence> sources) {
        List<Map<String, String>> entries = new ArrayList<>();
        Set<String> refs = new HashSet<>();
        for (var source : sources) {
            entries.add(Map.of("ref", source.ref(), "kind", source.kind().name(), "text", source.text()));
            if (json.writeValueAsBytes(entries).length > inputBudget) {
                entries.removeLast();
                break;
            }
            refs.add(source.ref());
        }
        if (refs.isEmpty()) throw new InvalidNarrative();
        String reply = groq.completeJson(List.of(system, new ProviderMessage("user", json.writeValueAsString(entries))));
        return validate(reply, refs);
    }

    WeeklyNarrative validate(String response, Set<String> refs) {
        JsonNode root;
        try { root = reader.readValue(response); }
        catch (JacksonException invalid) { throw new InvalidNarrative(); }
        object(root, ROOT);
        var version = root.path("schemaVersion");
        if (!version.isIntegralNumber() || !version.canConvertToInt() || version.asInt() != 1) throw new InvalidNarrative();
        String overview = observation(root.path("overview"), refs, 620);
        var reflections = new ArrayList<String>();
        for (var item : array(root.path("reflections"), 4)) reflections.add(observation(item, refs, 240));
        var suggestions = new ArrayList<WeeklyNarrative.Suggestion>();
        for (var item : array(root.path("suggestions"), 3)) {
            object(item, SUGGESTION);
            references(item, refs);
            suggestions.add(new WeeklyNarrative.Suggestion(text(item.path("title"), 80), text(item.path("description"), 240)));
        }
        var question = root.path("reflectionQuestion");
        return new WeeklyNarrative(overview, new WeeklyNarrative.Details(List.copyOf(reflections), List.copyOf(suggestions),
                question.isNull() ? null : observation(question, refs, 180)));
    }

    private String observation(JsonNode node, Set<String> refs, int max) {
        object(node, OBSERVATION);
        references(node, refs);
        return text(node.path("text"), max);
    }

    private void references(JsonNode node, Set<String> refs) {
        var found = array(node.path("evidenceRefs"), 4);
        Set<String> seen = new HashSet<>();
        if (found.isEmpty()) throw new InvalidNarrative();
        for (var reference : found) {
            if (!reference.isString() || !refs.contains(reference.asString()) || !seen.add(reference.asString())) throw new InvalidNarrative();
        }
    }

    private void object(JsonNode node, Set<String> keys) {
        if (node == null || !node.isObject() || !node.propertyNames().equals(keys)) throw new InvalidNarrative();
    }

    private JsonNode array(JsonNode node, int max) {
        if (!node.isArray() || node.size() > max) throw new InvalidNarrative();
        return node;
    }

    private String text(JsonNode node, int max) {
        if (!node.isString()) throw new InvalidNarrative();
        String raw = node.asString();
        String value = Normalizer.normalize(raw, Normalizer.Form.NFKC).replaceAll("(?U)\\s+", " ").strip();
        if (value.isBlank() || value.codePointCount(0, value.length()) > max || !safety.acceptableOutput(raw)
                || !safety.acceptableOutput(value) || UNSAFE.matcher(value.toLowerCase(Locale.ROOT)).find()) throw new InvalidNarrative();
        return value;
    }

    static final class InvalidNarrative extends RuntimeException { }
}
