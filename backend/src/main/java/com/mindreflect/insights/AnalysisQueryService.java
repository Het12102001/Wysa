package com.mindreflect.insights;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mindreflect.chat.ChatProperties;
import com.mindreflect.consent.ConsentService;
import com.mindreflect.preferences.PreferencesService;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class AnalysisQueryService {
    private final AnalysisStore store;
    private final ChatInsightRepository insights;
    private final ConsentService consent;
    private final PreferencesService preferences;
    private final ChatProperties chat;
    private final Clock clock;
    private final ObjectMapper json;

    AnalysisQueryService(AnalysisStore store, ChatInsightRepository insights, ConsentService consent,
            PreferencesService preferences, ChatProperties chat, Clock clock, ObjectMapper json) {
        this.store = store;
        this.insights = insights;
        this.consent = consent;
        this.preferences = preferences;
        this.chat = chat;
        this.clock = clock;
        this.json = json;
    }

    AnalysisView status(UUID owner, UUID conversation) {
        return store.status(owner, conversation);
    }

    // The internal caller is responsible for authorizing the user on whose behalf it is acting.
    public Optional<AnalysisView> forConversation(UUID authorizedUser, UUID conversation, int schemaVersion) {
        if (schemaVersion != AnalysisInput.SCHEMA_VERSION) return Optional.empty();
        return Optional.of(store.status(authorizedUser, conversation)).filter(view -> view.status() == AnalysisView.Status.COMPLETED);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<AnalysisView> forPeriod(UUID authorizedUser, LocalDate start, LocalDate end, int schemaVersion) {
        if (start.isAfter(end) || ChronoUnit.DAYS.between(start, end) >= 366) {
            throw new IllegalArgumentException("Choose a valid analysis period of up to 366 days.");
        }
        if (schemaVersion != AnalysisInput.SCHEMA_VERSION || consent.analysisAuthorization(authorizedUser) == null) return List.of();
        ZoneId zone = ZoneId.of(preferences.get(authorizedUser).timezone());
        var now = clock.instant();
        return insights.currentInPeriod(authorizedUser, AnalysisInput.SCHEMA_VERSION, AnalysisInput.PROMPT_VERSION, chat.model(),
                start.atStartOfDay(zone).toInstant(), end.plusDays(1).atStartOfDay(zone).toInstant())
                .stream().map(row -> row.view(now, json)).toList();
    }

    @Transactional(readOnly = true)
    public Page<AnalysisView> scopedForReport(UUID owner, Instant start, Instant end, int limit) {
        if (consent.analysisAuthorization(owner) == null) return Page.empty();
        var now = clock.instant();
        return insights.scopedForReport(owner, AnalysisInput.SCHEMA_VERSION, AnalysisInput.PROMPT_VERSION, chat.model(),
                start, end, PageRequest.of(0, limit)).map(row -> row.view(now, json));
    }
}
