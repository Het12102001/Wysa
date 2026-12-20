package com.mindreflect.consent;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

import com.mindreflect.preferences.PreferencesService;
import com.mindreflect.analytics.ProductAnalytics;
import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;
import com.mindreflect.web.ApiRequestException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.mindreflect.consent.ConsentType.*;

@Service
public class ConsentService {

    public static final String POLICY_VERSION = "1.0";

    public enum ReportCadence { WEEKLY, MONTHLY }

    private final UserRepository users;
    private final ConsentEventRepository events;
    private final PreferencesService preferences;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ProductAnalytics analytics;

    ConsentService(UserRepository users, ConsentEventRepository events, PreferencesService preferences,
            JdbcTemplate jdbc, Clock clock, ProductAnalytics analytics) {
        this.users = users;
        this.events = events;
        this.preferences = preferences;
        this.jdbc = jdbc;
        this.clock = clock;
        this.analytics = analytics;
    }

    @Transactional(readOnly = true)
    public ConsentStatus status(UUID userId) {
        return toStatus(latest(userId));
    }

    @Transactional
    ConsentStatus update(UUID userId, ConsentUpdate request) {
        if (request.granted() && !POLICY_VERSION.equals(request.policyVersion())) {
            throw new ApiRequestException(Map.of("policyVersion", "Review the current privacy notice before granting consent."));
        }
        users.lockById(userId).filter(User::isActive).orElseThrow(ApiRequestException::authenticationRequired);
        Map<ConsentType, ConsentEvent> latest = latest(userId);
        ConsentType type = request.consentType();
        ConsentEvent previous = latest.get(type);
        if (previous != null && previous.granted() == request.granted()
                && previous.policyVersion().equals(request.policyVersion())) {
            return toStatus(latest);
        }
        var event = new ConsentEvent(userId, type, request.policyVersion(), request.granted(), nextTimestamp(latest));
        events.save(event);
        latest.put(type, event);
        if (!request.granted()) {
            removeDerivedData(userId, type);
        }
        if (type == PRIVACY_POLICY) {
            jdbc.update("UPDATE user_preferences SET next_reminder_check_at = '-infinity' WHERE user_id = ?", userId);
        }
        return toStatus(latest);
    }

    public boolean hasCurrentPrivacyAcknowledgement(UUID userId) {
        return granted(status(userId), PRIVACY_POLICY);
    }

    public boolean allowsAiProcessing(UUID userId) {
        return allowed(status(userId), AI_PROCESSING);
    }

    public boolean allowsConversationAnalysis(UUID userId) {
        return allowed(status(userId), CONVERSATION_ANALYSIS);
    }

    public boolean allowsReportGeneration(UUID userId) {
        return allowed(status(userId), REPORT_GENERATION);
    }

    @Transactional(readOnly = true)
    public boolean allowsScheduledReport(UUID userId, ReportCadence cadence) {
        if (!allowsReportGeneration(userId)) {
            return false;
        }
        var values = preferences.get(userId);
        return switch (cadence) {
            case WEEKLY -> values.weeklyReportEnabled();
            case MONTHLY -> values.monthlyReportEnabled();
        };
    }

    public void requireAiProcessing(UUID userId) {
        require(allowsAiProcessing(userId));
    }

    public AiAuthorization requireAiAuthorization(UUID userId) {
        Map<ConsentType, ConsentEvent> latest = latest(userId);
        require(allowed(toStatus(latest), AI_PROCESSING));
        return new AiAuthorization(latest.get(PRIVACY_POLICY).createdAt(), latest.get(AI_PROCESSING).createdAt());
    }

    public record AiAuthorization(Instant privacyAcknowledgement, Instant aiPermission) {
    }

    public void requireConversationAnalysis(UUID userId) {
        require(allowsConversationAnalysis(userId));
    }

    public AnalysisAuthorization analysisAuthorization(UUID userId) {
        Map<ConsentType, ConsentEvent> current = latest(userId);
        if (!allowed(toStatus(current), CONVERSATION_ANALYSIS)) {
            return null;
        }
        return new AnalysisAuthorization(current.get(PRIVACY_POLICY).createdAt(), current.get(AI_PROCESSING).createdAt(),
                current.get(CONVERSATION_ANALYSIS).createdAt());
    }

    public record AnalysisAuthorization(Instant privacyAcknowledgement, Instant aiPermission, Instant analysisPermission) {
    }

    public void requireReportGeneration(UUID userId) {
        require(allowsReportGeneration(userId));
    }

    public ReportAuthorization reportAuthorization(UUID userId) {
        Map<ConsentType, ConsentEvent> current = latest(userId);
        var status = toStatus(current);
        if (!granted(status, PRIVACY_POLICY)) return null;
        Instant privacy = current.get(PRIVACY_POLICY).createdAt();
        return allowed(status, REPORT_GENERATION)
                ? new ReportAuthorization(privacy, current.get(AI_PROCESSING).createdAt(),
                        current.get(CONVERSATION_ANALYSIS).createdAt(), current.get(REPORT_GENERATION).createdAt())
                : new ReportAuthorization(privacy, null, null, null);
    }

    public record ReportAuthorization(Instant privacy, Instant ai, Instant analysis, Instant reports) {
        public boolean allowsInsights() { return reports != null; }
    }

    private Map<ConsentType, ConsentEvent> latest(UUID userId) {
        Map<ConsentType, ConsentEvent> latest = new EnumMap<>(ConsentType.class);
        events.findLatestByType(userId).forEach(event -> latest.put(event.type(), event));
        return latest;
    }

    private ConsentStatus toStatus(Map<ConsentType, ConsentEvent> latest) {
        Map<ConsentType, ConsentStatus.Decision> decisions = new EnumMap<>(ConsentType.class);
        for (ConsentType type : ConsentType.values()) {
            ConsentEvent event = latest.get(type);
            boolean currentGrant = event != null && event.granted() && POLICY_VERSION.equals(event.policyVersion());
            decisions.put(type, new ConsentStatus.Decision(currentGrant, currentGrant));
        }
        return new ConsentStatus(POLICY_VERSION, decisions);
    }

    private boolean allowed(ConsentStatus status, ConsentType type) {
        if (!granted(status, PRIVACY_POLICY) || !granted(status, AI_PROCESSING)) {
            return false;
        }
        return switch (type) {
            case AI_PROCESSING -> true;
            case CONVERSATION_ANALYSIS -> granted(status, CONVERSATION_ANALYSIS);
            case REPORT_GENERATION -> granted(status, CONVERSATION_ANALYSIS) && granted(status, REPORT_GENERATION);
            case PRIVACY_POLICY -> granted(status, PRIVACY_POLICY);
        };
    }

    private boolean granted(ConsentStatus status, ConsentType type) {
        return status.consents().get(type).granted();
    }

    private void require(boolean allowed) {
        if (!allowed) {
            throw new ApiRequestException(403, "CONSENT_REQUIRED", "The required consent is not granted.");
        }
    }

    private Instant nextTimestamp(Map<ConsentType, ConsentEvent> latest) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return latest.values().stream().map(ConsentEvent::createdAt).max(Instant::compareTo)
                .filter(previous -> !previous.isBefore(now)).map(previous -> previous.plus(1, ChronoUnit.MICROS))
                .orElse(now);
    }

    private void removeDerivedData(UUID userId, ConsentType type) {
        if (type == PRIVACY_POLICY) {
            jdbc.update("DELETE FROM notifications WHERE user_id = ? AND period_start IS NOT NULL", userId);
            jdbc.update("UPDATE user_preferences SET analytics_enabled_at = NULL WHERE user_id = ?", userId);
            analytics.clear(userId);
        }
        if (type != REPORT_GENERATION) {
            jdbc.update("""
                    DELETE FROM chat_insights USING conversations
                    WHERE chat_insights.conversation_id = conversations.id AND conversations.user_id = ?
                    """, userId);
        }
        jdbc.update("DELETE FROM reports WHERE user_id = ?", userId);
    }
}
