package com.mindreflect.reports;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.mindreflect.moods.MoodSummaryResponse;

record ReportSnapshot(MoodSummaryResponse mood, Activity activity, Coverage coverage, Comparison comparison, List<Evidence> evidence,
                      @JsonInclude(JsonInclude.Include.NON_NULL) MonthlyMetrics month) {
    record Activity(long conversations, long messages, int activeDays) { }
    record Coverage(int moodDays, long availableInsights, long conversationsWithoutInsights, boolean incompleteInsights,
                    boolean qualitativeAvailable, boolean includesConversationActivity) { }
    record Comparison(int previousMoodDays, BigDecimal previousAverage, BigDecimal averageDifference, int minimumMoodDays,
                      int previousActiveDays, long previousConversations, long previousMessages) { }
    enum Kind { THEME, EMOTION, POSITIVE, CHALLENGE, COPING, GOAL }
    record Evidence(String ref, Kind kind, String text, int observations) {
        @Override public String toString() { return "Evidence[redacted]"; }
    }

    @Override public String toString() { return "ReportSnapshot[redacted]"; }
}
