package com.mindreflect.moods;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mindreflect.preferences.PreferencesService;
import com.mindreflect.web.ApiRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MoodSummaryService {

    private final MoodEntryRepository entries;
    private final PreferencesService preferences;
    private final Clock clock;

    MoodSummaryService(MoodEntryRepository entries, PreferencesService preferences, Clock clock) {
        this.entries = entries;
        this.preferences = preferences;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public MoodSummaryResponse summarize(UUID authorizedUser, LocalDate start, LocalDate end) {
        ZoneId zone = ZoneId.of(preferences.get(authorizedUser).timezone());
        return summarizeInZone(authorizedUser, start, end, zone);
    }

    @Transactional(readOnly = true)
    public MoodSummaryResponse summarizeInZone(UUID authorizedUser, LocalDate start, LocalDate end, ZoneId zone) {
        return calculate(authorizedUser, new MoodPeriod(start, end), zone, LocalDate.ofInstant(clock.instant(), zone));
    }

    @Transactional(readOnly = true)
    MoodSummaryResponse recentOrRange(UUID ownerId, String from, String to) {
        ZoneId zone = ZoneId.of(preferences.get(ownerId).timezone());
        LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
        return calculate(ownerId, MoodPeriod.resolve(from, to, today, 7), zone, today);
    }

    private MoodSummaryResponse calculate(UUID ownerId, MoodPeriod period, ZoneId zone, LocalDate today) {
        if (period.start().isAfter(today)) {
            throw new ApiRequestException(400, "FUTURE_MOOD_PERIOD", "Choose a period that includes today or an earlier date.");
        }

        LocalDate eligibleEnd = today.isBefore(period.end()) ? today : period.end();
        int eligibleDays = new MoodPeriod(period.start(), eligibleEnd).days();
        Map<LocalDate, Integer> scores = new HashMap<>();
        entries.recordedDays(ownerId, period.start(), eligibleEnd)
                .forEach(row -> scores.put(row.getDate(), (int) row.getScore()));

        Map<MoodLabel, Integer> distribution = new EnumMap<>(MoodLabel.class);
        for (MoodLabel label : MoodLabel.values()) {
            distribution.put(label, 0);
        }
        int sum = 0;
        int highest = 0;
        int lowest = 6;
        for (int score : scores.values()) {
            distribution.merge(MoodLabel.fromScore(score), 1, Integer::sum);
            sum += score;
            highest = Math.max(highest, score);
            lowest = Math.min(lowest, score);
        }
        List<MoodSummaryResponse.DailyMood> trend = new ArrayList<>(period.days());
        for (int day = 0; day < period.days(); day++) {
            LocalDate date = period.start().plusDays(day);
            trend.add(new MoodSummaryResponse.DailyMood(date, scores.get(date)));
        }
        int recorded = scores.size();
        BigDecimal average = recorded == 0 ? null : BigDecimal.valueOf(sum)
                .divide(BigDecimal.valueOf(recorded), 1, RoundingMode.HALF_UP);
        return new MoodSummaryResponse(period.start(), period.end(), zone.getId(), period.days(), eligibleDays,
                recorded, eligibleDays - recorded, average, recorded == 0 ? null : highest,
                recorded == 0 ? null : lowest, Collections.unmodifiableMap(distribution), List.copyOf(trend));
    }
}
