package com.mindreflect.privacy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.mindreflect.consent.ConsentService;
import com.mindreflect.preferences.PreferencesService;
import com.mindreflect.web.ApiRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.mindreflect.security.AuthRoutes.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@ActiveProfiles({"dev", "auth-test"})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {"app.cors.allowed-origins=http://localhost:5173", "app.auth.rate.delete-account=2"})
class PrivacyIntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";
    private static final String PASSWORD = "TestPassword@123";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @LocalServerPort
    private int port;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private ConsentService consent;
    @Autowired
    private PreferencesService preferences;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    void readsAndUpdatesOnlyTheAuthenticatedUsersPreferences() throws Exception {
        var user = account();
        var other = account();
        assertThat(body(send("GET", PREFERENCES, user, null))).isEqualTo(json.valueToTree(values("UTC", true, true, true)));

        var updates = values("Asia/Kolkata", false, true, false);
        var updated = send("PUT", PREFERENCES, user, updates);
        assertThat(updated.statusCode()).isEqualTo(200);
        assertThat(body(updated)).isEqualTo(json.valueToTree(updates));
        assertThat(body(send("GET", PREFERENCES + "?userId=" + other.id(), user, null))).isEqualTo(json.valueToTree(updates));
        assertThat(body(send("GET", PREFERENCES, other, null))).isEqualTo(json.valueToTree(values("UTC", true, true, true)));
        assertThat(jdbc.queryForObject("SELECT timezone FROM user_preferences WHERE user_id = ?", String.class, user.id()))
                .isEqualTo("Asia/Kolkata");
        assertThat(preferences.allowsOptionalNotifications(user.id())).isFalse();
        assertThat(consent.allowsReportGeneration(user.id())).isFalse();
    }

    @Test
    void rejectsBadOrMissingPreferencesAndPersonalIdentifiers() throws Exception {
        var user = account();
        assertThat(send("GET", PREFERENCES, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", CONSENTS, null, null).statusCode()).isEqualTo(401);
        assertThat(send("DELETE", CURRENT_USER, null, Map.of("password", PASSWORD, "confirmation", "DELETE")).statusCode())
                .isEqualTo(401);
        for (String zone : List.of("Mars/Olympus", "+05:30")) {
            var response = send("PUT", PREFERENCES, user, values(zone, true, true, true));
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(body(response).path("fieldErrors").path("timezone").asString()).contains("IANA");
        }
        assertThat(send("PUT", PREFERENCES, user, Map.of("timezone", "UTC")).statusCode()).isEqualTo(400);
        assertThat(send("PUT", PREFERENCES, user, Map.of("timezone", "UTC", "weeklyReportEnabled", true,
                "monthlyReportEnabled", true, "notificationsEnabled", "true")).statusCode()).isEqualTo(400);
        assertThat(send("PUT", PREFERENCES, user, Map.of("userId", UUID.randomUUID().toString(),
                "timezone", "UTC", "weeklyReportEnabled", true, "monthlyReportEnabled", true,
                "notificationsEnabled", true)).statusCode()).isEqualTo(400);
    }

    @Test
    void treatsMissingAndOutdatedConsentsAsOffAndRejectsOldGrants() throws Exception {
        var user = account();
        var other = account();
        var initial = body(send("GET", CONSENTS, user, null));
        assertThat(initial.path("policyVersion").asString()).isEqualTo("1.0");
        for (String type : List.of("PRIVACY_POLICY", "AI_PROCESSING", "CONVERSATION_ANALYSIS", "REPORT_GENERATION")) {
            assertThat(initial.path("consents").path(type).path("granted").asBoolean()).isFalse();
        }
        assertThat(count("consent_events", "user_id", user.id())).isZero();
        jdbc.update("INSERT INTO consent_events (user_id, consent_type, policy_version, granted) VALUES (?, 'AI_PROCESSING','0.9', TRUE)", user.id());
        assertThat(granted(send("GET", CONSENTS, user, null), "AI_PROCESSING")).isFalse();
        assertThat(change(user, "AI_PROCESSING", true, "0.9").statusCode()).isEqualTo(400);
        assertThat(change(user, "NOT_A_CONSENT", true, "1.0").statusCode()).isEqualTo(400);
        assertThat(send("POST", CONSENTS, user, Map.of("consentType", 1, "granted", true, "policyVersion", "1.0"))
                .statusCode()).isEqualTo(400);
        assertThat(send("POST", CONSENTS, user, Map.of("consentType", "AI_PROCESSING", "granted", "true", "policyVersion", "1.0"))
                .statusCode()).isEqualTo(400);
        assertThat(send("POST", CONSENTS, user, Map.of("consentType", "AI_PROCESSING", "granted", true,
                "policyVersion", "1.0", "userId", other.id().toString())).statusCode()).isEqualTo(400);
        assertThat(count("consent_events", "user_id", other.id())).isZero();
    }

    @Test
    void retainsHistoryAndEnforcesConsentAndReportPreferencesIndependently() throws Exception {
        var user = account();
        assertThat(granted(change(user, "PRIVACY_POLICY", true, "1.0"), "PRIVACY_POLICY")).isTrue();
        assertThat(consent.hasCurrentPrivacyAcknowledgement(user.id())).isTrue();
        assertThat(granted(change(user, "AI_PROCESSING", true, "1.0"), "AI_PROCESSING")).isTrue();
        assertThat(consent.allowsAiProcessing(user.id())).isTrue();
        assertThat(consent.allowsConversationAnalysis(user.id())).isFalse();
        assertThatThrownBy(() -> consent.requireConversationAnalysis(user.id())).isInstanceOf(ApiRequestException.class);
        assertThat(change(user, "CONVERSATION_ANALYSIS", true, "1.0").statusCode()).isEqualTo(200);
        assertThat(change(user, "REPORT_GENERATION", true, "1.0").statusCode()).isEqualTo(200);
        assertThat(consent.allowsReportGeneration(user.id())).isTrue();
        send("PUT", PREFERENCES, user, values("UTC", false, true, true));
        assertThat(consent.allowsScheduledReport(user.id(), ConsentService.ReportCadence.WEEKLY)).isFalse();
        assertThat(consent.allowsScheduledReport(user.id(), ConsentService.ReportCadence.MONTHLY)).isTrue();

        assertThat(granted(change(user, "AI_PROCESSING", false, "0.9"), "AI_PROCESSING")).isFalse();
        assertThat(consent.allowsAiProcessing(user.id())).isFalse();
        assertThat(consent.allowsConversationAnalysis(user.id())).isFalse();
        assertThat(consent.allowsReportGeneration(user.id())).isFalse();
        assertThat(change(user, "AI_PROCESSING", false, "0.9").statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForList("""
                SELECT granted FROM consent_events
                WHERE user_id = ? AND consent_type = 'AI_PROCESSING' ORDER BY created_at, id
                """, Boolean.class, user.id())).containsExactly(true, false);
    }

    @Test
    void serializesAndDeduplicatesConcurrentConsentChanges() throws Exception {
        var user = account();
        assertThat(concurrentChanges(user, true, true)).containsExactlyInAnyOrder(200, 200);
        assertThat(count("consent_events", "user_id", user.id())).isEqualTo(1);

        assertThat(concurrentChanges(user, true, false)).containsExactlyInAnyOrder(200, 200);
        List<OffsetDateTime> timestamps = jdbc.query("""
                SELECT created_at FROM consent_events WHERE user_id = ? ORDER BY created_at DESC, id
                """, (row, index) -> row.getObject(1, OffsetDateTime.class), user.id());
        assertThat(timestamps).hasSizeBetween(2, 3).doesNotHaveDuplicates();
        boolean last = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT granted FROM consent_events WHERE user_id = ? ORDER BY created_at DESC, id LIMIT 1
                """, Boolean.class, user.id()));
        assertThat(granted(send("GET", CONSENTS, user, null), "AI_PROCESSING")).isEqualTo(last);
    }

    @Test
    void removesOnlyAffectedDerivedDataForTheAuthenticatedUser() throws Exception {
        var user = account();
        var other = account();
        var seeded = reflection(user.id());
        var untouched = reflection(other.id());

        assertThat(change(user, "REPORT_GENERATION", false, "1.0").statusCode()).isEqualTo(200);
        assertThat(count("reports", "user_id", user.id())).isZero();
        assertThat(count("report_feedback", "user_id", user.id())).isZero();
        assertThat(count("notifications", "user_id", user.id())).isZero();
        assertThat(count("chat_insights", "conversation_id", seeded)).isEqualTo(1);

        assertThat(change(user, "CONVERSATION_ANALYSIS", false, "1.0").statusCode()).isEqualTo(200);
        assertThat(count("chat_insights", "conversation_id", seeded)).isZero();
        assertThat(count("messages", "conversation_id", seeded)).isEqualTo(1);
        assertThat(count("conversations", "user_id", user.id())).isEqualTo(1);
        assertThat(count("mood_entries", "user_id", user.id())).isEqualTo(1);
        assertThat(count("reports", "user_id", other.id())).isEqualTo(1);
        assertThat(count("chat_insights", "conversation_id", untouched)).isEqualTo(1);
    }

    @Test
    void verifiesPasswordThenDeletesAccountAndAllOwnedRowsAndClearsCookie() throws Exception {
        var user = account();
        var other = account();
        var conversation = reflection(user.id());
        change(user, "PRIVACY_POLICY", true, "1.0");

        var badConfirmation = send("DELETE", CURRENT_USER, user, Map.of("password", PASSWORD, "confirmation", "delete"));
        assertThat(badConfirmation.statusCode()).isEqualTo(400);
        var incorrect = send("DELETE", CURRENT_USER, user, Map.of("password", "WrongPassword@123", "confirmation", "DELETE"));
        assertThat(incorrect.statusCode()).isEqualTo(403);
        assertThat(body(incorrect).path("code").asString()).isEqualTo("INCORRECT_PASSWORD");
        assertThat(count("users", "id", user.id())).isEqualTo(1);

        var deleted = send("DELETE", CURRENT_USER, user, Map.of("password", PASSWORD, "confirmation", "DELETE"));
        assertThat(deleted.statusCode()).isEqualTo(204);
        assertThat(deleted.headers().firstValue("Set-Cookie").orElseThrow())
                .contains("mindreflect_refresh=", "Max-Age=0", "HttpOnly", "Path=/api/v1/auth");
        for (String table : List.of("user_preferences", "refresh_tokens", "conversations", "mood_entries",
                "reports", "notifications", "report_feedback", "consent_events")) {
            assertThat(count(table, "user_id", user.id())).as(table).isZero();
        }
        assertThat(count("messages", "conversation_id", conversation)).isZero();
        assertThat(count("chat_insights", "conversation_id", conversation)).isZero();
        assertThat(count("users", "id", user.id())).isZero();
        assertThat(send("GET", CURRENT_USER, user, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", CURRENT_USER, other, null).statusCode()).isEqualTo(200);
    }

    @Test
    void requiresCsrfHeadersAndLimitsDeletionPasswordChecks() throws Exception {
        var user = account();
        var input = Map.of("password", "WrongPassword@123", "confirmation", "DELETE");
        var missingHeader = HttpRequest.newBuilder(URI.create("http://localhost:" + port + CURRENT_USER))
                .header("Authorization", "Bearer " + user.access()).header("Content-Type", "application/json")
                .header("Origin", ORIGIN).method("DELETE", HttpRequest.BodyPublishers.ofString(json.writeValueAsString(input)));
        assertThat(http.send(missingHeader.build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        for (int i = 0; i < 2; i++) {
            assertThat(send("DELETE", CURRENT_USER, user, input).statusCode()).isEqualTo(403);
        }
        var limited = send("DELETE", CURRENT_USER, user, input);
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
        assertThat(count("users", "id", user.id())).isEqualTo(1);
    }

    @Test
    void appendOnlyRuntimePermissionsStillPermitForeignKeyCascades() throws Exception {
        var user = account();
        change(user, "PRIVACY_POLICY", true, "1.0");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            try {
                statement.execute("CREATE ROLE privacy_runtime_test NOLOGIN");
                statement.execute("GRANT USAGE ON SCHEMA public TO privacy_runtime_test");
                statement.execute("GRANT SELECT, INSERT ON consent_events TO privacy_runtime_test");
                statement.execute("GRANT SELECT, DELETE ON users TO privacy_runtime_test");
                statement.execute("SET LOCAL ROLE privacy_runtime_test");
                var savepoint = connection.setSavepoint();
                assertThatThrownBy(() -> statement.executeUpdate("DELETE FROM consent_events"))
                        .isInstanceOfSatisfying(SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("42501"));
                connection.rollback(savepoint);
                var updatePoint = connection.setSavepoint();
                assertThatThrownBy(() -> statement.executeUpdate("UPDATE consent_events SET granted = FALSE"))
                        .isInstanceOfSatisfying(SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("42501"));
                connection.rollback(updatePoint);
                try (var deletion = connection.prepareStatement("DELETE FROM users WHERE id = ?");
                     var select = connection.prepareStatement("SELECT count(*) FROM consent_events WHERE user_id = ?")) {
                    deletion.setObject(1, user.id());
                    assertThat(deletion.executeUpdate()).isEqualTo(1);
                    select.setObject(1, user.id());
                    try (var rows = select.executeQuery()) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getInt(1)).isZero();
                    }
                }
            } finally {
                connection.rollback();
            }
        }
    }

    private List<Integer> concurrentChanges(Account user, boolean first, boolean second) throws Exception {
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var one = executor.submit(() -> { start.await(); return change(user, "AI_PROCESSING", first, "1.0").statusCode(); });
            var two = executor.submit(() -> { start.await(); return change(user, "AI_PROCESSING", second, "1.0").statusCode(); });
            start.countDown();
            return List.of(one.get(20, TimeUnit.SECONDS), two.get(20, TimeUnit.SECONDS));
        }
    }

    private UUID reflection(UUID user) {
        UUID conversation = jdbc.queryForObject("INSERT INTO conversations (user_id) VALUES (?) RETURNING id", UUID.class, user);
        UUID message = jdbc.queryForObject("""
                INSERT INTO messages (conversation_id,sender,content) VALUES (?,'USER','Synthetic entry') RETURNING id
                """, UUID.class, conversation);
        jdbc.update("INSERT INTO chat_insights (conversation_id,source_message_id,model_version,prompt_version) VALUES (?,?,'test','1')",
                conversation, message);
        jdbc.update("INSERT INTO mood_entries (user_id,mood_score,mood_label,entry_date) VALUES (?,3,'NEUTRAL',DATE '2026-12-14')", user);
        UUID report = jdbc.queryForObject("""
                INSERT INTO reports (user_id,report_type,period_start,period_end,timezone)
                VALUES (?,'WEEKLY',DATE '2026-12-14',DATE '2026-12-20','UTC') RETURNING id
                """, UUID.class, user);
        jdbc.update("INSERT INTO notifications (user_id,report_id,type,title,message) VALUES (?,?,'WEEKLY_REPORT_READY','Test','Test')", user, report);
        jdbc.update("INSERT INTO report_feedback (user_id,report_id,helpfulness_rating) VALUES (?,?,3)", user, report);
        return conversation;
    }

    private Account account() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        var registered = send("POST", "/api/v1/auth/register", null, Map.of("name", "Test User", "email", email, "password", PASSWORD));
        assertThat(registered.statusCode()).isEqualTo(201);
        var loggedIn = send("POST", LOGIN, null, Map.of("email", email, "password", PASSWORD));
        assertThat(loggedIn.statusCode()).isEqualTo(200);
        return new Account(UUID.fromString(body(loggedIn).path("user").path("id").asString()),
                body(loggedIn).path("accessToken").asString());
    }

    private HttpResponse<String> change(Account account, String type, boolean allowed, String version) throws Exception {
        return send("POST", CONSENTS, account, Map.of("consentType", type, "granted", allowed, "policyVersion", version));
    }

    private Map<String, Object> values(String timezone, boolean weekly, boolean monthly, boolean notifications) {
        return Map.of("timezone", timezone, "weeklyReportEnabled", weekly,
                "monthlyReportEnabled", monthly, "notificationsEnabled", notifications);
    }

    private boolean granted(HttpResponse<String> response, String type) {
        assertThat(response.statusCode()).isEqualTo(200);
        return body(response).path("consents").path(type).path("granted").asBoolean();
    }

    private int count(String table, String column, UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, id);
    }

    private JsonNode body(HttpResponse<String> response) {
        return json.readTree(response.body());
    }

    private HttpResponse<String> send(String method, String path, Account account, Map<String, ?> body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(16)).header("Origin", ORIGIN).header(CSRF_HEADER, "1");
        if (account != null) builder.header("Authorization", "Bearer " + account.access());
        if (body != null) builder.header("Content-Type", "application/json");
        return http.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Account(UUID id, String access) {
    }
}
