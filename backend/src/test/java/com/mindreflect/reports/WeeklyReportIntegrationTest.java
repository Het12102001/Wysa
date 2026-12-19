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
        assertThat(payload).contains("response_format", "json_object");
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
        long waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(22);
        JsonNode last;
        do {
            last = call("GET", PATH + "/" + id, owner, null, 200);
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
