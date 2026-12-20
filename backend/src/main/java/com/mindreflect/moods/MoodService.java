package com.mindreflect.moods;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.mindreflect.consent.ConsentService;
import com.mindreflect.analytics.ProductAnalytics;
import com.mindreflect.preferences.PreferencesService;
import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;
import com.mindreflect.web.ApiRequestException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class MoodService {

    private static final Sort HISTORY_ORDER = Sort.by(Sort.Order.desc("entryDate"), Sort.Order.desc("id"));

    private final MoodEntryRepository entries;
    private final UserRepository users;
    private final PreferencesService preferences;
    private final ConsentService consent;
    private final Clock clock;
    private final ProductAnalytics analytics;

    MoodService(MoodEntryRepository entries, UserRepository users, PreferencesService preferences, ConsentService consent,
            Clock clock, ProductAnalytics analytics) {
        this.entries = entries;
        this.users = users;
        this.preferences = preferences;
        this.consent = consent;
        this.clock = clock;
        this.analytics = analytics;
    }

    @Transactional(readOnly = true)
    Today today(UUID owner) {
        var current = localDay(owner);
        return current.withEntry(entries.findByOwnerIdAndEntryDate(owner, current.entryDate())
                .map(MoodEntry::view).orElse(null));
    }

    @Transactional
    Saved saveToday(UUID owner, MoodRequest request) {
        int score = request.score();
        String note = request.cleanedNote();
        lockAccount(owner);
        if (!consent.hasCurrentPrivacyAcknowledgement(owner)) {
            throw new ApiRequestException(403, "PRIVACY_ACKNOWLEDGEMENT_REQUIRED", "Review the current privacy notice before saving a mood.");
        }
        var current = localDay(owner);
        var existing = entries.findByOwnerIdAndEntryDate(owner, current.entryDate());
        var entry = existing.orElseGet(() -> new MoodEntry(owner, current.entryDate()));
        entry.update(score, note);
        if (existing.isEmpty()) analytics.actionOncePerDay(owner, ProductAnalytics.Feature.MOOD);
        return new Saved(current.withEntry(entries.saveAndFlush(entry).view()), existing.isEmpty());
    }

    @Transactional(readOnly = true)
    History history(UUID owner, String from, String to, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new ApiRequestException(400, "INVALID_PAGINATION", "Choose a valid page and a size from 1 to 100.");
        }
        var period = MoodPeriod.resolve(from, to, localDay(owner).entryDate(), 30);
        var result = entries.findByOwnerIdAndEntryDateBetween(owner, period.start(), period.end(),
                PageRequest.of(page, size, HISTORY_ORDER));
        return new History(result.getContent().stream().map(MoodEntry::view).toList(), page, size,
                result.getTotalElements(), result.hasNext());
    }

    @Transactional
    void delete(UUID owner, UUID id) {
        lockAccount(owner);
        var entry = entries.findByIdAndOwnerId(id, owner).orElseThrow(
                () -> new ApiRequestException(404, "MOOD_ENTRY_NOT_FOUND", "Mood entry not found."));
        entries.delete(entry);
    }

    private void lockAccount(UUID owner) {
        users.lockById(owner).filter(User::isActive).orElseThrow(ApiRequestException::authenticationRequired);
    }

    private Today localDay(UUID owner) {
        ZoneId zone = ZoneId.of(preferences.get(owner).timezone());
        return new Today(LocalDate.ofInstant(clock.instant(), zone), zone.getId(), null);
    }

    record Today(LocalDate entryDate, String timezone, MoodResponse entry) {
        Today withEntry(MoodResponse saved) {
            return new Today(entryDate, timezone, saved);
        }
    }

    record Saved(Today today, boolean created) {
    }

    record History(List<MoodResponse> items, int page, int size, long totalElements, boolean hasNext) {
    }
}
