package com.mindreflect.insights;

import java.util.List;

public record InsightContent(short schemaVersion, List<Signal> emotionalSignals, List<String> themes,
        List<String> positiveMoments, List<String> challenges, List<String> copingStrategies, List<String> goals,
        String summary, EvidenceQuality evidenceQuality) {

    public enum Emotion {
        JOY, SADNESS, STRESS, ANXIETY, ANGER, FRUSTRATION, CALM, HOPE, GRATITUDE, LONELINESS, OVERWHELM, NEUTRAL, OTHER
    }

    public enum Intensity { LOW, MODERATE, HIGH, UNKNOWN }

    public enum EvidenceQuality { LIMITED, MODERATE, STRONG }

    public record Signal(Emotion emotion, Intensity intensity) {
    }

    @Override
    public String toString() {
        return "InsightContent[redacted]";
    }
}
