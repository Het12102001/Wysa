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
import com.mindreflect.reports.WeeklySnapshot.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
class WeeklyAggregation {
    static final int MIN_COMPARISON_DAYS = 3;
    private static final int MAX_INSIGHTS = 40;
    private static final int MAX_EVIDENCE = 28;
    private final MoodSummaryService moods;
    private final AnalysisQueryService insights;
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    WeeklyAggregation(MoodSummaryService moods, AnalysisQueryService insights, JdbcClient jdbc, ObjectMapper json) {
        this.moods = moods;
        this.insights = insights;
        this.jdbc = jdbc;
        this.json = json;
    }

    boolean eligible(UUID owner, ReportPeriod period, boolean allowInsights) {
        return mood(owner, period).recordedDays() > 0 || (allowInsights && activity(owner, period).messages() > 0);
    }

    Sources collect(UUID owner, ReportPeriod period, boolean allowInsights) {
        var previous = period.previous();
        var mood = mood(owner, period);
        var previousMood = mood(owner, previous);
        var currentActivity = allowInsights ? activity(owner, period) : ActivitySource.EMPTY;
        var previousActivity = allowInsights ? activity(owner, previous) : ActivitySource.EMPTY;
        var scoped = allowInsights ? insights.scopedForReport(owner, period.lowerBound(), period.upperBound(), MAX_INSIGHTS)
                : org.springframework.data.domain.Page.<AnalysisView>empty();
        var evidence = collectEvidence(scoped.getContent());
        long available = scoped.getTotalElements();
        BigDecimal difference = mood.recordedDays() >= MIN_COMPARISON_DAYS && previousMood.recordedDays() >= MIN_COMPARISON_DAYS
                ? mood.averageMood().subtract(previousMood.averageMood()) : null;
        var coverage = new Coverage(mood.recordedDays(), available, Math.max(0, currentActivity.conversations() - available),
                currentActivity.conversations() > available || available > scoped.getNumberOfElements(), !evidence.isEmpty(), allowInsights);
        var snapshot = new WeeklySnapshot(mood, new Activity(currentActivity.conversations(), currentActivity.messages(),
                activeDays(mood, currentActivity.days())), coverage, new Comparison(previousMood.recordedDays(),
                previousMood.averageMood(), difference, MIN_COMPARISON_DAYS, activeDays(previousMood, previousActivity.days()),
                previousActivity.conversations(), previousActivity.messages()), evidence);
        var sourceIds = scoped.stream().map(AnalysisView::conversationId).toList();
        String fingerprint = fingerprint(snapshot, currentActivity.revision(), previousActivity.revision(),
                scoped.stream().map(row -> row.conversationId() + "/" + row.analyzedAt()).toList(), previousMood);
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
                    encode(sha256(convert_to(coalesce(string_agg(id::text, ',' ORDER BY id), ''), 'UTF8')), 'hex') AS revision
                FROM activity
                """).param("zone", period.timezone()).param("owner", owner)
                .param("lower", java.sql.Timestamp.from(period.lowerBound())).param("upper", java.sql.Timestamp.from(period.upperBound()))
                .query((row, index) -> {
                    String days = row.getString("days");
                    return new ActivitySource(row.getLong("conversations"), row.getLong("messages"),
                            days == null ? Set.of() : Set.copyOf(Arrays.stream(days.split(",")).map(LocalDate::parse).toList()),
                            row.getString("revision"));
                }).single();
    }

    private int activeDays(MoodSummaryResponse mood, Set<LocalDate> activity) {
        Set<LocalDate> union = new HashSet<>(activity);
        mood.dailyTrend().stream().filter(day -> day.moodScore() != null).map(MoodSummaryResponse.DailyMood::date).forEach(union::add);
        return union.size();
    }

    private List<Evidence> collectEvidence(List<AnalysisView> rows) {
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
                    .limit(4).forEach(entry -> results.add(new Evidence("e" + (results.size() + 1), kind,
                            entry.getValue().display(), entry.getValue().total())));
        }
        return results.stream().limit(MAX_EVIDENCE).toList();
    }

    private void add(Map<Key, Count> totals, Set<Key> seen, Kind kind, List<String> labels) {
        for (String label : labels) {
            var key = new Key(kind, label.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").replaceFirst("[.!?,;:]+$", ""));
            if (seen.add(key)) {
                totals.compute(key, (ignored, existing) -> existing == null ? new Count(label, 1)
                        : new Count(existing.display(), existing.total() + 1));
            }
        }
    }

    private String fingerprint(Object... inputs) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(inputs)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    record Sources(WeeklySnapshot snapshot, List<UUID> conversations, String fingerprint) {
        boolean eligible() { return snapshot.mood().recordedDays() > 0 || snapshot.activity().messages() > 0; }
    }
    private record ActivitySource(long conversations, long messages, Set<LocalDate> days, String revision) {
        private static final ActivitySource EMPTY = new ActivitySource(0, 0, Set.of(), "");
    }
    private record Key(Kind kind, String normalized) { }
    private record Count(String display, int total) { }
}
