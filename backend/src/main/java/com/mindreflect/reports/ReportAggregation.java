package com.mindreflect.reports;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mindreflect.insights.AnalysisQueryService;
import com.mindreflect.insights.AnalysisView;
import com.mindreflect.moods.MoodSummaryResponse;
import com.mindreflect.moods.MoodSummaryService;
import com.mindreflect.reports.ReportSnapshot.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.Page;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
class ReportAggregation {
    private static final int MAX_INSIGHTS = 40;
    private static final int MAX_MONTH_INSIGHTS = 80;
    private static final TypeReference<Map<String, Long>> WEEKLY_COUNTS = new TypeReference<>() { };
    private final MoodSummaryService moods;
    private final AnalysisQueryService insights;
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    ReportAggregation(MoodSummaryService moods, AnalysisQueryService insights, JdbcClient jdbc, ObjectMapper json) {
        this.moods = moods;
        this.insights = insights;
        this.jdbc = jdbc;
        this.json = json;
    }

    boolean eligible(UUID owner, ReportPeriod period, boolean allowInsights) {
        return mood(owner, period).recordedDays() > 0 || (allowInsights && activity(owner, period).messages() > 0);
    }

    Sources collect(UUID owner, ReportCadence cadence, ReportPeriod period, boolean allowInsights) {
        var previous = cadence.previous(period);
        var mood = mood(owner, period);
        var previousMood = mood(owner, previous);
        var currentActivity = allowInsights ? activity(owner, period) : ActivitySource.EMPTY;
        var previousActivity = allowInsights ? activity(owner, previous) : ActivitySource.EMPTY;
        boolean monthly = cadence == ReportCadence.MONTHLY;
        var scoped = allowInsights ? insights.scopedForReport(owner, period.lowerBound(), period.upperBound(),
                monthly ? MAX_MONTH_INSIGHTS : MAX_INSIGHTS) : Page.<AnalysisView>empty();
        var previousInsights = monthly && allowInsights
                ? insights.scopedForReport(owner, previous.lowerBound(), previous.upperBound(), MAX_MONTH_INSIGHTS)
                : Page.<AnalysisView>empty();
        var evidence = collectEvidence(scoped.getContent(), monthly ? 6 : 4);
        long available = scoped.getTotalElements();
        int minimum = cadence.comparisonMinimum();
        BigDecimal difference = mood.recordedDays() >= minimum && previousMood.recordedDays() >= minimum
                ? mood.averageMood().subtract(previousMood.averageMood()) : null;
        var coverage = new Coverage(mood.recordedDays(), available, Math.max(0, currentActivity.conversations() - available),
                currentActivity.conversations() > available || available > scoped.getNumberOfElements(), !evidence.isEmpty(), allowInsights);
        var activity = new Activity(currentActivity.conversations(), currentActivity.messages(), activeDays(mood, currentActivity.days()));
        var comparison = new Comparison(previousMood.recordedDays(), previousMood.averageMood(), difference, minimum,
                activeDays(previousMood, previousActivity.days()), previousActivity.conversations(), previousActivity.messages());
        var metrics = monthly ? MonthlyMetrics.calculate(period, mood, previousMood, currentActivity.days(),
                currentActivity.weeklyConversations(), activity, comparison, scoped, previousInsights) : null;
        var snapshot = new ReportSnapshot(mood, activity, coverage, comparison, evidence, metrics);
        var contributing = java.util.stream.Stream.concat(scoped.stream(), previousInsights.stream()).toList();
        var sourceIds = contributing.stream().map(AnalysisView::conversationId).distinct().toList();
        String fingerprint = fingerprint(snapshot, currentActivity.revision(), previousActivity.revision(),
                contributing.stream().map(row -> row.conversationId() + "/" + row.analyzedAt()).toList(), previousMood);
        return new Sources(snapshot, sourceIds, fingerprint);
    }

    private MoodSummaryResponse mood(UUID owner, ReportPeriod period) {
        return moods.summarizeInZone(owner, period.start(), period.end(), ZoneId.of(period.timezone()));
    }

    private ActivitySource activity(UUID owner, ReportPeriod period) {
        return jdbc.sql("""
                WITH activity AS (
                    SELECT m.id, m.conversation_id, CAST(m.created_at AT TIME ZONE :zone AS DATE) AS day
                    FROM messages m JOIN conversations c ON c.id = m.conversation_id
                    WHERE c.user_id = :owner AND m.sender = 'USER'
                    AND m.created_at >= :lower AND m.created_at < :upper
                )
                SELECT count(*) AS messages, count(DISTINCT conversation_id) AS conversations,
                    string_agg(DISTINCT day::text, ',' ORDER BY day::text) AS days,
                    (SELECT coalesce(jsonb_object_agg(monday, total), '{}'::JSONB)::text FROM (
                        SELECT date_trunc('week', day::timestamp)::date::text AS monday, count(DISTINCT conversation_id) AS total
                        FROM activity GROUP BY monday
                    ) counts) AS weeks,
                    encode(sha256(convert_to(coalesce(string_agg(id::text, ',' ORDER BY id), ''), 'UTF8')), 'hex') AS revision
                FROM activity
                """).param("zone", period.timezone()).param("owner", owner)
                .param("lower", java.sql.Timestamp.from(period.lowerBound())).param("upper", java.sql.Timestamp.from(period.upperBound()))
                .query((row, index) -> {
                    String days = row.getString("days");
                    return new ActivitySource(row.getLong("conversations"), row.getLong("messages"),
                            days == null ? Set.of() : Set.copyOf(Arrays.stream(days.split(",")).map(LocalDate::parse).toList()),
                            row.getString("revision"), json.readValue(row.getString("weeks"), WEEKLY_COUNTS));
                }).single();
    }

    private int activeDays(MoodSummaryResponse mood, Set<LocalDate> activity) {
        Set<LocalDate> union = new HashSet<>(activity);
        mood.dailyTrend().stream().filter(day -> day.moodScore() != null).map(MoodSummaryResponse.DailyMood::date).forEach(union::add);
        return union.size();
    }

    private List<Evidence> collectEvidence(List<AnalysisView> rows, int limit) {
        var totals = new LinkedHashMap<Key, Count>();
        for (var row : rows) {
            var data = row.insight();
            Set<Key> seen = new HashSet<>();
            add(totals, seen, Kind.THEME, data.themes());
            add(totals, seen, Kind.EMOTION, data.emotionalSignals().stream()
                    .map(signal -> signal.emotion().name().toLowerCase(Locale.ROOT)).toList());
            add(totals, seen, Kind.POSITIVE, data.positiveMoments());
            add(totals, seen, Kind.CHALLENGE, data.challenges());
            add(totals, seen, Kind.COPING, data.copingStrategies());
            add(totals, seen, Kind.GOAL, data.goals());
        }
        List<Evidence> results = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            totals.entrySet().stream().filter(entry -> entry.getKey().kind() == kind)
                    .sorted(Comparator.comparingInt((Map.Entry<Key, Count> entry) -> entry.getValue().total()).reversed()
                            .thenComparing(entry -> entry.getKey().normalized()))
                    .limit(limit).forEach(entry -> results.add(new Evidence("e" + (results.size() + 1), kind,
                            entry.getValue().display(), entry.getValue().total())));
        }
        return List.copyOf(results);
    }

    private void add(Map<Key, Count> totals, Set<Key> seen, Kind kind, List<String> labels) {
        for (String label : labels) {
            var key = new Key(kind, themeKey(label));
            if (seen.add(key)) {
                totals.compute(key, (ignored, existing) -> existing == null ? new Count(label, 1)
                        : new Count(existing.display(), existing.total() + 1));
            }
        }
    }

    static String themeKey(String label) {
        return label.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").replaceFirst("[.!?,;:]+$", "");
    }

    private String fingerprint(Object... inputs) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(inputs)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    record Sources(ReportSnapshot snapshot, List<UUID> conversations, String fingerprint) {
        boolean eligible() { return snapshot.mood().recordedDays() > 0 || snapshot.activity().messages() > 0; }
    }
    private record ActivitySource(long conversations, long messages, Set<LocalDate> days, String revision,
                                  Map<String, Long> weeklyConversations) {
        private static final ActivitySource EMPTY = new ActivitySource(0, 0, Set.of(), "", Map.of());
    }
    private record Key(Kind kind, String normalized) { }
    private record Count(String display, int total) { }
}
