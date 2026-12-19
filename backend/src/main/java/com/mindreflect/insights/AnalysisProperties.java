package com.mindreflect.insights;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.analysis")
public record AnalysisProperties(int minWords, int maxMessages, int maxInputBytes) {
    public AnalysisProperties {
        if (minWords < 5 || minWords > 200 || maxMessages < 1 || maxMessages > 60
                || maxInputBytes < 1024 || maxInputBytes > 32768) {
            throw new IllegalArgumentException("Check the configured conversation analysis limits.");
        }
    }
}
