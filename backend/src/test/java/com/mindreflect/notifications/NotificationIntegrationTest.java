package com.mindreflect.notifications;

import java.io.IOException;
import java.net.InetSocketAddress;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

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

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles({"dev", "auth-test"})
@Import(NotificationIntegrationTest.TestTime.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
class NotificationIntegrationTest {
    private static final String ROOT = "/api/v1/notifications";
    private static final String PASSWORD = "SyntheticNotification@123";
    private static final Instant NOW = Instant.parse("2026-06-01T09:00:00Z");
    private static final List<Mail> MAIL = new CopyOnWriteArrayList<>();
    private static volatile int emailStatus;
    private static HttpServer mock;

    @Container @ServiceConnection static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void provider(DynamicPropertyRegistry settings) throws IOException {
        mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mock.createContext("/emails", exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                MAIL.add(new Mail(exchange.getRequestHeaders().getFirst("Idempotency-Key"), body));
                exchange.sendResponseHeaders(emailStatus, -1);
            }
        });
        mock.start();
        settings.add("app.notifications.email-mode", () -> "mock");
        settings.add("app.notifications.mock-endpoint", () -> "http://127.0.0.1:" + mock.getAddress().getPort() + "/emails");
        settings.add("app.notifications.public-origin", () -> "http://localhost:5173");
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder passwords;
    @Autowired private MutableClock clock;
    @Autowired private NotificationRepository rows;
    @Autowired private NotificationDelivery delivery;
    @Autowired private NotificationEmailProvider email;
    @LocalServerPort private int port;
    private final HttpClient http = HttpClient.newHttpClient();
    private String hash;

    @BeforeAll void hashPassword() { hash = passwords.encode(PASSWORD); }
    @AfterAll void closeMock() { mock.stop(0); }

    @BeforeEach void reset() {
        jdbc.update("DELETE FROM users");
        clock.now = NOW;
        MAIL.clear();
        emailStatus = 200;
    }

    @Test
    void concurrentScansAndRestartCreateOneReminderPerPeriodWithoutCreatingReports() throws Exception {
        var owner = eligible(false);
        var empty = account(true, false);
        try (var parallel = Executors.newFixedThreadPool(4)) {
            var results = new ArrayList<java.util.concurrent.Future<?>>();
            for (int turn = 0; turn < 4; turn++) results.add(parallel.submit(() -> scheduler().scan()));
            for (var result : results) result.get();
        }
        jdbc.update("UPDATE user_preferences SET next_reminder_check_at='-infinity' WHERE user_id=?", owner.id);
        scheduler().scan();
        assertThat(count(owner)).isEqualTo(2);
        assertThat(count(empty)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reports", Long.class)).isZero();
        assertThat(call("GET", ROOT + "/unread-count", owner, null, 200).path("count").asInt()).isEqualTo(2);
        var page = call("GET", ROOT + "?size=1", owner, null, 200);
        assertThat(page.path("items").size()).isEqualTo(1);
        assertThat(page.path("hasNext").asBoolean()).isTrue();
        var next = call("GET", ROOT + "?size=1&page=1", owner, null, 200);
        assertThat(next.path("items").get(0).path("id")).isNotEqualTo(page.path("items").get(0).path("id"));
        assertThat(page.toString()).doesNotContain("synthetic private mood note", "moodScore", "email");
    }

    @Test
    void readOwnershipExactHistoricalDestinationsAndAttribution() throws Exception {
        var owner = eligible(false);
        var other = account(true, false);
        scheduler().scan();
        UUID weekly = id(owner, "WEEKLY");
        UUID monthly = id(owner, "MONTHLY");
        call("GET", ROOT, null, null, 401);
        call("PATCH", ROOT + "/" + weekly + "/read", other, null, 404);
        call("POST", ROOT + "/" + weekly + "/open", other, Map.of("channel", "IN_APP"), 404);
        call("PATCH", ROOT + "/" + monthly + "/read", owner, null, 204);
        call("PATCH", ROOT + "/" + monthly + "/read", owner, null, 204);
        assertThat(call("GET", ROOT + "/unread-count", owner, null, 200).path("count").asInt()).isEqualTo(1);
        clock.now = NOW.plus(Duration.ofDays(7));
        call("GET", ROOT, owner, null, 401);
        owner = login(owner.id, jdbc.queryForObject("SELECT email FROM users WHERE id=?", String.class, owner.id));
        var destination = call("POST", ROOT + "/" + weekly + "/open", owner, Map.of("channel", "IN_APP"), 200);
        assertThat(destination.path("periodStart").asString()).isEqualTo("2026-05-25");
        assertThat(destination.path("reportId").isNull()).isTrue();
        assertThat(call("GET", "/api/v1/reports/weekly/availability?weekStart=2026-05-25", owner, null, 200)
                .path("status").asString()).isEqualTo("NOT_GENERATED");
        var report = generateWeekly(owner);
        call("POST", ROOT + "/" + weekly + "/report-opened", owner, Map.of("channel", "IN_APP", "reportId", report), 204);
        call("POST", ROOT + "/" + weekly + "/report-opened", owner, Map.of("channel", "IN_APP", "reportId", report), 204);
        assertThat(jdbc.queryForObject("SELECT attributed_at IS NOT NULL FROM notifications WHERE id=?", Boolean.class, weekly)).isTrue();
        assertThat(call("POST", ROOT + "/" + weekly + "/open", owner, Map.of("channel", "IN_APP"), 200)
                .path("reportId").asString()).isEqualTo(report.toString());
        call("PATCH", ROOT + "/read-all", owner, null, 204);
        assertThat(call("GET", ROOT + "/unread-count", owner, null, 200).path("count").asInt()).isZero();
    }

    @Test
    void suppressesAViewedWeekAndRetainsTheMonthlyReminder() throws Exception {
        var owner = eligible(false);
        clock.now = NOW.minusSeconds(20);
        var report = generateWeekly(owner);
        call("POST", "/api/v1/reports/weekly/" + report + "/events", owner, Map.of("type", "OPENED"), 204);
        clock.now = NOW;
        scheduler().scan();
        assertThat(count(owner)).isEqualTo(1);
        assertThat(id(owner, "MONTHLY")).isNotNull();
    }

    @Test
    void suppressesEmptyDestinationsAndDeletesDataOnPrivacyWithdrawalAndAccountRemoval() throws Exception {
        var owner = eligible(false);
        scheduler().scan();
        UUID weekly = id(owner, "WEEKLY");
        jdbc.update("DELETE FROM mood_entries WHERE user_id=?", owner.id);
        assertThat(call("GET", ROOT + "/unread-count", owner, null, 200).path("count").asInt()).isZero();
        call("POST", ROOT + "/" + weekly + "/open", owner, Map.of("channel", "IN_APP"), 409);
        call("POST", "/api/v1/users/me/consents", owner,
                Map.of("policyVersion", "1.0", "consentType", "PRIVACY_POLICY", "granted", false), 200);
        call("GET", ROOT, owner, null, 403);
        assertThat(count(owner)).isZero();
        var deleted = eligible(false);
        scheduler().scan();
        assertThat(count(deleted)).isEqualTo(2);
        jdbc.update("DELETE FROM users WHERE id=?", deleted.id);
        assertThat(count(deleted)).isZero();
    }

    @Test
    void rejectsUnverifiedOptInAndKeepsQuietHoursAndNotificationPreferences() throws Exception {
        var owner = eligible(false);
        call("PUT", ROOT + "/preferences", owner, choices(true, true, true, true, "23:30"), 409);
        var saved = call("PUT", ROOT + "/preferences", owner, choices(true, false, true, false, "23:30"), 200);
        assertThat(saved.path("emailVerified").asBoolean()).isFalse();
        assertThat(saved.path("monthly").asBoolean()).isFalse();
        assertThat(saved.path("deliveryTime").asString()).startsWith("23:30");
        var timezone = call("PATCH", "/api/v1/users/me/preferences", owner, Map.of("timezone", "UTC"), 200);
        assertThat(timezone.path("monthlyReportEnabled").asBoolean()).isFalse();
        clock.now = Instant.parse("2026-06-01T23:59:00Z");
        scheduler().scan();
        assertThat(count(owner)).isZero();
        clock.now = Instant.parse("2026-06-02T08:00:00Z");
        scheduler().scan();
        assertThat(count(owner)).isEqualTo(1);
        assertThat(MAIL).isEmpty();
        call("PUT", ROOT + "/preferences", owner, choices(true, true, true, false, "09:00:32"), 400);
    }

    @Test
    void respectsOwnerTimezoneCatchesUpAndSkipsExpiredPeriods() throws Exception {
        var owner = eligible(false);
        jdbc.update("UPDATE user_preferences SET timezone='Asia/Kolkata' WHERE user_id=?", owner.id);
        clock.now = Instant.parse("2026-06-01T03:29:00Z");
        scheduler().scan();
        assertThat(count(owner)).isZero();
        clock.now = Instant.parse("2026-06-01T05:00:00Z");
        scheduler().scan();
        assertThat(count(owner)).isEqualTo(2);
        var expired = eligible(false);
        clock.now = NOW.plus(Duration.ofHours(24));
        scheduler().scan();
        assertThat(count(expired)).isZero();
    }

    @Test
    void consolidatesEmailAndRetriesUncertainOutcomesWithTheSamePayloadAndKey() throws Exception {
        var owner = eligible(true);
        call("PUT", ROOT + "/preferences", owner, choices(true, true, true, true, "09:00"), 200);
        emailStatus = 503;
        scheduler().scan();
        assertThat(count(owner)).isEqualTo(2);
        assertThat(MAIL).hasSize(1);
        assertThat(state(owner)).isEqualTo("RETRYABLE:1:true");
        assertThat(MAIL.getFirst().body).contains("View weekly reflection", "View monthly reflection",
                "/settings#notification-preferences").doesNotContain("mood score", "token", "synthetic private");
        scheduler().scan();
        assertThat(MAIL).hasSize(1);
        clock.now = NOW.plus(Duration.ofMinutes(2));
        emailStatus = 200;
        scheduler().scan();
        assertThat(MAIL).hasSize(2);
        assertThat(MAIL.getLast()).isEqualTo(MAIL.getFirst());
        assertThat(state(owner)).isEqualTo("ACCEPTED:2:true");
        call("POST", ROOT + "/" + id(owner, "MONTHLY") + "/open", owner, Map.of("channel", "EMAIL"), 200);
    }

    @Test
    void handlesPermanentFailureAndCancelsPendingEmailOnOptOut() throws Exception {
        var failed = eligible(true);
        call("PUT", ROOT + "/preferences", failed, choices(true, false, true, true, "09:00"), 200);
        emailStatus = 422;
        scheduler().scan();
        assertThat(state(failed)).isEqualTo("FAILED:1:false");
        assertThat(call("GET", ROOT, failed, null, 200).path("items").size()).isEqualTo(1);
        var cancelled = eligible(true);
        call("PUT", ROOT + "/preferences", cancelled, choices(true, true, true, true, "09:00"), 200);
        delivery.process(cancelled.id);
        call("PUT", ROOT + "/preferences", cancelled, choices(true, true, true, false, "09:00"), 200);
        assertThat(state(cancelled)).isEqualTo("SUPPRESSED:0:false");
        scheduler().scan();
        assertThat(MAIL).hasSize(1);
    }

    @Test
    void expiredLeaseReusesTheGroupAndOnlyOneWorkerCanClaimIt() throws Exception {
        var owner = eligible(true);
        call("PUT", ROOT + "/preferences", owner, choices(true, true, false, true, "09:00"), 200);
        delivery.process(owner.id);
        var candidate = rows.dueEmail(NOW, 1).getFirst();
        var lost = delivery.claim(candidate);
        assertThat(lost).isNotNull();
        assertThat(delivery.claim(candidate)).isNull();
        clock.now = NOW.plus(Duration.ofMinutes(3));
        var resumed = delivery.claim(candidate);
        assertThat(resumed.message()).isEqualTo(lost.message());
        assertThat(resumed.token()).isNotEqualTo(lost.token());
        assertThat(resumed.uncertain()).isTrue();
        delivery.finish(lost, NotificationEmailProvider.Outcome.ACCEPTED);
        assertThat(state(owner)).isEqualTo("PROCESSING:2:true");
        delivery.finish(resumed, NotificationEmailProvider.Outcome.ACCEPTED);
        assertThat(state(owner)).isEqualTo("ACCEPTED:2:true");
        assertThat(call("GET", ROOT + "/unread-count", owner, null, 200).path("count").asInt()).isZero();
    }

    private NotificationScheduler scheduler() { return new NotificationScheduler(rows, delivery, email, clock); }

    private UUID generateWeekly(Account owner) throws Exception {
        var report = UUID.fromString(call("POST", "/api/v1/reports/weekly/generate", owner,
                Map.of("weekStart", "2026-05-25"), 202).path("id").asString());
        for (int count = 0; count < 80; count++) {
            if (call("GET", "/api/v1/reports/weekly/" + report, owner, null, 200).path("status").asString().equals("PARTIAL")) {
                return report;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Weekly statistics did not become available");
    }

    private Account eligible(boolean verified) throws Exception {
        var user = account(true, verified);
        jdbc.update("INSERT INTO mood_entries(user_id, entry_date, mood_score, mood_label, note) VALUES (?, ?, 4, 'GOOD', 'synthetic private mood note')",
                user.id, LocalDate.parse("2026-05-27"));
        return user;
    }

    private Account account(boolean privacy, boolean verified) throws Exception {
        String address = UUID.randomUUID() + "@example.test";
        UUID id = jdbc.queryForObject("""
                INSERT INTO users(name,email,password_hash,email_verified_at) VALUES ('Synthetic',?,?,CASE WHEN ? THEN now() END)
                RETURNING id
                """, UUID.class, address, hash, verified);
        jdbc.update("INSERT INTO user_preferences(user_id) VALUES (?)", id);
        if (privacy) jdbc.update("INSERT INTO consent_events(user_id,consent_type,policy_version,granted) VALUES (?,'PRIVACY_POLICY','1.0',TRUE)", id);
        return login(id, address);
    }

    private Account login(UUID id, String address) throws Exception {
        var session = call("POST", "/api/v1/auth/login", null, Map.of("email", address, "password", PASSWORD), 200);
        return new Account(id, session.path("accessToken").asString());
    }

    private long count(Account owner) {
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id=?", Long.class, owner.id);
    }

    private UUID id(Account owner, String cadence) {
        return jdbc.queryForObject("SELECT id FROM notifications WHERE user_id=? AND type=?", UUID.class, owner.id, cadence + "_REPORT_AVAILABLE");
    }

    private String state(Account owner) {
        return jdbc.queryForObject("""
                SELECT email_state || ':' || email_attempts || ':' || email_uncertain
                FROM notifications WHERE user_id=? AND email_state <> 'NONE'
                """, String.class, owner.id);
    }

    private Map<String, ?> choices(boolean weekly, boolean monthly, boolean inApp, boolean email, String delivery) {
        return Map.of("weekly", weekly, "monthly", monthly, "inApp", inApp, "email", email,
                "deliveryTime", delivery, "quietStart", "22:00", "quietEnd", "08:00");
    }

    private JsonNode call(String method, String path, Account owner, Map<String, ?> body, int status) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("Origin", "http://localhost:5173").header("X-MindReflect-CSRF", "1");
        if (owner != null) builder.header("Authorization", "Bearer " + owner.access);
        if (body != null) builder.header("Content-Type", "application/json");
        var request = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        var result = http.send(builder.method(method, request).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).as("%s %s", method, path).isEqualTo(status);
        return result.body().isEmpty() ? null : json.readTree(result.body());
    }

    private record Account(UUID id, String access) { }
    private record Mail(String key, String body) { }

    @TestConfiguration static class TestTime {
        @Bean @Primary MutableClock notificationClock() { return new MutableClock(); }
    }

    static final class MutableClock extends Clock {
        volatile Instant now = NOW;
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    }
}
