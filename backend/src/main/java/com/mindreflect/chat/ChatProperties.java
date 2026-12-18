package com.mindreflect.chat;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.chat")
public record ChatProperties(String apiKey, String baseUrl, String model, int connectTimeoutSeconds,
        int readTimeoutSeconds, int maxCompletionTokens, double temperature, int contextMaxMessages,
        int contextMaxCharacters, int modelContextTokens, int perMinute, int perDay, int maxConcurrent,
        int rateCapacity) {

    public ChatProperties {
        range(connectTimeoutSeconds, 1, 30, "GROQ_CONNECT_TIMEOUT_SECONDS");
        range(readTimeoutSeconds, 1, 90, "GROQ_READ_TIMEOUT_SECONDS");
        range(maxCompletionTokens, 64, 8192, "GROQ_MAX_COMPLETION_TOKENS");
        range(contextMaxMessages, 0, 60, "CHAT_CONTEXT_MAX_MESSAGES");
        range(contextMaxCharacters, 0, 64000, "CHAT_CONTEXT_MAX_CHARACTERS");
        range(modelContextTokens, 4096, 262144, "CHAT_MODEL_CONTEXT_TOKENS");
        range(perMinute, 1, 60, "CHAT_PER_MINUTE");
        range(perDay, 1, 1000, "CHAT_PER_DAY");
        range(maxConcurrent, 1, 64, "CHAT_MAX_CONCURRENT");
        range(rateCapacity, 1, 50000, "CHAT_RATE_CAPACITY");
        if (!Double.isFinite(temperature) || temperature < 0 || temperature > 2
                || model == null || !model.matches("[A-Za-z0-9._/-]{1,120}") || maxCompletionTokens + 1024 >= modelContextTokens) {
            throw new IllegalArgumentException("Check the configured Groq model, temperature, and context limits.");
        }
    }

    private static void range(int value, int min, int max, String property) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(property + " is outside the supported range.");
        }
    }

    @Override
    public String toString() {
        return "ChatProperties[redacted]";
    }
}
