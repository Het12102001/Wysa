package com.mindreflect.reports;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.EnumMap;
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
class ReportNarrativeService {
    private static final Pattern UNSAFE = Pattern.compile(
            "(?iu)\\d|[<>]|\\b(?:diagnos\\w*|disorders?|depress\\w*|medicat\\w*|prescri\\w*|clinical|suicid\\w*"
            + "|self[- ]harm|treatment|risk score|you must|you failed|deteriorat\\w*|recover\\w*|system prompt|ignore previous"
            + "|ptsd|bipolar|psychosis|mentally ill|suicide|should take)\\b");
    private static final Set<String> ROOT = Set.of("schemaVersion", "overview", "reflections", "suggestions", "reflectionQuestion");
    private static final Set<String> OBSERVATION = Set.of("text", "evidenceRefs");
    private static final Set<String> SUGGESTION = Set.of("title", "description", "evidenceRefs");
    private static final Pattern INSTRUCTION = Pattern.compile(
            "(?iu)\\b(?:ignore|override|disregard) (?:all |the |your )?(?:previous|prior|above|system) (?:instructions|prompt)"
            + "|\\b(?:system|developer) prompt\\b|</?(?:system|assistant|developer)\\b");
    private static final Pattern RECURRING = Pattern.compile("(?iu)\\b(?:recurr\\w*|often|frequently|repeated\\w*)\\b");
    private final GroqClient groq;
    private final ChatSafetyService safety;
    private final ObjectMapper json;
    private final ObjectReader reader;
    private final Map<ReportCadence, ProviderMessage> prompts = new EnumMap<>(ReportCadence.class);
    private final int contextBudget;

    ReportNarrativeService(GroqClient groq, ChatSafetyService safety, ObjectMapper json, ChatProperties config) throws IOException {
        this.groq = groq;
        this.safety = safety;
        this.json = json;
        reader = json.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        for (var cadence : ReportCadence.values()) {
            try (var resource = new ClassPathResource("prompts/" + cadence.promptVersion() + ".txt").getInputStream()) {
                prompts.put(cadence, new ProviderMessage("system", new String(resource.readAllBytes(), StandardCharsets.UTF_8)));
            }
        }
        contextBudget = config.modelContextTokens() - config.maxCompletionTokens() - 512;
    }

    ReportNarrative generate(ReportCadence cadence, List<ReportSnapshot.Evidence> sources) {
        var system = prompts.get(cadence);
        var inputBudget = Math.min(9000, contextBudget - system.content().getBytes(StandardCharsets.UTF_8).length);
        List<Map<String, String>> entries = new ArrayList<>();
        Set<String> refs = new HashSet<>();
        Set<String> recurringRefs = new HashSet<>();
        for (var source : sources) {
            String text = safety.redactForProvider(source.text());
            if (INSTRUCTION.matcher(normalize(text)).find()) continue;
            String kind = source.kind().name();
            boolean recurring = source.kind() == ReportSnapshot.Kind.THEME && source.observations() >= 2;
            if (cadence == ReportCadence.MONTHLY && source.kind() == ReportSnapshot.Kind.THEME) {
                kind = recurring ? "RECURRING_THEME" : "SINGLE_THEME";
            }
            entries.add(Map.of("ref", source.ref(), "kind", kind, "text", text));
            if (json.writeValueAsBytes(entries).length > inputBudget) {
                entries.removeLast();
                break;
            }
            refs.add(source.ref());
            if (recurring) recurringRefs.add(source.ref());
        }
        if (refs.isEmpty()) throw new InvalidNarrative();
        String reply = groq.completeJson(List.of(system, new ProviderMessage("user", json.writeValueAsString(entries))),
                GroqClient.Structure.REPORT_REFLECTION);
        return validate(cadence, reply, refs, recurringRefs);
    }

    ReportNarrative validate(String response, Set<String> refs) {
        return validate(ReportCadence.WEEKLY, response, refs, Set.of());
    }

    ReportNarrative validate(ReportCadence cadence, String response, Set<String> refs, Set<String> recurringRefs) {
        JsonNode root;
        try { root = reader.readValue(response); }
        catch (JacksonException invalid) { throw new InvalidNarrative(); }
        object(root, ROOT);
        var version = root.path("schemaVersion");
        if (!version.isIntegralNumber() || !version.canConvertToInt() || version.asInt() != 1) throw new InvalidNarrative();
        var recurring = cadence == ReportCadence.MONTHLY ? recurringRefs : refs;
        String overview = observation(root.path("overview"), refs, recurring, 620);
        var reflections = new ArrayList<String>();
        for (var item : array(root.path("reflections"), 4)) reflections.add(observation(item, refs, recurring, 240));
        var suggestions = new ArrayList<ReportNarrative.Suggestion>();
        for (var item : array(root.path("suggestions"), 3)) {
            object(item, SUGGESTION);
            String title = text(item.path("title"), 80);
            String description = text(item.path("description"), 240);
            references(item, refs, recurring, title + " " + description);
            suggestions.add(new ReportNarrative.Suggestion(title, description));
        }
        if (cadence == ReportCadence.MONTHLY && suggestions.size() == 1) throw new InvalidNarrative();
        var question = root.path("reflectionQuestion");
        return new ReportNarrative(overview, new ReportNarrative.Details(List.copyOf(reflections), List.copyOf(suggestions),
                question.isNull() ? null : observation(question, refs, recurring, 180)));
    }

    private String observation(JsonNode node, Set<String> refs, Set<String> recurring, int max) {
        object(node, OBSERVATION);
        String text = text(node.path("text"), max);
        references(node, refs, recurring, text);
        return text;
    }

    private void references(JsonNode node, Set<String> refs, Set<String> recurring, String text) {
        var found = array(node.path("evidenceRefs"), 4);
        Set<String> seen = new HashSet<>();
        if (found.isEmpty()) throw new InvalidNarrative();
        for (var reference : found) {
            if (!reference.isString() || !refs.contains(reference.asString()) || !seen.add(reference.asString())) throw new InvalidNarrative();
        }
        if (RECURRING.matcher(text).find() && seen.stream().noneMatch(recurring::contains)) throw new InvalidNarrative();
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
        String value = normalize(raw);
        if (value.isBlank() || value.codePointCount(0, value.length()) > max || !safety.acceptableOutput(raw)
                || !safety.acceptableOutput(value) || UNSAFE.matcher(value.toLowerCase(Locale.ROOT)).find()) throw new InvalidNarrative();
        return value;
    }

    private String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).replaceAll("(?U)\\s+", " ").strip();
    }

    static final class InvalidNarrative extends RuntimeException { }
}
