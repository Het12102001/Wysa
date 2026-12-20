package com.mindreflect.insights;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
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
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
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

import static com.mindreflect.insights.InsightValidationTest.MESSAGE;
import static com.mindreflect.insights.InsightValidationTest.VALID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@ActiveProfiles({"dev", "auth-test"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS, properties = "app.chat.read-timeout-seconds=2")
class AnalysisIntegrationTest {
    private static final String CONVERSATIONS = "/api/v1/conversations/";
    private static final String PASSWORD = "SyntheticInsight@123";
    private static final AtomicInteger PROVIDER_CALLS = new AtomicInteger();
    private static final ObjectMapper MOCK_JSON = JsonMapper.builder().build();
    private static final Instant SOURCE_TIME = Instant.parse("2026-12-17T20:00:00Z");
    private static volatile MockReply next = MockReply.valid();
    private static volatile String received;
    private static HttpServer provider;
    private static ExecutorService providerExecutor;

    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void mockProvider(DynamicPropertyRegistry settings) throws IOException {
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        providerExecutor = Executors.newVirtualThreadPerTaskExecutor();
        provider.setExecutor(providerExecutor);
        provider.createContext("/openai/v1/chat/completions", exchange -> {
            try (exchange) {
                MockReply reply = next;
                received = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                PROVIDER_CALLS.incrementAndGet();
                if (reply.entered() != null) {
                    reply.entered().countDown();
                    try {
                        reply.release().await(4, TimeUnit.SECONDS);
                    } catch (InterruptedException stop) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Retry-After", "4");
                byte[] body = MOCK_JSON.writeValueAsBytes(Map.of("choices", List.of(Map.of("finish_reason", "stop",
                        "message", Map.of("role", "assistant", "content", reply.output())))));
                exchange.sendResponseHeaders(reply.status(), body.length);
                exchange.getResponseBody().write(body);
            }
        });
        provider.start();
        settings.add("app.chat.base-url", () -> "http://127.0.0.1:" + provider.getAddress().getPort() + "/openai/v1");
        settings.add("app.chat.api-key", () -> "synthetic-loopback-only");
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder encoder;
    @Autowired private ObjectMapper json;
    @Autowired private AnalysisQueryService reports;
    @LocalServerPort private int port;
    private final HttpClient http = HttpClient.newHttpClient();
    private String hash;

    @BeforeAll
    void fixturePassword() { hash = encoder.encode(PASSWORD); }

    @AfterAll
    void shutdownMock() {
        provider.stop(0);
        providerExecutor.shutdownNow();
    }

    @BeforeEach
    void resetMock() {
        PROVIDER_CALLS.set(0);
        next = MockReply.valid();
        received = null;
    }

    @Test
    void persistsValidatedInsightReusesItAndFiltersFutureReportQueries() throws Exception {
        Account owner = account(true, false);
        Account other = account(true, false);
        UUID conversation = conversation(owner);
        UUID source = message(conversation, "USER", MESSAGE + " Email example@example.test.", SOURCE_TIME);
        message(conversation, "ASSISTANT", "Fabricated assistant-only information", SOURCE_TIME.plusMillis(1));
        assertThat(call("GET", url(conversation), owner, null, 200).path("status").asString()).isEqualTo("READY");
        call("POST", url(conversation), owner, null, 202);
        var completed = await(conversation, owner, "COMPLETED");
        assertThat(completed.path("inputComplete").asBoolean()).isTrue();
        assertThat(completed.path("insight").path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(completed.path("insight").path("copingStrategies").get(0).asString()).isEqualTo("Taking a quiet walk");
        assertThat(completed.path("insight").has("summaryEvidence")).isFalse();
        assertThat(call("POST", url(conversation), owner, null, 200).path("status").asString()).isEqualTo("COMPLETED");
        assertThat(PROVIDER_CALLS).hasValue(1);
        assertThat(count(conversation)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT source_message_id FROM chat_insights WHERE conversation_id=?", UUID.class, conversation))
                .isEqualTo(source);
        assertThat(received).doesNotContain("example@example.test", "Fabricated assistant-only information", owner.id().toString());
        var payload = json.readTree(received);
        assertThat(payload.path("response_format").path("type").asString()).isEqualTo("json_schema");
        assertThat(payload.path("response_format").path("json_schema").path("name").asString()).isEqualTo("conversation_insight");
        assertThat(json.readTree(payload.path("messages").get(1).path("content").asString()).size()).isEqualTo(1);
        assertThat(reports.forConversation(owner.id(), conversation, 1)).isPresent();
        LocalDate localDay = LocalDate.parse("2026-12-18");
        assertThat(reports.forPeriod(owner.id(), localDay, localDay, 1)).extracting(AnalysisView::conversationId).containsExactly(conversation);
        assertThat(reports.forPeriod(owner.id(), localDay.minusDays(1), localDay.minusDays(1), 1)).isEmpty();
        assertThat(reports.forPeriod(owner.id(), localDay, localDay, 2)).isEmpty();
        assertThat(reports.forPeriod(other.id(), localDay, localDay, 1)).isEmpty();
        assertThatThrownBy(() -> jdbc.update("UPDATE chat_insights SET lease_id=? WHERE source_message_id=?", UUID.randomUUID(), source))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO chat_insights (conversation_id, source_message_id,model_version,prompt_version) VALUES (?,?,'test','test')",
                conversation, source)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesAuthenticationOwnershipConsentAndEligibilityBeforeProvider() throws Exception {
        var owner = account(false, false);
        var admin = account(true, true);
        UUID conversation = conversation(owner);
        call("GET", url(conversation), null, null, 401);
        call("POST", url(conversation), null, null, 401);
        call("GET", url(conversation), admin, null, 404);
        call("POST", url(conversation), admin, null, 404);
        assertThat(call("GET", url(conversation), owner, null, 200).path("reason").asString()).isEqualTo("CONSENT_REQUIRED");
        call("POST", url(conversation), owner, null, 403);
        grant(owner, "CONVERSATION_ANALYSIS", true);
        assertThat(call("POST", url(conversation), owner, null, 200).path("reason").asString()).isEqualTo("EMPTY_CONVERSATION");
        message(conversation, "USER", "Hello, how are you?", SOURCE_TIME);
        message(conversation, "ASSISTANT", MESSAGE, SOURCE_TIME.plusMillis(1));
        assertThat(call("POST", url(conversation), owner, null, 200).path("reason").asString()).isEqualTo("INSUFFICIENT_CONTENT");
        assertThat(PROVIDER_CALLS).hasValue(0);
        assertThat(count(conversation)).isZero();
    }

    @Test
    void hidesASealedLegacyRecordUntilExplicitlyAnalyzedWithTheCurrentContract() throws Exception {
        var owner = account(true, false);
        UUID conversation = conversation(owner);
        UUID source = message(conversation, "USER", MESSAGE, SOURCE_TIME);
        UUID legacy = jdbc.queryForObject("""
                INSERT INTO chat_insights(conversation_id,source_message_id,emotions,model_version,prompt_version)
                VALUES (?,?,'["legacy emotional signal"]'::jsonb,'legacy','legacy') RETURNING id
                """, UUID.class, conversation, source);
        assertThat(call("GET", url(conversation), owner, null, 200).path("status").asString()).isEqualTo("READY");
        call("POST", url(conversation), owner, null, 202);
        await(conversation, owner, "COMPLETED");
        assertThat(jdbc.queryForObject("SELECT id FROM chat_insights WHERE source_message_id=?", UUID.class, source)).isEqualTo(legacy);
        assertThat(PROVIDER_CALLS).hasValue(1);
    }

    @Test
    void deduplicatesConcurrentRequestsAndDiscardsAnOlderInFlightRevision() throws Exception {
        var owner = account(true, false);
        UUID conversation = populated(owner);
        MockReply delayed = MockReply.paused();
        next = delayed;
        try (var clients = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = clients.submit(() -> http("POST", url(conversation), owner, null));
            var second = clients.submit(() -> http("POST", url(conversation), owner, null));
            assertThat(first.get(6, TimeUnit.SECONDS).statusCode()).isEqualTo(202);
            assertThat(second.get(6, TimeUnit.SECONDS).statusCode()).isEqualTo(202);
            assertThat(delayed.entered().await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(PROVIDER_CALLS).hasValue(1);
            assertThat(count(conversation)).isEqualTo(1);
            message(conversation, "USER", "I also kept notes about my evening routine.", SOURCE_TIME.plusSeconds(2));
            assertThat(call("GET", url(conversation), owner, null, 200).path("status").asString()).isEqualTo("READY");
        } finally {
            delayed.release().countDown();
        }
        awaitStateInDatabase(conversation, "FAILED");
        next = MockReply.valid();
        call("POST", url(conversation), owner, null, 202);
        await(conversation, owner, "COMPLETED");
        assertThat(reports.forPeriod(owner.id(), LocalDate.parse("2026-12-18"), LocalDate.parse("2026-12-18"), 1)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_insights WHERE analysis_state='COMPLETED' AND conversation_id=?",
                Long.class, conversation)).isEqualTo(1);
        assertThat(PROVIDER_CALLS).hasValue(2);
    }

    @Test
    void withdrawalAndRegrantDiscardTheOldLeaseAndRemoveCompletedDerivedData() throws Exception {
        var owner = account(true, false);
        UUID conversation = populated(owner);
        MockReply delayed = MockReply.paused();
        next = delayed;
        call("POST", url(conversation), owner, null, 202);
        try {
            assertThat(delayed.entered().await(5, TimeUnit.SECONDS)).isTrue();
            grant(owner, "CONVERSATION_ANALYSIS", false);
            assertThat(count(conversation)).isZero();
            assertThat(call("GET", url(conversation), owner, null, 200).path("reason").asString()).isEqualTo("CONSENT_REQUIRED");
            grant(owner, "CONVERSATION_ANALYSIS", true);
            assertThat(call("GET", url(conversation), owner, null, 200).path("status").asString()).isEqualTo("READY");
        } finally {
            delayed.release().countDown();
        }
        next = MockReply.valid();
        call("POST", url(conversation), owner, null, 202);
        await(conversation, owner, "COMPLETED");
        assertThat(PROVIDER_CALLS).hasValue(2);
        grant(owner, "AI_PROCESSING", false);
        assertThat(count(conversation)).isZero();
        assertThat(reports.forConversation(owner.id(), conversation, 1)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM messages WHERE conversation_id=?", Long.class, conversation)).isEqualTo(1);
    }

    @Test
    void conversationAndAccountDeletionCascadeBothPendingAndCompletedWork() throws Exception {
        var owner = account(true, false);
        UUID existing = populated(owner);
        UUID deleting = populated(owner);
        call("POST", url(existing), owner, null, 202);
        await(existing, owner, "COMPLETED");
        MockReply delayed = MockReply.paused();
        next = delayed;
        call("POST", url(deleting), owner, null, 202);
        try {
            assertThat(delayed.entered().await(5, TimeUnit.SECONDS)).isTrue();
            call("DELETE", CONVERSATIONS + deleting, owner, null, 204);
            assertThat(count(deleting)).isZero();
            call("GET", url(deleting), owner, null, 404);
            call("DELETE", "/api/v1/users/me", owner, Map.of("password", PASSWORD, "confirmation", "DELETE"), 204);
            assertThat(count(existing)).isZero();
            call("GET", url(existing), owner, null, 401);
        } finally {
            delayed.release().countDown();
        }
        assertThat(count(deleting)).isZero();
    }

    @Test
    void retriesInvalidOutputOnceAndAllowsExplicitRetryAfterFailure() throws Exception {
        var owner = account(true, false);
        UUID conversation = populated(owner);
        next = new MockReply(200, "{malformed", null, null);
        call("POST", url(conversation), owner, null, 202);
        var failed = await(conversation, owner, "FAILED");
        assertThat(failed.path("reason").asString()).isEqualTo("INVALID_PROVIDER_OUTPUT");
        assertThat(failed.path("insight").isNull()).isTrue();
        assertThat(PROVIDER_CALLS).hasValue(2);
        next = MockReply.valid();
        call("POST", url(conversation), owner, null, 202);
        await(conversation, owner, "COMPLETED");
        assertThat(PROVIDER_CALLS).hasValue(3);
        assertThat(count(conversation)).isEqualTo(1);
    }

    @Test
    void handlesTimeoutRateLimitAndStaleLeaseWithoutAutomaticTransportRetry() throws Exception {
        var owner = account(true, false);
        UUID conversation = populated(owner);
        MockReply delayed = MockReply.paused();
        next = delayed;
        call("POST", url(conversation), owner, null, 202);
        try {
            assertThat(await(conversation, owner, "FAILED").path("reason").asString()).isEqualTo("PROVIDER_TIMEOUT");
            assertThat(PROVIDER_CALLS).hasValue(1);
        } finally {
            delayed.release().countDown();
        }
        next = new MockReply(429, "", null, null);
        call("POST", url(conversation), owner, null, 202);
        assertThat(await(conversation, owner, "FAILED").path("reason").asString()).isEqualTo("PROVIDER_RATE_LIMIT");
        var throttled = http("POST", url(conversation), owner, null);
        assertThat(throttled.statusCode()).isEqualTo(429);
        assertThat(throttled.headers().firstValue("Retry-After")).isPresent();
        assertThat(PROVIDER_CALLS).hasValue(2);

        jdbc.update("""
                UPDATE chat_insights SET analysis_state='PROCESSING', failure_code=NULL, lease_id=?,
                lease_until=now()-interval '1 minute' WHERE conversation_id=?
                """, UUID.randomUUID(), conversation);
        assertThat(call("GET", url(conversation), owner, null, 200).path("reason").asString()).isEqualTo("INTERRUPTED");
        next = MockReply.valid();
        call("POST", url(conversation), owner, null, 202);
        await(conversation, owner, "COMPLETED");
        assertThat(PROVIDER_CALLS).hasValue(3);
    }

    private Account account(boolean analysis, boolean admin) throws Exception {
        String email = "insight-" + UUID.randomUUID() + "@example.test";
        UUID id = jdbc.queryForObject("INSERT INTO users(name,email,password_hash,role) VALUES ('Synthetic',?,?,?) RETURNING id",
                UUID.class, email, hash, admin ? "ADMIN" : "USER");
        jdbc.update("INSERT INTO user_preferences(user_id,timezone) VALUES (?,'Asia/Kolkata')", id);
        for (String type : analysis ? List.of("PRIVACY_POLICY", "AI_PROCESSING", "CONVERSATION_ANALYSIS") : List.of("PRIVACY_POLICY", "AI_PROCESSING")) {
            jdbc.update("INSERT INTO consent_events(user_id,consent_type,policy_version,granted) VALUES (?,?,'1.0',TRUE)", id, type);
        }
        var login = call("POST", "/api/v1/auth/login", null, Map.of("email", email, "password", PASSWORD), 200);
        return new Account(id, login.path("accessToken").asString());
    }

    private void grant(Account owner, String type, boolean granted) throws Exception {
        call("POST", "/api/v1/users/me/consents", owner,
                Map.of("policyVersion", "1.0", "consentType", type, "granted", granted), 200);
    }

    private UUID populated(Account owner) {
        UUID id = conversation(owner);
        message(id, "USER", MESSAGE, SOURCE_TIME);
        return id;
    }

    private UUID conversation(Account owner) {
        return jdbc.queryForObject("INSERT INTO conversations(user_id) VALUES (?) RETURNING id", UUID.class, owner.id());
    }

    private UUID message(UUID conversation, String role, String text, Instant instant) {
        return jdbc.queryForObject("INSERT INTO messages(conversation_id,sender,content,created_at) VALUES (?,?,?,?) RETURNING id",
                UUID.class, conversation, role, text, Timestamp.from(instant));
    }

    private long count(UUID conversation) {
        return jdbc.queryForObject("SELECT count(*) FROM chat_insights WHERE conversation_id=?", Long.class, conversation);
    }

    private String url(UUID conversation) { return CONVERSATIONS + conversation + "/analysis"; }

    private JsonNode await(UUID conversation, Account owner, String state) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(9);
        JsonNode latest;
        do {
            latest = call("GET", url(conversation), owner, null, 200);
            if (state.equals(latest.path("status").asString())) return latest;
            Thread.sleep(45);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Expected " + state + ", got " + latest.path("status").asString() + " (" + latest.path("reason").asString() + ")");
    }

    private void awaitStateInDatabase(UUID conversation, String state) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(9);
        do {
            if (jdbc.queryForObject("SELECT count(*) FROM chat_insights WHERE conversation_id=? AND analysis_state=?",
                    Long.class, conversation, state) > 0) return;
            Thread.sleep(45);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Database state did not become " + state);
    }

    private JsonNode call(String method, String path, Account account, Map<String, ?> body, int expected) throws Exception {
        var response = http(method, path, account, body);
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(expected);
        return response.body().isEmpty() ? null : json.readTree(response.body());
    }

    private HttpResponse<String> http(String method, String path, Account account, Map<String, ?> body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(12))
                .header("Origin", "http://localhost:5173").header("X-MindReflect-CSRF", "1");
        if (account != null) builder.header("Authorization", "Bearer " + account.access());
        if (body != null) builder.header("Content-Type", "application/json");
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        return http.send(builder.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Account(UUID id, String access) {}

    private record MockReply(int status, String output, CountDownLatch entered, CountDownLatch release) {
        static MockReply valid() { return new MockReply(200, VALID, null, null); }
        static MockReply paused() { return new MockReply(200, VALID, new CountDownLatch(1), new CountDownLatch(1)); }
    }
}
