package com.mindreflect.moods;

public enum MoodLabel {
    VERY_LOW, LOW, NEUTRAL, GOOD, VERY_GOOD;

    private static final MoodLabel[] BY_SCORE = values();

    static MoodLabel fromScore(int score) {
        return BY_SCORE[score - 1];
    }
}
