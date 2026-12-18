package com.mindreflect.chat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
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
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {"app.cors.allowed-origins=http://localhost:5173", "app.chat.per-day=6",
                "app.chat.per-minute=6", "app.chat.context-max-messages=2", "app.chat.context-max-characters=300",
                "app.chat.read-timeout-seconds=4"})
class ChatIntegrationTest {

    private static final String ROUTE = "/api/v1/conversations";
    private static final String CONSENT = "/api/v1/users/me/consents";
    private static final String PASSWORD = "Reflection@123";
    private static final String ANSWER = "What would help you make space to reflect today?";
    private static final AtomicInteger PROVIDER_CALLS = new AtomicInteger();
    private static volatile MockReply scenario = MockReply.success();
    private static volatile String providerRequest;
    private static volatile String providerAuthorization;
    private static HttpServer server;

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void configureMock(DynamicPropertyRegistry settings) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/openai/v1/chat/completions", exchange -> {
            try (exchange) {
                MockReply reply = scenario;
                providerRequest = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                providerAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
                PROVIDER_CALLS.incrementAndGet();
                if (reply.entered() != null) {
                    reply.entered().countDown();
                    try {
                        reply.release().await(12, TimeUnit.SECONDS);
                    } catch (InterruptedException failure) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                if (reply.status() == 429) exchange.getResponseHeaders().set("Retry-After", "12");
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                byte[] content = reply.json().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(reply.status(), content.length);
                exchange.getResponseBody().write(content);
            }
        });
        server.start();
        settings.add("app.chat.base-url", () -> "http://127.0.0.1:" + server.getAddress().getPort() + "/openai/v1");
        settings.add("app.chat.api-key", () -> "synthetic-test-key");
    }

    @AfterAll
    void stopMock() {
        server.stop(0);
    }

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private PasswordEncoder encoder;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private String baseHash;

    @BeforeAll
    void passwordFixture() {
        baseHash = encoder.encode(PASSWORD);
    }

    @BeforeEach
    void resetProvider() {
        scenario = MockReply.success();
        PROVIDER_CALLS.set(0);
        providerRequest = null;
    }

    @Test
    void managesOwnedConversationsWithPaginationAndStableHistory() throws Exception {
        var owner = account(true, "1.0");
        var other = account(true, "1.0");
        UUID first = create(owner, null);
        UUID second = create(owner, "Patio");
        UUID foreign = create(other, "Private");
        var page = parsed(request("GET", ROUTE + "?page=0&size=1&status=ACTIVE", owner, null, null), 200);
        assertThat(page.path("items").size()).isEqualTo(1);
        assertThat(page.path("items").get(0).path("id").asString()).isEqualTo(second.toString());
        assertThat(page.path("totalElements").asInt()).isEqualTo(2);
        assertThat(page.path("hasNext").asBoolean()).isTrue();
        assertThat(parsed(request("GET", ROUTE + "/" + first, owner, null, null), 200).path("title").asString()).isEqualTo("New conversation");
        assertThat(request("GET", ROUTE + "?size=51", owner, null, null).statusCode()).isEqualTo(400);
        assertThat(request("GET", ROUTE, null, null, null).statusCode()).isEqualTo(401);
        for (String method : List.of("GET", "PATCH", "DELETE")) {
            assertThat(request(method, ROUTE + "/" + foreign, owner,
                    method.equals("PATCH") ? Map.of("title", "Unowned") : null, null).statusCode()).isEqualTo(404);
        }
        assertThat(request("GET", path(foreign), owner, null, null).statusCode()).isEqualTo(404);
        assertThat(send(owner, foreign, "Inaccessible", UUID.randomUUID()).statusCode()).isEqualTo(404);
        assertThat(request("PATCH", ROUTE + "/" + first, owner, Map.of(), null).statusCode()).isEqualTo(400);
        assertThat(request("PATCH", ROUTE + "/" + first, owner, Map.of("title", "a".repeat(201)), null).statusCode()).isEqualTo(400);
        var archive = parsed(request("PATCH", ROUTE + "/" + first, owner, Map.of("title", "Renamed", "status", "ARCHIVED"), null), 200);
        assertThat(archive.path("status").asString()).isEqualTo("ARCHIVED");
        assertThat(archive.path("title").asString()).isEqualTo("Renamed");
        assertThat(send(owner, first, "Archived message", UUID.randomUUID()).statusCode()).isEqualTo(409);
        assertThat(parsed(request("GET", ROUTE + "?status=ARCHIVED", owner, null, null), 200).path("items").size()).isEqualTo(1);
        assertThat(request("GET", path(first), owner, null, null).statusCode()).isEqualTo(200);
        assertThat(request("PATCH", ROUTE + "/" + first, owner, Map.of("status", "ACTIVE"), null).statusCode()).isEqualTo(200);
        assertThat(PROVIDER_CALLS).hasValue(0);

        parsed(send(owner, first, "First turn", UUID.randomUUID()), 201);
        parsed(send(owner, first, "Second turn", UUID.randomUUID()), 201);
        var newest = parsed(request("GET", path(first) + "?size=2", owner, null, null), 200);
        assertThat(newest.path("items").get(0).path("content").asString()).isEqualTo("Second turn");
        assertThat(newest.path("items").get(1).path("content").asString()).isEqualTo(ANSWER);
        var earlier = parsed(request("GET", path(first) + "?size=2&cursor=" + newest.path("nextCursor").asString(), owner, null, null), 200);
        assertThat(earlier.path("items").get(0).path("content").asString()).isEqualTo("First turn");
        assertThat(earlier.path("nextCursor").isNull()).isTrue();
        assertThat(request("GET", path(first) + "?cursor=invalid", owner, null, null).statusCode()).isEqualTo(400);
        UUID sourceMessage = UUID.fromString(earlier.path("items").get(0).path("id").asString());
        jdbc.update("INSERT INTO chat_insights (conversation_id,source_message_id,model_version,prompt_version) VALUES (?,?,'test','1')",
                first, sourceMessage);
        assertThat(request("DELETE", ROUTE + "/" + first, owner, null, null).statusCode()).isEqualTo(204);
        assertThat(messageCount(first)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_insights WHERE conversation_id = ?", Long.class, first)).isZero();
        assertThat(request("GET", ROUTE + "/" + first, owner, null, null).statusCode()).isEqualTo(404);
    }

    @Test
    void persistsBothRolesAndReplaysTheSamePairWithoutAProviderCall() throws Exception {
        var owner = account(true, "1.0");
        UUID id = create(owner, null);
        UUID key = UUID.randomUUID();
        String input = "Imported text had test@example.test and api key: synthetic-private.";
        var turn = parsed(send(owner, id, input, key), 201);
        assertThat(turn.path("userMessage").path("content").asString()).isEqualTo(input);
        assertThat(turn.path("assistantMessage").path("content").asString()).isEqualTo(ANSWER);
        assertThat(turn.path("userMessage").path("sender").asString()).isEqualTo("USER");
        assertThat(turn.path("assistantMessage").path("sender").asString()).isEqualTo("ASSISTANT");
        assertThat(parsed(send(owner, id, input, key), 201)).isEqualTo(turn);
        assertThat(send(owner, id, "Different message", key).statusCode()).isEqualTo(409);
        assertThat(PROVIDER_CALLS).hasValue(1);
        assertThat(messageCount(id)).isEqualTo(2);
        assertThat(providerAuthorization).isEqualTo("Bearer synthetic-test-key");
        var outbound = json.readTree(providerRequest);
        assertThat(outbound.path("model").asString()).isEqualTo("openai/gpt-oss-120b");
        assertThat(outbound.path("include_reasoning").asBoolean()).isFalse();
        assertThat(outbound.path("messages").get(0).path("role").asString()).isEqualTo("system");
        assertThat(providerRequest).doesNotContain("test@example.test", "synthetic-private", owner.email(), owner.access());
        assertThat(parsed(request("GET", ROUTE + "/" + id, owner, null, null), 200).path("title").asString())
                .startsWith("Reflection").doesNotContain("Imported");
    }

    @Test
    void validatesMessagePayloadLengthAndIdempotencyHeader() throws Exception {
        var owner = account(true, "1.0");
        UUID id = create(owner, "Synthetic");
        assertThat(send(owner, id, "   ", UUID.randomUUID()).statusCode()).isEqualTo(400);
        assertThat(send(owner, id, "🌱".repeat(4001), UUID.randomUUID()).statusCode()).isEqualTo(400);
        assertThat(request("POST", path(id), owner, Map.of("content", "Test", "sender", "ASSISTANT"), UUID.randomUUID().toString()).statusCode()).isEqualTo(400);
        assertThat(request("POST", path(id), owner, Map.of("content", "Test"), "bad-key").statusCode()).isEqualTo(400);
        assertThat(request("POST", path(id), owner, Map.of("content", "Test"), null).statusCode()).isEqualTo(400);
        assertThat(send(owner, id, "🌱".repeat(4000), UUID.randomUUID()).statusCode()).isEqualTo(201);
        assertThat(messageCount(id)).isEqualTo(2);
    }

    @Test
    void gatesProviderDispatchOnBothCurrentPermissions() throws Exception {
        var missing = account(false, "1.0");
        var outdated = account(true, "0.9");
        assertThat(send(missing, create(missing, null), "Hello", UUID.randomUUID()).statusCode()).isEqualTo(403);
        assertThat(send(outdated, create(outdated, null), "Hello", UUID.randomUUID()).statusCode()).isEqualTo(403);
        assertThat(PROVIDER_CALLS).hasValue(0);
    }

    @Test
    void neverRecreatesADeletedConversationOrPersistsAfterRevocationOrAccountDeletion() throws Exception {
        var owner = account(true, "1.0");
        UUID id = create(owner, "Consent");
        race(owner, id, () -> {
            changeAi(owner, false);
            changeAi(owner, true);
        }, 403);
        assertThat(messageCount(id)).isZero();

        UUID deleted = create(owner, "Delete");
        race(owner, deleted, () -> {
            assertThat(request("DELETE", ROUTE + "/" + deleted, owner, null, null).statusCode()).isEqualTo(204);
        }, 404);
        assertThat(messageCount(deleted)).isZero();

        UUID accountConversation = create(owner, "Account");
        race(owner, accountConversation, () -> {
            assertThat(request("DELETE", "/api/v1/users/me", owner, Map.of("password", PASSWORD, "confirmation", "DELETE"), null)
                    .statusCode()).isEqualTo(204);
        }, 401);
        assertThat(messageCount(accountConversation)).isZero();
    }

    @Test
    void rejectsConflictingConcurrentSendsAndStoresOnePair() throws Exception {
        var owner = account(true, "1.0");
        UUID id = create(owner, null);
        race(owner, id, () -> {
            assertThat(send(owner, id, "Competing send", UUID.randomUUID()).statusCode()).isEqualTo(409);
        }, 201);
        assertThat(messageCount(id)).isEqualTo(2);
        assertThat(PROVIDER_CALLS).hasValue(1);
    }

    @Test
    void sendsOnlyBoundedChronologicalTurnsFromThisConversation() throws Exception {
        var owner = account(true, "1.0");
        UUID id = create(owner, "Scoped");
        UUID separate = create(owner, "Other conversation");
        parsed(send(owner, separate, "Private context from another thread", UUID.randomUUID()), 201);
        parsed(send(owner, id, "Old turn", UUID.randomUUID()), 201);
        parsed(send(owner, id, "Newest prior user message", UUID.randomUUID()), 201);
        parsed(send(owner, id, "Current user message", UUID.randomUUID()), 201);
        var context = json.readTree(providerRequest).path("messages");
        assertThat(context.size()).isEqualTo(4);
        assertThat(context.get(1).path("content").asString()).isEqualTo("Newest prior user message");
        assertThat(context.get(2).path("content").asString()).isEqualTo(ANSWER);
        assertThat(context.get(3).path("content").asString()).isEqualTo("Current user message");
        assertThat(providerRequest).doesNotContain("Private context", "Old turn");
        parsed(send(owner, id, "a".repeat(400), UUID.randomUUID()), 201);
        // The previous long user message and reply cannot fit as a complete pair.
        parsed(send(owner, id, "After the long message", UUID.randomUUID()), 201);
        assertThat(json.readTree(providerRequest).path("messages").size()).isEqualTo(2);
    }

    @Test
    void handlesProviderFailuresWithoutPartialWritesAndAllowsSameKeyRetry() throws Exception {
        var owner = account(true, "1.0");
        UUID id = create(owner, null);
        UUID key = UUID.randomUUID();
        scenario = new MockReply(401, "{\"detail\":\"synthetic private provider diagnostics\"}", null, null);
        var unavailable = send(owner, id, "Synthetic", key);
        assertThat(unavailable.statusCode()).isEqualTo(503);
        assertThat(unavailable.body()).doesNotContain("diagnostics", "synthetic-test-key");
        scenario = new MockReply(429, "private response", null, null);
        var limit = send(owner, id, "Synthetic", key);
        assertThat(limit.statusCode()).isEqualTo(429);
        assertThat(limit.headers().firstValue("Retry-After")).contains("12");
        scenario = new MockReply(200, "{\"choices\":", null, null);
        assertThat(send(owner, id, "Synthetic", key).statusCode()).isEqualTo(502);
        scenario = MockReply.withAnswer(" ");
        assertThat(send(owner, id, "Synthetic", key).statusCode()).isEqualTo(502);
        assertThat(messageCount(id)).isZero();
        scenario = MockReply.success();
        assertThat(send(owner, id, "Synthetic", key).statusCode()).isEqualTo(201);
        assertThat(messageCount(id)).isEqualTo(2);
        assertThat(PROVIDER_CALLS).hasValue(5);
    }

    @Test
    void timesOutAndDoesNotPersistAnything() throws Exception {
        var owner = account(true, "1.0");
        UUID id = create(owner, null);
        MockReply delayed = MockReply.paused();
        scenario = delayed;
        try {
            var response = send(owner, id, "Slow synthetic request", UUID.randomUUID());
            assertThat(response.statusCode()).isEqualTo(504);
            assertThat(messageCount(id)).isZero();
        } finally {
            delayed.release().countDown();
        }
    }

    @Test
    void rollsBackTheUserInsertWhenTheAssistantInsertFails() throws Exception {
        var owner = account(true, "1.0");
        UUID id = create(owner, null);
        jdbc.execute("ALTER TABLE messages ADD CONSTRAINT synthetic_reject_assistant CHECK (sender <> 'ASSISTANT') NOT VALID");
        try {
            assertThat(send(owner, id, "Synthetic", UUID.randomUUID()).statusCode()).isEqualTo(500);
            assertThat(messageCount(id)).isZero();
        } finally {
            jdbc.execute("ALTER TABLE messages DROP CONSTRAINT synthetic_reject_assistant");
        }
    }

    @Test
    void handlesCrisisLocallyAndReplacesObviousUnsafeOutput() throws Exception {
        var owner = account(true, "1.0");
        UUID id = create(owner, null);
        var local = parsed(send(owner, id, "I am going to end my life tonight.", UUID.randomUUID()), 201);
        assertThat(local.path("assistantMessage").path("content").asString()).contains("local emergency services");
        assertThat(PROVIDER_CALLS).hasValue(0);
        scenario = MockReply.withAnswer("Stop taking your medication.");
        var turn = parsed(send(owner, id, "I want to reflect on my week.", UUID.randomUUID()), 201);
        assertThat(turn.path("assistantMessage").path("content").asString()).isEqualTo(ChatSafetyService.SAFE_FALLBACK);
        assertThat(PROVIDER_CALLS).hasValue(1);
        var context = json.readTree(providerRequest).path("messages");
        assertThat(context.size()).isEqualTo(2);
        assertThat(context.get(1).path("content").asString()).isEqualTo("I want to reflect on my week.");
    }

    private void race(Account account, UUID id, ThrowingAction during, int status) throws Exception {
        MockReply delayed = MockReply.paused();
        scenario = delayed;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var request = executor.submit(() -> send(account, id, "In-flight synthetic request", UUID.randomUUID()));
            try {
                assertThat(delayed.entered().await(10, TimeUnit.SECONDS)).isTrue();
                during.run();
            } finally {
                delayed.release().countDown();
            }
            assertThat(request.get(16, TimeUnit.SECONDS).statusCode()).isEqualTo(status);
        }
    }

    private Account account(boolean ai, String privacyVersion) throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        UUID user = jdbc.queryForObject("INSERT INTO users(name,email,password_hash) VALUES ('Synthetic User',?,?) RETURNING id",
                UUID.class, email, baseHash);
        jdbc.update("INSERT INTO consent_events(user_id,consent_type,policy_version,granted) VALUES (?,'PRIVACY_POLICY',?,TRUE)",
                user, privacyVersion);
        if (ai) jdbc.update("INSERT INTO consent_events(user_id,consent_type,policy_version,granted) VALUES (?,'AI_PROCESSING','1.0',TRUE)", user);
        var session = parsed(request("POST", "/api/v1/auth/login", null, Map.of("email", email, "password", PASSWORD), null), 200);
        return new Account(email, session.path("accessToken").asString());
    }

    private void changeAi(Account owner, boolean granted) throws Exception {
        parsed(request("POST", CONSENT, owner, Map.of("consentType", "AI_PROCESSING", "granted", granted, "policyVersion", "1.0"), null), 200);
    }

    private UUID create(Account owner, String title) throws Exception {
        var created = parsed(request("POST", ROUTE, owner, title == null ? Map.of() : Map.of("title", title), null), 201);
        return UUID.fromString(created.path("id").asString());
    }

    private String path(UUID conversation) {
        return ROUTE + "/" + conversation + "/messages";
    }

    private long messageCount(UUID conversation) {
        return jdbc.queryForObject("SELECT count(*) FROM messages WHERE conversation_id = ?", Long.class, conversation);
    }

    private HttpResponse<String> send(Account owner, UUID id, String input, UUID key) throws Exception {
        return request("POST", path(id), owner, Map.of("content", input), key.toString());
    }

    private HttpResponse<String> request(String method, String path, Account owner, Map<String, ?> body, String key) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(16))
                .header("Origin", "http://localhost:5173").header("X-MindReflect-CSRF", "1");
        if (owner != null) builder.header("Authorization", "Bearer " + owner.access());
        if (key != null) builder.header("Idempotency-Key", key);
        if (body != null) builder.header("Content-Type", "application/json");
        return http.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode parsed(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        return json.readTree(response.body());
    }

    @FunctionalInterface
    interface ThrowingAction {
        void run() throws Exception;
    }

    private record Account(String email, String access) {
    }

    private record MockReply(int status, String json, CountDownLatch entered, CountDownLatch release) {
        static MockReply success() {
            return withAnswer(ANSWER);
        }

        static MockReply withAnswer(String answer) {
            return new MockReply(200, """
                    {"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"%s","reasoning":"private reasoning"}}]}
                    """.formatted(answer), null, null);
        }

        static MockReply paused() {
            return new MockReply(200, success().json(), new CountDownLatch(1), new CountDownLatch(1));
        }
    }
}
