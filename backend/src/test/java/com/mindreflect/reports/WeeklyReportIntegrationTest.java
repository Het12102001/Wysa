package com.mindreflect.reports;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@ActiveProfiles({"dev", "auth-test"})
@Import(WeeklyReportIntegrationTest.TestTime.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
class WeeklyReportIntegrationTest {
    private static final String PATH = "/api/v1/reports/weekly";
    private static final String MONTHLY = "/api/v1/reports/monthly";
    private static final String MONTHLY_NARRATIVE = """
            {"schemaVersion":1,"overview":{"text":"Work pressure was a recurring topic this month. You also reflected on some quiet breaks.","evidenceRefs":["e1"]},
            "reflections":[],"suggestions":[
            {"title":"Pause after work","description":"If helpful, take a quiet pause after the workday.","evidenceRefs":["e1"]},
            {"title":"Notice what gives you space","description":"You might jot down when a break feels useful.","evidenceRefs":["e1"]}],
            "reflectionQuestion":{"text":"When did a break feel most useful?","evidenceRefs":["e1"]}}
            """;
    private static final String PASSWORD = "SyntheticWeekly@123";
    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    private static final String NARRATIVE = """
            {"schemaVersion":1,"overview":{"text":"Work was a topic this week. You shared what helped you make time for a break.","evidenceRefs":["e1"]},
            "reflections":[{"text":"You made space to reflect on work.","evidenceRefs":["e1"]}],
            "suggestions":[{"title":"Make room for a pause","description":"If it feels manageable, try a short pause during the workday.","evidenceRefs":["e1"]}],
            "reflectionQuestion":{"text":"What made it easier to take a pause?","evidenceRefs":["e1"]}}
            """;
    private static final ObjectMapper MOCK_JSON = JsonMapper.builder().build();
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static volatile Reply next = Reply.success();
    private static volatile String payload;
    private static HttpServer mock;
    private static java.util.concurrent.ExecutorService serverExecutor;

    @Container @ServiceConnection static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void provider(DynamicPropertyRegistry settings) throws IOException {
        mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverExecutor = Executors.newVirtualThreadPerTaskExecutor();
        mock.setExecutor(serverExecutor);
        mock.createContext("/openai/v1/chat/completions", exchange -> {
            try (exchange) {
                Reply reply = next;
                payload = new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                CALLS.incrementAndGet();
                if (reply.entered() != null) {
                    reply.entered().countDown();
                    try { reply.release().await(20, TimeUnit.SECONDS); }
                    catch (InterruptedException finish) { Thread.currentThread().interrupt(); return; }
                }
                var bytes = MOCK_JSON.writeValueAsBytes(Map.of("choices", List.of(Map.of("finish_reason", "stop",
                        "message", Map.of("role", "assistant", "content", reply.content())))));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        mock.start();
        settings.add("app.chat.base-url", () -> "http://127.0.0.1:" + mock.getAddress().getPort() + "/openai/v1");
        settings.add("app.chat.api-key", () -> "synthetic-local-only");
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder encoder;
    @Autowired private MutableClock clock;
    @LocalServerPort private int port;
    private final HttpClient http = HttpClient.newHttpClient();
    private String hash;

    @BeforeAll void hashPassword() { hash = encoder.encode(PASSWORD); }
    @AfterAll void closeProvider() { mock.stop(0); serverExecutor.shutdownNow(); }

    @BeforeEach void reset() {
        next = Reply.success();
        payload = null;
        CALLS.set(0);
        clock.now = NOW;
    }

    @Test
    void emptyUserReturnsAnEmptyStateAndRequestsNoProvider() throws Exception {
        var owner = account(true, false);
        var latest = call("GET", PATH + "/availability", owner, null, 200);
        assertThat(latest.path("period").path("start").asString()).isEqualTo("2026-12-14");
        assertThat(latest.path("period").path("end").asString()).isEqualTo("2026-12-20");
        assertThat(latest.path("status").asString()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(call("POST", PATH + "/generate", owner, null, 200).path("id").isNull()).isTrue();
        call("POST", PATH + "/generate", owner, Map.of("weekStart", "2026-12-21"), 400);
        call("POST", PATH + "/generate", owner, Map.of("weekStart", "2026-12-13"), 400);
        call("POST", PATH + "/generate", owner, Map.of("weekStart", "2026-01-05"), 400);
        assertThat(reportCount(owner)).isZero();
        assertThat(CALLS).hasValue(0);
    }

    @Test
    void moodOnlyReusesSummaryAndSupportsHistoryFeedbackAndDeduplicatedEvents() throws Exception {
        var owner = account(false, false);
        var foreign = account(true, false);
        mood(owner, "2026-12-14", 3);
        mood(owner, "2026-12-16", 4);
        mood(owner, "2026-12-20", 5);
        mood(owner, "2026-12-07", 2);
        mood(owner, "2026-12-08", 2);
        mood(owner, "2026-12-09", 2);
        evidence(owner, "2026-12-15T10:00:00Z", false, "Hidden topic");
        UUID id = generate(owner, null);
        var detail = await(id, owner, "PARTIAL");
        assertThat(detail.path("reason").asString()).isEqualTo("MOOD_ONLY");
        assertThat(detail.path("reflection").isNull()).isTrue();
        assertThat(detail.path("statistics").path("mood").path("averageMood").asDouble()).isEqualTo(4.0);
        assertThat(detail.path("statistics").path("mood").path("dailyTrend").get(1).path("moodScore").isNull()).isTrue();
        assertThat(detail.path("statistics").path("mood").path("distribution").path("GOOD").asInt()).isEqualTo(1);
        assertThat(detail.path("statistics").path("comparison").path("averageDifference").asDouble()).isEqualTo(2.0);
        assertThat(detail.path("statistics").path("activity").path("activeDays").asInt()).isEqualTo(3);
        assertThat(detail.path("statistics").path("activity").path("conversations").asInt()).isZero();
        assertThat(detail.toString()).doesNotContain("Private mood note", "Hidden topic");
        assertThat(CALLS).hasValue(0);

        var prior = generate(owner, Map.of("weekStart", "2026-12-07"));
        await(prior, owner, "PARTIAL");
        var history = call("GET", PATH + "?size=1&page=0", owner, null, 200);
        assertThat(history.path("items").get(0).path("id").asString()).isEqualTo(id.toString());
        assertThat(history.path("items").get(0).path("statistics").isNull()).isTrue();
        assertThat(history.path("hasNext").asBoolean()).isTrue();
        assertThat(call("GET", PATH + "?size=1&page=1", owner, null, 200).path("items").get(0).path("id").asString())
                .isEqualTo(prior.toString());

        call("GET", PATH + "/" + id, null, null, 401);
        call("GET", PATH + "/" + id, foreign, null, 404);
        call("PUT", PATH + "/" + id + "/feedback", foreign, Map.of("helpful", true), 404);
        call("PUT", PATH + "/" + id + "/feedback", owner, Map.of("helpful", true, "reason", "RELEVANT"), 200);
        var changed = call("PUT", PATH + "/" + id + "/feedback", owner, Map.of("helpful", false, "reason", "TOO_GENERIC"), 200);
        assertThat(changed.path("helpful").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM report_feedback WHERE report_id=?", Long.class, id)).isEqualTo(1);

        call("POST", PATH + "/" + id + "/events", owner, Map.of("type", "OPENED"), 204);
        var opened = jdbc.queryForObject("SELECT opened_at FROM reports WHERE id=?", Timestamp.class, id);
        call("POST", PATH + "/" + id + "/events", owner, Map.of("type", "OPENED"), 204);
        assertThat(jdbc.queryForObject("SELECT returned_at FROM reports WHERE id=?", Timestamp.class, id)).isNull();
        call("POST", PATH + "/" + id + "/events", owner, Map.of("type", "ENGAGED"), 204);
        clock.now = NOW.plus(Duration.ofMinutes(31));
        call("POST", PATH + "/" + id + "/events", owner, Map.of("type", "OPENED"), 204);
        assertThat(jdbc.queryForObject("SELECT opened_at FROM reports WHERE id=?", Timestamp.class, id)).isEqualTo(opened);
        assertThat(jdbc.queryForObject("SELECT returned_at FROM reports WHERE id=?", Timestamp.class, id)).isNotNull();
    }

    @Test
    void attributesOnlyConfinedEvidenceDeduplicatesActivityAndInvalidatesDeletedSources() throws Exception {
        var owner = account(true, false);
        UUID source = evidence(owner, "2026-12-15T10:00:00Z", false, "Work pressure");
        evidence(owner, "2026-12-15T11:00:00Z", false, "work pressure");
        evidence(owner, "2026-12-16T10:00:00Z", true, "Cross-period topic");
        mood(owner, "2026-12-15", 4);
        var id = generate(owner, null);
        var result = await(id, owner, "COMPLETED");
        assertThat(result.path("statistics").path("activity").path("activeDays").asInt()).isEqualTo(2);
        assertThat(result.path("statistics").path("activity").path("conversations").asInt()).isEqualTo(3);
        assertThat(result.path("statistics").path("coverage").path("availableInsights").asInt()).isEqualTo(2);
        assertThat(result.path("statistics").path("coverage").path("conversationsWithoutInsights").asInt()).isEqualTo(1);
        assertThat(result.path("statistics").path("comparison").path("averageDifference").isNull()).isTrue();
        assertThat(result.path("statistics").path("evidence").get(0).path("observations").asInt()).isEqualTo(2);
        assertThat(result.toString()).doesNotContain("Cross-period topic", source.toString());
        assertThat(payload).doesNotContain("Cross-period topic", "Private raw message", "Private mood note", owner.id().toString(), "averageMood");
        assertThat(payload).contains("response_format", "json_schema", "report_reflection");
        assertThat(call("POST", PATH + "/generate", owner, null, 200).path("id").asString()).isEqualTo(id.toString());
        assertThat(CALLS).hasValue(1);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO reports(user_id,report_type,period_start,period_end,timezone)
                VALUES (?,'WEEKLY',DATE '2026-12-14', DATE '2026-12-20','UTC')
                """, owner.id())).isInstanceOf(DataIntegrityViolationException.class);

        call("DELETE", "/api/v1/conversations/" + source, owner, null, 204);
        var stale = call("GET", PATH + "/" + id, owner, null, 200);
        assertThat(stale.path("status").asString()).isEqualTo("STALE");
        assertThat(stale.path("statistics").isNull()).isTrue();
        assertThat(stale.path("reflection").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT statistics::text FROM reports WHERE id=?", String.class, id)).isEqualTo("{}");
        call("POST", PATH + "/" + id + "/retry", owner, null, 202);
        assertThat(await(id, owner, "COMPLETED").path("statistics").path("coverage").path("availableInsights").asInt()).isEqualTo(1);
    }

    @Test
    void providerOutageKeepsStatisticsAndAllowsAControlledRetryForConversationOnly() throws Exception {
        var owner = account(true, false);
        evidence(owner, "2026-12-18T18:30:00Z", false, "Work pressure");
        next = new Reply(503, "", null, null);
        UUID id = generate(owner, null);
        var partial = await(id, owner, "PARTIAL");
        assertThat(partial.path("reason").asString()).isEqualTo("PROVIDER_UNAVAILABLE");
        assertThat(partial.path("retryable").asBoolean()).isTrue();
        assertThat(partial.path("statistics").path("mood").path("averageMood").isNull()).isTrue();
        assertThat(partial.path("statistics").path("mood").path("dailyTrend").size()).isEqualTo(7);
        assertThat(partial.path("reflection").isNull()).isTrue();
        call("POST", PATH + "/" + id + "/retry", owner, null, 429);
        assertThat(CALLS).hasValue(1);
        clock.now = NOW.plusSeconds(6);
        next = Reply.success();
        call("POST", PATH + "/" + id + "/retry", owner, null, 202);
        assertThat(await(id, owner, "COMPLETED").path("reflection").path("details").path("suggestions").size()).isEqualTo(1);
        assertThat(CALLS).hasValue(2);
    }

    @Test
    void duplicateRequestsShareOneJobAndAConcurrentSourceDeleteDiscardsItsOutput() throws Exception {
        var owner = account(true, false);
        UUID source = evidence(owner, "2026-12-17T10:00:00Z", false, "Work pressure");
        var paused = Reply.paused();
        next = paused;
        UUID id;
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = threads.submit(() -> generate(owner, null));
            var second = threads.submit(() -> generate(owner, null));
            id = first.get(30, TimeUnit.SECONDS);
            assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo(id);
            assertThat(paused.entered().await(10, TimeUnit.SECONDS)).isTrue();
            call("DELETE", "/api/v1/conversations/" + source, owner, null, 204);
            assertThat(await(id, owner, "STALE").path("statistics").isNull()).isTrue();
        } finally {
            paused.release().countDown();
        }
        assertThat(reportCount(owner)).isEqualTo(1);
        assertThat(CALLS).hasValue(1);
    }

    @Test
    void withdrawalDuringGenerationDeletesReportsAndAccountDeletionCascadesFeedback() throws Exception {
        var owner = account(true, false);
        mood(owner, "2026-12-16", 3);
        evidence(owner, "2026-12-17T10:00:00Z", false, "Work pressure");
        var paused = Reply.paused();
        next = paused;
        UUID id = generate(owner, null);
        try {
            assertThat(paused.entered().await(10, TimeUnit.SECONDS)).isTrue();
            call("POST", "/api/v1/users/me/consents", owner,
                    Map.of("policyVersion", "1.0", "consentType", "CONVERSATION_ANALYSIS", "granted", false), 200);
            call("GET", PATH + "/" + id, owner, null, 404);
            assertThat(reportCount(owner)).isZero();
        } finally {
            paused.release().countDown();
        }
        UUID fallback = generate(owner, null);
        assertThat(await(fallback, owner, "PARTIAL").path("reason").asString()).isEqualTo("MOOD_ONLY");
        assertThat(CALLS).hasValue(1);
        call("PUT", PATH + "/" + fallback + "/feedback", owner, Map.of("helpful", true), 200);
        call("DELETE", "/api/v1/users/me", owner, Map.of("password", PASSWORD, "confirmation", "DELETE"), 204);
        assertThat(reportCount(owner)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM report_feedback WHERE report_id=?", Long.class, fallback)).isZero();
    }

    @Test
    void moodChangesInvalidateSnapshotAndOriginalTimezoneSurvivesRegeneration() throws Exception {
        var owner = account(false, false);
        mood(owner, "2026-12-15", 4);
        var id = generate(owner, null);
        assertThat(await(id, owner, "PARTIAL").path("period").path("timezone").asString()).isEqualTo("Asia/Kolkata");
        jdbc.update("UPDATE user_preferences SET timezone='America/Los_Angeles' WHERE user_id=?", owner.id());
        jdbc.update("UPDATE mood_entries SET mood_score=1,mood_label='VERY_LOW' WHERE user_id=?", owner.id());
        assertThat(call("GET", PATH + "/" + id, owner, null, 200).path("status").asString()).isEqualTo("STALE");
        call("POST", PATH + "/" + id + "/retry", owner, null, 202);
        var refreshed = await(id, owner, "PARTIAL");
        assertThat(refreshed.path("period").path("timezone").asString()).isEqualTo("Asia/Kolkata");
        assertThat(refreshed.path("statistics").path("mood").path("averageMood").asDouble()).isEqualTo(1.0);
        jdbc.update("DELETE FROM mood_entries WHERE user_id=?", owner.id());
        assertThat(call("GET", PATH + "/" + id, owner, null, 200).path("status").asString()).isEqualTo("STALE");
        assertThat(call("POST", PATH + "/" + id + "/retry", owner, null, 200).path("status").asString()).isEqualTo("INSUFFICIENT_DATA");
    }

    @Test
    void monthlySupportsHistoricalSelectionAndRequiresOwnershipAndPrivacy() throws Exception {
        var owner = account(false, false);
        var other = account(false, true);
        var empty = call("GET", MONTHLY + "/availability", owner, null, 200);
        assertThat(empty.path("period").path("start").asString()).isEqualTo("2026-11-01");
        assertThat(empty.path("period").path("end").asString()).isEqualTo("2026-11-30");
        assertThat(empty.path("status").asString()).isEqualTo("INSUFFICIENT_DATA");
        call("POST", MONTHLY + "/generate", owner, Map.of("month", "2026-12"), 400);
        call("POST", MONTHLY + "/generate", owner, Map.of("month", "2026-9"), 400);
        call("GET", MONTHLY + "/availability?month=2025-11", owner, null, 400);
        call("GET", MONTHLY + "/availability", null, null, 401);
        mood(owner, "2026-10-05", 2);
        var id = generateMonth(owner, "2026-10");
        var snapshot = awaitAt(MONTHLY, id, owner, "PARTIAL");
        assertThat(snapshot.path("period").path("end").asString()).isEqualTo("2026-10-31");
        assertThat(snapshot.path("statistics").path("mood").path("dailyTrend").size()).isEqualTo(31);
        assertThat(call("POST", MONTHLY + "/generate", owner, Map.of("month", "2026-10"), 200).path("id").asString()).isEqualTo(id.toString());
        assertThat(call("GET", MONTHLY + "?size=1", owner, null, 200).path("items").get(0).path("id").asString()).isEqualTo(id.toString());
        assertThat(call("GET", PATH + "?size=1", owner, null, 200).path("items").isEmpty()).isTrue();
        call("GET", MONTHLY + "/" + id, other, null, 404);
        call("GET", PATH + "/" + id, owner, null, 404);
        call("PUT", MONTHLY + "/" + id + "/feedback", other, Map.of("helpful", true), 404);
        jdbc.update("DELETE FROM consent_events WHERE user_id=? AND consent_type='PRIVACY_POLICY'", owner.id());
        assertThat(call("GET", MONTHLY + "/availability", owner, null, 200).path("status").asString()).isEqualTo("CONSENT_REQUIRED");
        call("GET", MONTHLY + "/" + id, owner, null, 403);
        assertThat(CALLS).hasValue(0);
    }

    @Test
    void monthlyCalculatesClippedWeeksMoodExtremaAndNormalizedComparisons() throws Exception {
        var owner = account(true, false);
        int[] scores = {2, 4, 4, 3, 5, 4, 5};
        int[] days = {1, 2, 3, 10, 12, 21, 30};
        for (int index = 0; index < days.length; index++) {
            mood(owner, "2026-11-%02d".formatted(days[index]), scores[index]);
            mood(owner, "2026-10-%02d".formatted(index + 1), 2);
        }
        UUID conv = jdbc.queryForObject("INSERT INTO conversations(user_id) VALUES (?) RETURNING id", UUID.class, owner.id());
        for (String instant : List.of("2026-10-31T20:00:00Z", "2026-11-29T19:00:00Z", "2026-11-29T20:00:00Z", "2026-11-30T19:30:00Z")) {
            jdbc.update("INSERT INTO messages(conversation_id,sender,content,created_at) VALUES (?,'USER','Synthetic scope',?)",
                    conv, Timestamp.from(Instant.parse(instant)));
        }
        var id = generateMonth(owner, null);
        var stats = awaitAt(MONTHLY, id, owner, "PARTIAL").path("statistics");
        var month = stats.path("month");
        assertThat(stats.path("mood").path("dailyTrend").size()).isEqualTo(30);
        assertThat(stats.path("mood").path("dailyTrend").get(3).path("moodScore").isNull()).isTrue();
        assertThat(stats.path("mood").path("averageMood").asDouble()).isEqualTo(3.9);
        assertThat(stats.path("mood").path("distribution").path("GOOD").asInt()).isEqualTo(3);
        assertThat(stats.path("comparison").path("averageDifference").asDouble()).isEqualTo(1.9);
        assertThat(month.path("highestDays").get(0).asString()).isEqualTo("2026-11-12");
        assertThat(month.path("highestDays").get(1).asString()).isEqualTo("2026-11-30");
        assertThat(month.path("lowestDays").get(0).asString()).isEqualTo("2026-11-01");
        assertThat(month.path("mostFrequentMoods").get(0).asString()).isEqualTo("GOOD");
        var weeks = month.path("weeks");
        assertThat(weeks.size()).isEqualTo(6);
        assertThat(weeks.get(0).path("start").asString()).isEqualTo("2026-11-01");
        assertThat(weeks.get(0).path("end").asString()).isEqualTo("2026-11-01");
        assertThat(weeks.get(0).path("partial").asBoolean()).isTrue();
        assertThat(weeks.get(1).path("partial").asBoolean()).isFalse();
        assertThat(weeks.get(5).path("end").asString()).isEqualTo("2026-11-30");
        assertThat(weeks.get(5).path("conversations").asInt()).isEqualTo(1);
        assertThat(weeks.get(5).path("activeDays").asInt()).isEqualTo(1);
        assertThat(stats.path("activity").path("conversations").asInt()).isEqualTo(1);
        assertThat(stats.path("activity").path("messages").asInt()).isEqualTo(3);
        assertThat(month.path("previousComparison").path("checkInsThisMonth").asDouble()).isEqualTo(23.3);
        assertThat(month.path("previousComparison").path("checkInsPreviousMonth").asDouble()).isEqualTo(22.6);
        assertThat(month.path("previousComparison").path("conversationsThisMonth").asDouble()).isEqualTo(0.2);
        assertThat(CALLS).hasValue(0);
    }

    @Test
    void monthlyUsesScopedRecurringThemesAndTracksComparisonAndFeedback() throws Exception {
        var owner = account(true, false);
        var previous = evidence(owner, "2026-10-08T10:00:00Z", false, "Evening planning");
        evidence(owner, "2026-10-17T10:00:00Z", false, "Evening planning");
        evidence(owner, "2026-11-11T10:00:00Z", false, "Work pressure");
        evidence(owner, "2026-11-15T10:00:00Z", false, "work pressure");
        evidence(owner, "2026-11-19T10:00:00Z", false, "One quiet evening");
        evidence(owner, "2026-11-03T10:00:00Z", true, "Cross-month conversation");
        mood(owner, "2026-11-02", 3);
        next = new Reply(200, MONTHLY_NARRATIVE, null, null);
        UUID id = generateMonth(owner, null);
        var completed = awaitAt(MONTHLY, id, owner, "COMPLETED");
        var stats = completed.path("statistics");
        assertThat(stats.path("coverage").path("availableInsights").asLong()).isEqualTo(3);
        assertThat(stats.path("evidence").get(0).path("observations").asInt()).isEqualTo(2);
        assertThat(stats.path("comparison").path("averageDifference").isNull()).isTrue();
        assertThat(stats.path("month").path("themeComparisonAvailable").asBoolean()).isTrue();
        assertThat(stats.path("month").path("themeChanges").size()).isEqualTo(2);
        assertThat(completed.toString()).doesNotContain("Cross-month conversation");
        assertThat(payload).contains("monthly-reflection-v1", "RECURRING_THEME", "SINGLE_THEME");
        assertThat(payload).doesNotContain("Evening planning", "Cross-month conversation", "Private raw message", "averageMood");
        assertThat(CALLS).hasValue(1);
        call("POST", MONTHLY + "/" + id + "/events", owner, Map.of("type", "OPENED"), 204);
        call("POST", MONTHLY + "/" + id + "/events", owner, Map.of("type", "COMPARISON_VIEWED"), 204);
        clock.now = NOW.plusSeconds(5);
        call("POST", MONTHLY + "/" + id + "/events", owner, Map.of("type", "COMPARISON_VIEWED"), 204);
        assertThat(jdbc.queryForObject("SELECT comparison_viewed_at FROM reports WHERE id=?", Timestamp.class, id).toInstant()).isEqualTo(NOW);
        call("PUT", MONTHLY + "/" + id + "/feedback", owner, Map.of("helpful", true, "reason", "RELEVANT"), 200);
        call("PUT", MONTHLY + "/" + id + "/feedback", owner, Map.of("helpful", false, "reason", "TOO_GENERIC"), 200);
        assertThat(jdbc.queryForObject("SELECT feedback FROM report_feedback WHERE report_id=?", String.class, id)).isEqualTo("TOO_GENERIC");
        call("DELETE", "/api/v1/conversations/" + previous, owner, null, 204);
        var invalidated = call("GET", MONTHLY + "/" + id, owner, null, 200);
        assertThat(invalidated.path("status").asString()).isEqualTo("STALE");
        assertThat(invalidated.path("statistics").isNull()).isTrue();
    }

    @Test
    void monthlyProviderFailuresKeepStatisticsAndPersistOnlyValidRetries() throws Exception {
        var owner = account(true, false);
        evidence(owner, "2026-11-11T10:00:00Z", false, "Work pressure");
        evidence(owner, "2026-11-12T10:00:00Z", false, "Work pressure");
        next = new Reply(503, "", null, null);
        UUID id = generateMonth(owner, null);
        var outage = awaitAt(MONTHLY, id, owner, "PARTIAL");
        assertThat(outage.path("reason").asString()).isEqualTo("PROVIDER_UNAVAILABLE");
        assertThat(outage.path("statistics").path("mood").path("averageMood").isNull()).isTrue();
        call("POST", MONTHLY + "/" + id + "/retry", owner, null, 429);
        clock.now = NOW.plusSeconds(6);
        next = new Reply(200, MONTHLY_NARRATIVE.replace("e1", "unavailable-reference"), null, null);
        call("POST", MONTHLY + "/" + id + "/retry", owner, null, 202);
        var attempted = awaitAt(MONTHLY, id, owner, "PARTIAL");
        assertThat(attempted.path("reason").asString()).isEqualTo("INVALID_PROVIDER_OUTPUT");
        assertThat(attempted.path("reflection").isNull()).isTrue();
        next = new Reply(200, MONTHLY_NARRATIVE, null, null);
        clock.now = NOW.plusSeconds(12);
        call("POST", MONTHLY + "/" + id + "/retry", owner, null, 202);
        assertThat(awaitAt(MONTHLY, id, owner, "COMPLETED").path("reflection").path("details").path("suggestions").size()).isEqualTo(2);
        assertThat(CALLS).hasValue(3);
    }

    @Test
    void monthlyAndWeeklySnapshotsInvalidateTogetherAndMonthlyKeepsItsTimezone() throws Exception {
        var owner = account(false, false);
        mood(owner, "2026-11-11", 4);
        var id = generateMonth(owner, null);
        awaitAt(MONTHLY, id, owner, "PARTIAL");
        var week = generate(owner, Map.of("weekStart", "2026-11-09"));
        await(week, owner, "PARTIAL");
        jdbc.update("UPDATE user_preferences SET timezone='America/Los_Angeles' WHERE user_id=?", owner.id());
        jdbc.update("UPDATE mood_entries SET mood_score=3,mood_label='NEUTRAL' WHERE user_id=?", owner.id());
        assertThat(call("GET", PATH + "/" + week, owner, null, 200).path("status").asString()).isEqualTo("STALE");
        assertThat(call("GET", MONTHLY + "/" + id, owner, null, 200).path("status").asString()).isEqualTo("STALE");
        call("POST", MONTHLY + "/" + id + "/retry", owner, null, 202);
        var stored = awaitAt(MONTHLY, id, owner, "PARTIAL");
        assertThat(stored.path("period").path("timezone").asString()).isEqualTo("Asia/Kolkata");
        assertThat(stored.path("statistics").path("mood").path("averageMood").asInt()).isEqualTo(3);
    }

    @Test
    void monthlySourceInvalidationUsesLocalDatesWhenMidnightRepeats() throws Exception {
        var owner = account(true, false);
        jdbc.update("UPDATE user_preferences SET timezone='America/Havana' WHERE user_id=?", owner.id());
        mood(owner, "2026-10-14", 4);
        var october = generateMonth(owner, "2026-10");
        awaitAt(MONTHLY, october, owner, "PARTIAL");

        // The first local 00:30 on November 1 already belongs to November.
        evidence(owner, "2026-11-01T04:30:00Z", false, "Evening planning");
        assertThat(call("GET", MONTHLY + "/" + october, owner, null, 200).path("status").asString()).isEqualTo("PARTIAL");

        evidence(owner, "2026-11-01T03:59:00Z", false, "Evening planning");
        assertThat(call("GET", MONTHLY + "/" + october, owner, null, 200).path("status").asString()).isEqualTo("STALE");
    }

    @Test
    void monthlyConcurrentRequestsShareALeaseAndWithdrawalRemovesBothCadences() throws Exception {
        var owner = account(true, false);
        mood(owner, "2026-11-11", 3);
        evidence(owner, "2026-11-11T10:00:00Z", false, "Work pressure");
        evidence(owner, "2026-11-12T10:00:00Z", false, "Work pressure");
        next = new Reply(200, MONTHLY_NARRATIVE, null, null);
        var week = generate(owner, Map.of("weekStart", "2026-11-09"));
        await(week, owner, "COMPLETED");
        var paused = new Reply(200, MONTHLY_NARRATIVE, new CountDownLatch(1), new CountDownLatch(1));
        next = paused;
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = threads.submit(() -> generateMonth(owner, null));
            var second = threads.submit(() -> generateMonth(owner, null));
            var id = first.get(30, TimeUnit.SECONDS);
            assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo(id);
            assertThat(paused.entered().await(10, TimeUnit.SECONDS)).isTrue();
            call("POST", "/api/v1/users/me/consents", owner,
                    Map.of("policyVersion", "1.0", "consentType", "CONVERSATION_ANALYSIS", "granted", false), 200);
            call("GET", MONTHLY + "/" + id, owner, null, 404);
            call("GET", PATH + "/" + week, owner, null, 404);
            assertThat(reportCount(owner)).isZero();
        } finally {
            paused.release().countDown();
        }
        assertThat(CALLS).hasValue(2);
    }

    private UUID generateMonth(Account owner, String month) throws Exception {
        return UUID.fromString(call("POST", MONTHLY + "/generate", owner, month == null ? null : Map.of("month", month), 202)
                .path("id").asString());
    }

    private UUID generate(Account owner, Map<String, ?> body) throws Exception {
        return UUID.fromString(call("POST", PATH + "/generate", owner, body, 202).path("id").asString());
    }

    private Account account(boolean ai, boolean admin) throws Exception {
        String email = "weekly-" + UUID.randomUUID() + "@example.test";
        UUID id = jdbc.queryForObject("INSERT INTO users(name,email,password_hash,role) VALUES ('Weekly synthetic',?,?,?) RETURNING id",
                UUID.class, email, hash, admin ? "ADMIN" : "USER");
        jdbc.update("INSERT INTO user_preferences(user_id,timezone) VALUES (?,'Asia/Kolkata')", id);
        for (String type : ai ? List.of("PRIVACY_POLICY", "AI_PROCESSING", "CONVERSATION_ANALYSIS", "REPORT_GENERATION") : List.of("PRIVACY_POLICY")) {
            jdbc.update("INSERT INTO consent_events(user_id,consent_type,policy_version,granted) VALUES (?,?,'1.0',TRUE)", id, type);
        }
        var session = call("POST", "/api/v1/auth/login", null, Map.of("email", email, "password", PASSWORD), 200);
        return new Account(id, session.path("accessToken").asString());
    }

    private void mood(Account owner, String day, int score) {
        String label = List.of("VERY_LOW", "LOW", "NEUTRAL", "GOOD", "VERY_GOOD").get(score - 1);
        jdbc.update("INSERT INTO mood_entries(user_id,entry_date,mood_score,mood_label,note) VALUES (?,?,?,?, 'Private mood note')",
                owner.id(), LocalDate.parse(day), score, label);
    }

    private UUID evidence(Account owner, String time, boolean crossPeriod, String theme) {
        Instant when = Instant.parse(time);
        UUID conversation = jdbc.queryForObject("INSERT INTO conversations(user_id) VALUES (?) RETURNING id", UUID.class, owner.id());
        if (crossPeriod) jdbc.update("INSERT INTO messages(conversation_id,sender,content,created_at) VALUES (?,'USER','Private raw earlier message',?)",
                conversation, Timestamp.from(when.minus(Duration.ofDays(7))));
        UUID message = jdbc.queryForObject("""
                INSERT INTO messages(conversation_id,sender,content,created_at) VALUES (?,'USER','Private raw message',?) RETURNING id
                """, UUID.class, conversation, Timestamp.from(when));
        jdbc.update("""
                INSERT INTO chat_insights(conversation_id,source_message_id,themes,positive_moments,summary,model_version,prompt_version,
                    analysis_state,schema_version,source_at,input_complete,evidence_quality)
                VALUES (?,?,CAST(? AS JSONB),'["Took a break"]','Discussed work','openai/gpt-oss-120b',
                    'wellness-analysis-v1','COMPLETED',1,?,TRUE,'LIMITED')
                """, conversation, message, json.writeValueAsString(List.of(theme)), Timestamp.from(when));
        return conversation;
    }

    private long reportCount(Account owner) {
        return jdbc.queryForObject("SELECT count(*) FROM reports WHERE user_id=?", Long.class, owner.id());
    }

    private JsonNode await(UUID id, Account owner, String state) throws Exception {
        return awaitAt(PATH, id, owner, state);
    }

    private JsonNode awaitAt(String base, UUID id, Account owner, String state) throws Exception {
        long waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(22);
        JsonNode last;
        do {
            last = call("GET", base + "/" + id, owner, null, 200);
            if (last.path("status").asString().equals(state)) return last;
            Thread.sleep(80);
        } while (System.nanoTime() < waitUntil);
        throw new AssertionError("Expected state " + state + ", got " + last.path("status").asString() + " " + last.path("reason").asString());
    }

    private JsonNode call(String method, String path, Account owner, Map<String, ?> body, int status) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(25))
                .header("Origin", "http://localhost:5173").header("X-MindReflect-CSRF", "1");
        if (owner != null) builder.header("Authorization", "Bearer " + owner.access());
        if (body != null) builder.header("Content-Type", "application/json");
        var request = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        var result = http.send(builder.method(method, request).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).as("%s %s", method, path).isEqualTo(status);
        return result.body().isEmpty() ? null : json.readTree(result.body());
    }

    private record Account(UUID id, String access) {}
    private record Reply(int status, String content, CountDownLatch entered, CountDownLatch release) {
        static Reply success() { return new Reply(200, NARRATIVE, null, null); }
        static Reply paused() { return new Reply(200, NARRATIVE, new CountDownLatch(1), new CountDownLatch(1)); }
    }

    @TestConfiguration static class TestTime {
        @Bean @Primary MutableClock weeklyClock() { return new MutableClock(); }
    }

    static final class MutableClock extends Clock {
        volatile Instant now = NOW;
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    }
}
