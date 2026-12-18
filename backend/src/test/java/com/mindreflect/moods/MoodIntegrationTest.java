package com.mindreflect.moods;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles({"dev", "auth-test"})
@Import(MoodIntegrationTest.TestTime.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = "app.cors.allowed-origins=http://localhost:5173")
class MoodIntegrationTest {

    private static final String MOODS = "/api/v1/moods";
    private static final String TODAY = MOODS + "/today";
    private static final String SUMMARY = MOODS + "/summary";
    private static final String PASSWORD = "SyntheticMood@123";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder encoder;
    @Autowired private TestClock clock;
    @Autowired private MoodSummaryService summaries;
    @LocalServerPort private int port;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private String passwordHash;

    @BeforeAll
    void preparePassword() {
        passwordHash = encoder.encode(PASSWORD);
    }

    @BeforeEach
    void resetClock() {
        clock.now = Instant.parse("2026-12-18T00:30:00Z");
    }

    @Test
    void createsUpdatesAndClearsOneEntryWithoutAiConsent() throws Exception {
        var owner = account("UTC", "1.0", false);
        var empty = run("GET", TODAY, owner, null, 200);
        assertThat(empty.path("entryDate").asString()).isEqualTo("2026-12-18");
        assertThat(empty.path("timezone").asString()).isEqualTo("UTC");
        assertThat(empty.path("entry").isNull()).isTrue();

        String note = "A calm moment 🌿";
        var first = run("PUT", TODAY, owner, Map.of("moodScore", 4, "note", note), 201).path("entry");
        assertThat(first.path("moodLabel").asString()).isEqualTo("GOOD");
        assertThat(first.path("note").asString()).isEqualTo(note);
        var updated = run("PUT", TODAY, owner, Map.of("moodScore", 1), 200).path("entry");
        assertThat(updated.path("id").asString()).isEqualTo(first.path("id").asString());
        assertThat(updated.path("createdAt").asString()).isEqualTo(first.path("createdAt").asString());
        assertThat(Instant.parse(updated.path("updatedAt").asString())).isAfter(Instant.parse(first.path("updatedAt").asString()));
        assertThat(updated.path("moodLabel").asString()).isEqualTo("VERY_LOW");
        assertThat(updated.path("note").isNull()).isTrue();
        assertThat(count(owner)).isEqualTo(1);
        var blank = run("PUT", TODAY, owner, Map.of("moodScore", 5, "note", " \n\t\u00a0"), 200);
        assertThat(blank.path("entry").path("note").isNull()).isTrue();
        assertThat(run("GET", TODAY, owner, null, 200).path("entry").path("moodLabel").asString()).isEqualTo("VERY_GOOD");
    }

    @Test
    void validatesScoreAndNoteAndRejectsUnsupportedFields() throws Exception {
        var owner = account("UTC", "1.0", false);
        for (Object value : List.of(0, 6, -1, 3.0, 2.5, "4", true, List.of(3), 9999999999L)) {
            run("PUT", TODAY, owner, Map.of("moodScore", value), 400);
        }
        run("PUT", TODAY, owner, Map.of("note", "Synthetic"), 400);
        run("PUT", TODAY, owner, Map.of("moodScore", 3, "moodLabel", "NEUTRAL"), 400);
        run("PUT", TODAY, owner, Map.of("moodScore", 3, "entryDate", "2026-12-17"), 400);
        run("PUT", TODAY, owner, Map.of("moodScore", 3, "note", "bad\0text"), 400);
        run("PUT", TODAY, owner, Map.of("moodScore", 3, "note", "🌿".repeat(1001)), 400);
        String limit = "🌿".repeat(1000);
        assertThat(run("PUT", TODAY, owner, Map.of("moodScore", 3, "note", limit), 201).path("entry").path("note").asString())
                .isEqualTo(limit);
    }

    @Test
    void serializesConcurrentUpsertsAndUsesOneDailyRow() throws Exception {
        var owner = account("UTC", "1.0", false);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> request("PUT", TODAY, owner, Map.of("moodScore", 2)));
            var second = executor.submit(() -> request("PUT", TODAY, owner, Map.of("moodScore", 4)));
            var left = first.get(15, TimeUnit.SECONDS);
            var right = second.get(15, TimeUnit.SECONDS);
            assertThat(List.of(left.statusCode(), right.statusCode())).containsExactlyInAnyOrder(200, 201);
            assertThat(json.readTree(left.body()).path("entry").path("id").asString())
                    .isEqualTo(json.readTree(right.body()).path("entry").path("id").asString());
        }
        assertThat(count(owner)).isEqualTo(1);
    }

    @Test
    void usesSavedTimezoneAcrossUtcMidnightAndPreservesOriginalDatesOnPreferenceChange() throws Exception {
        var owner = account("America/Los_Angeles", "1.0", false);
        var west = run("PUT", TODAY, owner, Map.of("moodScore", 2), 201);
        assertThat(west.path("entryDate").asString()).isEqualTo("2026-12-17");
        run("PUT", "/api/v1/users/me/preferences", owner, Map.of("timezone", "Asia/Kolkata",
                "weeklyReportEnabled", true, "monthlyReportEnabled", true, "notificationsEnabled", true), 200);
        var east = run("PUT", TODAY, owner, Map.of("moodScore", 4), 201);
        assertThat(east.path("entryDate").asString()).isEqualTo("2026-12-18");
        assertThat(east.path("timezone").asString()).isEqualTo("Asia/Kolkata");
        assertThat(run("GET", MOODS, owner, null, 200).path("items").get(1).path("id").asString())
                .isEqualTo(west.path("entry").path("id").asString());
        assertThat(jdbc.queryForList("SELECT entry_date FROM mood_entries WHERE user_id=? ORDER BY entry_date", LocalDate.class, owner.id()))
                .containsExactly(LocalDate.of(2026, 12, 17), LocalDate.of(2026, 12, 18));
    }

    @Test
    void treatsTheRepeatedHourDuringDaylightSavingAsOneLocalDate() throws Exception {
        var owner = account("America/New_York", "1.0", false);
        clock.now = Instant.parse("2026-11-01T05:30:00Z");
        var first = run("PUT", TODAY, owner, Map.of("moodScore", 3), 201);
        clock.now = Instant.parse("2026-11-01T06:30:00Z");
        var second = run("PUT", TODAY, owner, Map.of("moodScore", 2), 200);
        assertThat(first.path("entryDate").asString()).isEqualTo("2026-11-01");
        assertThat(second.path("entryDate").asString()).isEqualTo("2026-11-01");
        assertThat(first.path("entry").path("id").asString()).isEqualTo(second.path("entry").path("id").asString());
        assertThat(count(owner)).isEqualTo(1);
    }

    @Test
    void pagesOwnedHistoryAndValidatesInclusiveRange() throws Exception {
        var owner = account("UTC", "1.0", false);
        var guest = account("UTC", "1.0", true);
        seed(owner, "2026-12-12", 2);
        seed(owner, "2026-12-15", 3);
        seed(owner, "2026-12-18", 4);
        seed(owner, "2026-11-18", 1);
        UUID guestEntry = seed(guest, "2026-12-17", 5);
        String range = "?from=2026-12-12&to=2026-12-18&size=2";
        var page = run("GET", MOODS + range, owner, null, 200);
        assertThat(page.path("totalElements").asInt()).isEqualTo(3);
        assertThat(page.path("hasNext").asBoolean()).isTrue();
        assertThat(page.path("items").get(0).path("entryDate").asString()).isEqualTo("2026-12-18");
        var next = run("GET", MOODS + range + "&page=1", owner, null, 200);
        assertThat(next.path("items").get(0).path("entryDate").asString()).isEqualTo("2026-12-12");
        assertThat(next.path("hasNext").asBoolean()).isFalse();
        assertThat(run("GET", MOODS, owner, null, 200).path("totalElements").asInt()).isEqualTo(3);
        assertThat(run("GET", MOODS, guest, null, 200).path("items").get(0).path("id").asString()).isEqualTo(guestEntry.toString());
        for (String query : List.of("?from=2026-12-19&to=2026-12-18", "?from=2026-1-01", "?to=2026-02-30",
                "?from=", "?size=101", "?page=-1", "?from=2025-12-17&to=2026-12-18")) {
            run("GET", MOODS + query, owner, null, 400);
        }
        run("GET", MOODS + "?from=2025-12-18&to=2026-12-18", owner, null, 200);
    }

    @Test
    void computesSummaryWithMissingAndFutureDatesAndWithoutNotes() throws Exception {
        var owner = account("UTC", "1.0", false);
        var guest = account("UTC", "1.0", false);
        var empty = run("GET", SUMMARY, owner, null, 200);
        assertThat(empty.path("totalDays").asInt()).isEqualTo(7);
        assertThat(empty.path("periodStart").asString()).isEqualTo("2026-12-12");
        assertThat(empty.path("averageMood").isNull()).isTrue();
        assertThat(empty.path("highestMood").isNull()).isTrue();
        assertThat(empty.path("lowestMood").isNull()).isTrue();
        assertThat(empty.path("distribution").size()).isEqualTo(5);
        seed(owner, "2026-12-15", 2);
        seed(owner, "2026-12-17", 4);
        UUID deleted = seed(owner, "2026-12-18", 5);
        seed(owner, "2026-12-19", 1);
        seed(guest, "2026-12-16", 5);
        String range = "?from=2026-12-15&to=2026-12-20";
        var data = run("GET", SUMMARY + range, owner, null, 200);
        assertThat(data.path("totalDays").asInt()).isEqualTo(6);
        assertThat(data.path("eligibleDays").asInt()).isEqualTo(4);
        assertThat(data.path("recordedDays").asInt()).isEqualTo(3);
        assertThat(data.path("missingDays").asInt()).isEqualTo(1);
        assertThat(data.path("averageMood").asDouble()).isEqualTo(3.7);
        assertThat(data.path("lowestMood").asInt()).isEqualTo(2);
        assertThat(data.path("highestMood").asInt()).isEqualTo(5);
        assertThat(data.path("distribution").path("LOW").asInt()).isEqualTo(1);
        assertThat(data.path("distribution").path("VERY_LOW").asInt()).isZero();
        assertThat(data.path("distribution").path("NEUTRAL").asInt()).isZero();
        assertThat(data.path("distribution").path("GOOD").asInt()).isEqualTo(1);
        assertThat(data.path("distribution").path("VERY_GOOD").asInt()).isEqualTo(1);
        assertThat(data.path("dailyTrend").get(0).path("date").asString()).isEqualTo("2026-12-15");
        assertThat(data.path("dailyTrend").get(1).path("moodScore").isNull()).isTrue();
        assertThat(data.path("dailyTrend").get(4).path("moodScore").isNull()).isTrue();
        assertThat(data.toString()).doesNotContain("Private synthetic note");
        assertThat(summaries.summarize(owner.id(), LocalDate.parse("2026-12-15"), LocalDate.parse("2026-12-20"))
                .averageMood()).isEqualByComparingTo("3.7");
        run("GET", SUMMARY + "?from=2026-12-19&to=2026-12-20", owner, null, 400);
        run("GET", SUMMARY + "?from=2025-12-17&to=2026-12-18", owner, null, 400);
        run("DELETE", MOODS + "/" + deleted, owner, null, 204);
        assertThat(run("GET", SUMMARY + range, owner, null, 200).path("averageMood").asDouble()).isEqualTo(3.0);
    }

    @Test
    void enforcesCurrentPrivacyForWritesAndOwnerChecksForReadsAndDeletes() throws Exception {
        var owner = account("UTC", "0.9", false);
        var admin = account("UTC", "1.0", true);
        run("PUT", TODAY, owner, Map.of("moodScore", 4), 403);
        UUID id = seed(owner, "2026-12-18", 4);
        assertThat(run("GET", TODAY, owner, null, 200).path("entry").path("id").asString()).isEqualTo(id.toString());
        run("GET", TODAY, null, null, 401);
        run("GET", MOODS, null, null, 401);
        run("GET", SUMMARY, null, null, 401);
        run("PUT", TODAY, null, Map.of("moodScore", 4), 401);
        run("DELETE", MOODS + "/" + id, null, null, 401);
        run("DELETE", MOODS + "/" + id, admin, null, 404);
        run("DELETE", MOODS + "/" + id, owner, null, 204);
        run("DELETE", MOODS + "/" + id, owner, null, 404);
        assertThat(count(owner)).isZero();
    }

    @Test
    void keepsManualMoodsAfterAiWithdrawalAndCascadesAccountDeletion() throws Exception {
        var owner = account("UTC", "1.0", false);
        String consents = "/api/v1/users/me/consents";
        run("POST", consents, owner, Map.of("policyVersion", "1.0", "consentType", "AI_PROCESSING", "granted", true), 200);
        run("PUT", TODAY, owner, Map.of("moodScore", 3, "note", "Synthetic"), 201);
        run("POST", consents, owner, Map.of("policyVersion", "1.0", "consentType", "AI_PROCESSING", "granted", false), 200);
        run("PUT", TODAY, owner, Map.of("moodScore", 1), 200);
        assertThat(count(owner)).isEqualTo(1);
        run("DELETE", "/api/v1/users/me", owner, Map.of("password", PASSWORD, "confirmation", "DELETE"), 204);
        assertThat(count(owner)).isZero();
    }

    @Test
    void capsMutationAttempts() throws Exception {
        var owner = account("UTC", "1.0", false);
        for (int attempt = 0; attempt < 20; attempt++) {
            run("DELETE", MOODS + "/" + UUID.randomUUID(), owner, null, 404);
        }
        var response = request("PUT", TODAY, owner, Map.of("moodScore", 1));
        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(response.headers().firstValue("Retry-After")).contains("60");
    }

    private Account account(String zone, String policy, boolean admin) throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        UUID id = jdbc.queryForObject("INSERT INTO users(name,email,password_hash,role) VALUES ('Synthetic',?,?,?) RETURNING id",
                UUID.class, email, passwordHash, admin ? "ADMIN" : "USER");
        jdbc.update("INSERT INTO user_preferences(user_id,timezone) VALUES (?,?)", id, zone);
        jdbc.update("INSERT INTO consent_events(user_id,consent_type,policy_version,granted) VALUES (?,'PRIVACY_POLICY',?,TRUE)",
                id, policy);
        var login = run("POST", "/api/v1/auth/login", null, Map.of("email", email, "password", PASSWORD), 200);
        return new Account(id, login.path("accessToken").asString());
    }

    private UUID seed(Account account, String day, int score) {
        return jdbc.queryForObject("""
                INSERT INTO mood_entries(user_id,entry_date,mood_score,mood_label,note)
                VALUES (?,?,?,?, 'Private synthetic note') RETURNING id
                """, UUID.class, account.id(), LocalDate.parse(day), score, MoodLabel.fromScore(score).name());
    }

    private long count(Account owner) {
        return jdbc.queryForObject("SELECT count(*) FROM mood_entries WHERE user_id=?", Long.class, owner.id());
    }

    private JsonNode run(String method, String path, Account owner, Map<String, ?> body, int status) throws Exception {
        var result = request(method, path, owner, body);
        assertThat(result.statusCode()).as("%s %s", method, path).isEqualTo(status);
        return result.body().isEmpty() ? null : json.readTree(result.body());
    }

    private HttpResponse<String> request(String method, String path, Account owner, Map<String, ?> body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("Origin", "http://localhost:5173").header("X-MindReflect-CSRF", "1");
        if (owner != null) builder.header("Authorization", "Bearer " + owner.access());
        if (body != null) builder.header("Content-Type", "application/json");
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        return http.send(builder.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Account(UUID id, String access) {
    }

    @TestConfiguration
    static class TestTime {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    static class TestClock extends Clock {
        volatile Instant now = Instant.parse("2026-12-18T00:30:00Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
