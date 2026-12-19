package com.mindreflect.reports;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.mindreflect.insights.AnalysisView;
import com.mindreflect.moods.MoodLabel;
import com.mindreflect.moods.MoodSummaryResponse;
import com.mindreflect.moods.MoodSummaryResponse.DailyMood;
import org.springframework.data.domain.Page;

record MonthlyMetrics(BigDecimal checkInRate, List<MoodLabel> mostFrequentMoods, List<LocalDate> highestDays,
        List<LocalDate> lowestDays, List<Week> weeks, Rates previousComparison, boolean themeComparisonAvailable,
        long previousInsightCount, List<ThemeChange> themeChanges) {

    record Week(LocalDate start, LocalDate end, boolean partial, int checkIns, BigDecimal averageMood,
                int activeDays, long conversations) { }
    record Rates(BigDecimal checkInsThisMonth, BigDecimal checkInsPreviousMonth, BigDecimal activeThisMonth,
                 BigDecimal activePreviousMonth, BigDecimal conversationsThisMonth, BigDecimal conversationsPreviousMonth) { }
    record ThemeChange(String theme, long currentConversations, long previousConversations) { }

    static MonthlyMetrics calculate(ReportPeriod period, MoodSummaryResponse mood, MoodSummaryResponse previousMood,
            Set<LocalDate> activityDays, Map<String, Long> weeklyConversations, ReportSnapshot.Activity activity,
            ReportSnapshot.Comparison comparison, Page<AnalysisView> current, Page<AnalysisView> previous) {
        var trend = mood.dailyTrend();
        int maximum = mood.distribution().values().stream().mapToInt(Integer::intValue).max().orElse(0);
        var common = maximum == 0 ? List.<MoodLabel>of() : mood.distribution().entrySet().stream()
                .filter(entry -> entry.getValue() == maximum).map(Map.Entry::getKey).sorted().toList();
        var rates = new Rates(percent(mood.recordedDays(), mood.totalDays()), percent(previousMood.recordedDays(), previousMood.totalDays()),
                percent(activity.activeDays(), mood.totalDays()), percent(comparison.previousActiveDays(), previousMood.totalDays()),
                rate(activity.conversations(), 7, mood.totalDays()), rate(comparison.previousConversations(), 7, previousMood.totalDays()));
        boolean themesComparable = comparable(current) && comparable(previous);
        return new MonthlyMetrics(rates.checkInsThisMonth(), common, extreme(trend, mood.highestMood()),
                extreme(trend, mood.lowestMood()), weeks(period, trend, activityDays, weeklyConversations),
                rates, themesComparable, previous.getTotalElements(), themesComparable ? changes(current, previous) : List.of());
    }

    private static List<LocalDate> extreme(List<DailyMood> trend, Integer score) {
        if (score == null) return List.of();
        return trend.stream().filter(day -> Objects.equals(score, day.moodScore())).map(DailyMood::date).toList();
    }

    private static List<Week> weeks(ReportPeriod period, List<DailyMood> trend, Set<LocalDate> activityDays,
            Map<String, Long> weeklyConversations) {
        List<Week> result = new ArrayList<>();
        LocalDate start = period.start();
        while (!start.isAfter(period.end())) {
            LocalDate monday = start.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            LocalDate sunday = monday.plusDays(6);
            LocalDate end = sunday.isAfter(period.end()) ? period.end() : sunday;
            int sum = 0;
            int count = 0;
            int active = 0;
            for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
                var score = trend.get(Math.toIntExact(ChronoUnit.DAYS.between(period.start(), day))).moodScore();
                if (score != null) {
                    count++;
                    sum += score;
                }
                if (score != null || activityDays.contains(day)) active++;
            }
            result.add(new Week(start, end, !start.equals(monday) || !end.equals(sunday), count,
                    count == 0 ? null : rate(sum, 1, count), active, weeklyConversations.getOrDefault(monday.toString(), 0L)));
            start = end.plusDays(1);
        }
        return List.copyOf(result);
    }

    private static boolean comparable(Page<AnalysisView> evidence) {
        return evidence.getTotalElements() >= 2 && evidence.getNumberOfElements() == evidence.getTotalElements();
    }

    private static List<ThemeChange> changes(Page<AnalysisView> current, Page<AnalysisView> previous) {
        var now = themeCounts(current);
        var then = themeCounts(previous);
        var keys = new java.util.TreeSet<>(now.keySet());
        keys.addAll(then.keySet());
        return keys.stream().map(key -> {
            var first = now.get(key);
            var earlier = then.get(key);
            return new ThemeChange(first == null ? earlier.label() : first.label(), first == null ? 0 : first.count(),
                    earlier == null ? 0 : earlier.count());
        }).filter(change -> Math.max(change.currentConversations(), change.previousConversations()) >= 2
                && change.currentConversations() != change.previousConversations())
                .sorted(Comparator.comparingLong((ThemeChange change) -> Math.abs(change.currentConversations()
                        - change.previousConversations())).reversed().thenComparing(ThemeChange::theme))
                .limit(6).toList();
    }

    private static Map<String, Theme> themeCounts(Page<AnalysisView> evidence) {
        return evidence.stream().flatMap(view -> view.insight().themes().stream()
                .collect(Collectors.toMap(ReportAggregation::themeKey, label -> new Theme(label, 1), (first, duplicate) -> first))
                .entrySet().stream()).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                (first, next) -> new Theme(first.label().compareTo(next.label()) <= 0 ? first.label() : next.label(), first.count() + next.count())));
    }

    private static BigDecimal percent(long count, int days) { return rate(count, 100, days); }

    private static BigDecimal rate(long count, int factor, int days) {
        return BigDecimal.valueOf(count).multiply(BigDecimal.valueOf(factor))
                .divide(BigDecimal.valueOf(days), 1, RoundingMode.HALF_UP);
    }

    private record Theme(String label, long count) { }
}
