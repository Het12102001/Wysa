package com.mindreflect.chat;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.mindreflect.web.ApiRequestException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.ObjectMapper;

@Component
public class GroqClient {

    private static final Logger LOG = LoggerFactory.getLogger(GroqClient.class);
    private static final int MAX_RESPONSE_BYTES = 65536;
    private static final List<String> STRICT_MODELS = List.of("openai/gpt-oss-120b", "openai/gpt-oss-20b");
    private final ChatProperties config;
    private final ObjectMapper json;
    private final RestClient http;
    private final Map<Structure, Object> schemas = new EnumMap<>(Structure.class);

    GroqClient(ChatProperties config, ObjectMapper json, Environment environment) throws IOException {
        this.config = config;
        this.json = json;
        URI base = URI.create(config.baseUrl());
        boolean loopback = List.of("localhost", "127.0.0.1", "[::1]").contains(base.getHost() == null ? "" : base.getHost());
        boolean localHttp = "http".equals(base.getScheme()) && loopback && !environment.acceptsProfiles(Profiles.of("prod"));
        if (environment.acceptsProfiles(Profiles.of("prod"))
                && !base.toString().replaceFirst("/+$", "").equals("https://api.groq.com/openai/v1")) {
            throw new IllegalArgumentException("Production Groq requests require the official HTTPS API origin.");
        }
        if (base.getHost() == null || (!"https".equals(base.getScheme()) && !localHttp)
                || base.getRawUserInfo() != null || base.getRawQuery() != null || base.getRawFragment() != null) {
            throw new IllegalArgumentException("GROQ_BASE_URL requires HTTPS, or loopback HTTP for local verification.");
        }
        var factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String method) throws IOException {
                super.prepareConnection(connection, method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(Duration.ofSeconds(config.connectTimeoutSeconds()));
        factory.setReadTimeout(Duration.ofSeconds(config.readTimeoutSeconds()));
        this.http = RestClient.builder().baseUrl(base.toString().replaceFirst("/+$", "")).requestFactory(factory).build();
        if (STRICT_MODELS.contains(config.model())) {
            for (Structure structure : Structure.values()) {
                try (var schema = new ClassPathResource("prompts/" + structure.name.replace('_', '-') + "-schema.json").getInputStream()) {
                    schemas.put(structure, Map.of("type", "json_schema", "json_schema",
                            Map.of("name", structure.name, "strict", true, "schema", json.readTree(schema))));
                }
            }
        }
    }

    String complete(List<ProviderMessage> messages) {
        return complete(messages, null);
    }

    public String completeJson(List<ProviderMessage> messages, Structure structure) {
        return complete(messages, structure);
    }

    private String complete(List<ProviderMessage> messages, Structure structure) {
        boolean structured = structure != null;
        if (config.apiKey() == null || config.apiKey().isBlank()) {
            throw unavailable();
        }
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", config.model());
        request.put("messages", messages);
        request.put("stream", false);
        request.put("max_completion_tokens", config.maxCompletionTokens());
        request.put("temperature", structured ? 0.1 : config.temperature());
        if (structured) {
            request.put("response_format", schemas.getOrDefault(structure, Map.of("type", "json_object")));
            if (schemas.containsKey(structure)) request.put("reasoning_effort", "low");
        }
        if (!structured && STRICT_MODELS.contains(config.model())) {
            request.put("include_reasoning", false);
        }

        long started = System.nanoTime();
        try {
            String reply = http.post().uri("/chat/completions").contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON).headers(headers -> headers.setBearerAuth(config.apiKey()))
                    .body(request).exchange((sent, response) -> read(response, structured ? 12000 : 4000));
            LOG.debug("AI provider completion succeeded after {} ms", elapsed(started));
            return reply;
        } catch (ApiRequestException failure) {
            LOG.warn("AI provider request ended after {} ms with {}", elapsed(started), failure.error().code());
            throw failure;
        } catch (RestClientException failure) {
            ApiRequestException sanitized = mapTransportFailure(failure);
            LOG.warn("AI provider request ended after {} ms with {}", elapsed(started), sanitized.error().code());
            throw sanitized;
        }
    }

    public enum Structure {
        CONVERSATION_INSIGHT("conversation_insight"), REPORT_REFLECTION("report_reflection");

        private final String name;
        Structure(String name) { this.name = name; }
    }

    private String read(ClientHttpResponse response, int maxCharacters) throws IOException {
        int status = response.getStatusCode().value();
        if (status == 429) {
            long delay = 30;
            try {
                delay = Math.clamp(Long.parseLong(response.getHeaders().getFirst("Retry-After")), 1, 120);
            } catch (NumberFormatException ignored) {
                // HTTP-date and missing values use the local retry interval.
            }
            throw new ApiRequestException(429, "AI_RATE_LIMITED", "The AI service is busy. Please try again shortly.", delay);
        }
        if (status == 408 || status == 504) {
            throw timeout();
        }
        if (status != 200) {
            LOG.warn("AI provider returned HTTP {}", status);
            throw unavailable();
        }

        byte[] body = response.getBody().readNBytes(MAX_RESPONSE_BYTES + 1);
        if (body.length == 0 || body.length > MAX_RESPONSE_BYTES) {
            throw invalidReply();
        }
        try {
            var root = json.readTree(body);
            var choices = root.path("choices");
            if (!choices.isArray() || choices.size() != 1) {
                throw invalidReply();
            }
            var choice = choices.get(0);
            var content = choice.path("message").path("content");
            if (!content.isString() || !"assistant".equals(choice.path("message").path("role").asString())
                    || !"stop".equals(choice.path("finish_reason").asString())) {
                throw invalidReply();
            }
            String reply = content.asString().strip();
            if (reply.isBlank() || reply.codePointCount(0, reply.length()) > maxCharacters) {
                throw invalidReply();
            }
            return reply;
        } catch (tools.jackson.core.JacksonException failure) {
            throw invalidReply();
        }
    }

    private ApiRequestException mapTransportFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException) {
                return timeout();
            }
        }
        return unavailable();
    }

    private long elapsed(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    private ApiRequestException invalidReply() {
        return new ApiRequestException(502, "INVALID_AI_RESPONSE", "MindReflect AI could not provide a reply. Please try again.");
    }

    private ApiRequestException unavailable() {
        return new ApiRequestException(503, "AI_SERVICE_UNAVAILABLE", "MindReflect AI is temporarily unavailable. Please try again shortly.");
    }

    private ApiRequestException timeout() {
        return new ApiRequestException(504, "AI_SERVICE_TIMEOUT", "The reply took too long. Please try again.");
    }

    public record ProviderMessage(String role, String content) {
        @Override
        public String toString() {
            return "ProviderMessage[redacted]";
        }
    }
}
