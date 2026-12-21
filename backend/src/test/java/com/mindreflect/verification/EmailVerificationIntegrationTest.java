package com.mindreflect.verification;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles({"dev", "auth-test"})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EmailVerificationIntegrationTest {
    private static final String ORIGIN = "http://localhost:5173";
    private static final String STATUS = "/api/v1/users/me/email-verification";
    private static final String CONFIRM = "/api/v1/auth/verify-email";
    private static final String NOTIFICATIONS = "/api/v1/notifications/preferences";
    private static final String FORGOT = "/api/v1/auth/forgot-password";
    private static final String RESET = "/api/v1/auth/reset-password";
    private static final AtomicReference<String> LAST_DELIVERY = new AtomicReference<>();
    private static final AtomicBoolean FAIL_DELIVERY = new AtomicBoolean();
    private static final HttpServer MAILBOX = mailbox();

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void mail(DynamicPropertyRegistry registry) {
        registry.add("app.notifications.email-mode", () -> "mock");
        registry.add("app.notifications.public-origin", () -> ORIGIN);
        registry.add("app.notifications.mock-endpoint", () -> "http://127.0.0.1:" + MAILBOX.getAddress().getPort() + "/emails");
    }

    @AfterAll static void stopMail() { MAILBOX.stop(0); }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @Test
    void confirmsOnlyTheIntendedAccountAndRequiresAnExplicitReminderOptIn() throws Exception {
        var first = account();
        var second = account();
        assertThat(send("GET", STATUS, null, null).statusCode()).isEqualTo(401);
        assertThat(send("POST", STATUS, null, Map.of()).statusCode()).isEqualTo(401);
        grantPrivacy(first);
        assertThat(send("PUT", NOTIFICATIONS, first.bearer(), choices()).statusCode()).isEqualTo(409);
        String token = issue(first);
        var data = jdbc.queryForMap("SELECT token_hash, expires_at - issued_at AS ttl FROM email_verifications WHERE user_id = ?", first.id());
        assertThat(data.get("token_hash").toString().matches("[a-f0-9]{64}")).isTrue();
        assertThat(token.equals(data.get("token_hash"))).isFalse();
        assertThat(jdbc.queryForObject("SELECT expires_at = issued_at + interval '1 day' FROM email_verifications WHERE user_id = ?",
                Boolean.class, first.id())).isTrue();
        assertThat(confirm(token).statusCode()).isEqualTo(204);
        assertThat(confirm(token).statusCode()).isEqualTo(400);
        assertThat(json.readTree(send("GET", STATUS, first.bearer(), null).body()).path("verified").asBoolean()).isTrue();
        assertThat(json.readTree(send("GET", STATUS, second.bearer(), null).body()).path("verified").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT email_reminders FROM user_preferences WHERE user_id = ?", Boolean.class, first.id())).isFalse();
        assertThat(send("PUT", NOTIFICATIONS, first.bearer(), choices()).statusCode()).isEqualTo(200);
        jdbc.update("UPDATE users SET email = ? WHERE id = ?", "changed-" + first.email(), first.id());
        assertThat(jdbc.queryForObject("SELECT email_verified_at IS NULL FROM users WHERE id = ?", Boolean.class, first.id())).isTrue();
        assertThat(jdbc.queryForObject("SELECT email_reminders FROM user_preferences WHERE user_id = ?", Boolean.class, first.id())).isFalse();
    }

    @Test
    void enforcesResendCooldownAndRejectsExpiredAndSupersededLinks() throws Exception {
        var owner = account();
        String old = issue(owner);
        var cooldown = send("POST", STATUS, owner.bearer(), Map.of());
        assertThat(cooldown.statusCode()).isEqualTo(429);
        assertThat(cooldown.headers().firstValue("Retry-After")).isPresent();
        jdbc.update("UPDATE email_verifications SET issued_at = now() - interval '2 days', expires_at = now() - interval '1 day' WHERE user_id = ?", owner.id());
        assertThat(confirm(old).statusCode()).isEqualTo(400);
        String replaced = issue(owner);
        jdbc.update("UPDATE email_verifications SET issued_at = now() - interval '2 minutes' WHERE user_id = ?", owner.id());
        String latest = issue(owner);
        assertThat(confirm(replaced).statusCode()).isEqualTo(400);
        assertThat(confirm(latest).statusCode()).isEqualTo(204);
    }

    @Test
    void invalidatesPendingLinksAfterAddressChangeAndAccountDeletion() throws Exception {
        var owner = account();
        String original = issue(owner);
        jdbc.update("UPDATE users SET email = ? WHERE id = ?", "changed-" + owner.email(), owner.id());
        assertThat(confirm(original).statusCode()).isEqualTo(400);
        String latest = issue(new Account(owner.id(), "changed-" + owner.email(), owner.bearer()));
        jdbc.update("DELETE FROM users WHERE id = ?", owner.id());
        assertThat(confirm(latest).statusCode()).isEqualTo(400);
        assertThat(send("GET", STATUS, owner.bearer(), null).statusCode()).isEqualTo(401);
    }

    @Test
    void preservesAccountAccessWhenVerificationDeliveryFails() throws Exception {
        var owner = account();
        FAIL_DELIVERY.set(true);
        try {
            var denied = send("POST", STATUS, owner.bearer(), Map.of());
            assertThat(denied.statusCode()).isEqualTo(503);
            assertThat(denied.headers().firstValue("Retry-After")).contains("60");
        } finally {
            FAIL_DELIVERY.set(false);
        }
        var account = send("GET", "/api/v1/users/me", owner.bearer(), null);
        assertThat(account.statusCode()).isEqualTo(200);
        assertThat(account.headers().firstValue("Referrer-Policy")).contains("no-referrer");
        assertThat(account.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(account.headers().firstValue("X-Frame-Options")).contains("DENY");
        assertThat(account.headers().firstValue("Content-Security-Policy")).isPresent();
        assertThat(account.headers().firstValue("X-Request-ID")).isPresent();
    }

    @Test
    void resetsPasswordWithOneUseAndRevokesAccessAndRefreshSessions() throws Exception {
        var owner = account();
        var oldLogin = send("POST", "/api/v1/auth/login", null, Map.of("email", owner.email(), "password", "Synthetic@12345"));
        String cookie = oldLogin.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        var unknown = send("POST", FORGOT, null, Map.of("email", UUID.randomUUID() + "@example.test"));
        assertThat(unknown.statusCode()).isEqualTo(202);
        String token = issueReset(owner);
        assertThat(jdbc.queryForObject("SELECT token_hash FROM password_resets WHERE user_id = ?", String.class, owner.id()))
                .hasSize(64).isNotEqualTo(token);
        assertThat(send("POST", RESET, null, Map.of("token", token, "password", "weak")).statusCode()).isEqualTo(400);
        var credentials = Map.of("token", token, "password", "FreshSynthetic@12345");
        assertThat(send("POST", RESET, null, credentials).statusCode()).isEqualTo(204);
        assertThat(send("POST", RESET, null, credentials).statusCode()).isEqualTo(400);
        assertThat(send("GET", "/api/v1/users/me", owner.bearer(), null).statusCode()).isEqualTo(401);
        var refresh = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/refresh"))
                .header("Origin", ORIGIN).header("X-MindReflect-CSRF", "1").header("Cookie", cookie)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        assertThat(http.send(refresh, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/api/v1/auth/login", null,
                Map.of("email", owner.email(), "password", "Synthetic@12345")).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/api/v1/auth/login", null,
                Map.of("email", owner.email(), "password", "FreshSynthetic@12345")).statusCode()).isEqualTo(200);
    }

    @Test
    void rejectsExpiredAndSupersededPasswordResetLinks() throws Exception {
        var owner = account();
        String expired = issueReset(owner);
        jdbc.update("UPDATE password_resets SET issued_at = now() - interval '2 hours', expires_at = now() - interval '1 hour' WHERE user_id = ?", owner.id());
        assertThat(send("POST", RESET, null, Map.of("token", expired, "password", "FreshSynthetic@12345")).statusCode()).isEqualTo(400);
        String replaced = issueReset(owner);
        jdbc.update("UPDATE password_resets SET issued_at = now() - interval '2 minutes' WHERE user_id = ?", owner.id());
        String latest = issueReset(owner);
        assertThat(send("POST", RESET, null, Map.of("token", replaced, "password", "FreshSynthetic@12345")).statusCode()).isEqualTo(400);
        assertThat(send("POST", RESET, null, Map.of("token", latest, "password", "FreshSynthetic@12345")).statusCode()).isEqualTo(204);
    }

    private String issueReset(Account owner) throws Exception {
        LAST_DELIVERY.set(null);
        var response = send("POST", FORGOT, null, Map.of("email", owner.email()));
        assertThat(response.statusCode()).isEqualTo(202);
        assertThat(response.body()).isEmpty();
        for (int attempt = 0; attempt < 100 && LAST_DELIVERY.get() == null; attempt++) Thread.sleep(50);
        String delivery = LAST_DELIVERY.get();
        assertThat(delivery != null).isTrue();
        var mail = json.readTree(delivery);
        assertThat(mail.path("to").get(0).asString()).isEqualTo(owner.email());
        var link = Pattern.compile(ORIGIN + "/reset-password#token=([A-Za-z0-9_-]{43})").matcher(mail.path("text").asString());
        assertThat(link.find()).isTrue();
        return link.group(1);
    }

    private Account account() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        var credentials = Map.of("email", email, "password", "Synthetic@12345");
        assertThat(send("POST", "/api/v1/auth/register", null, Map.of("name", "Synthetic Member",
                "email", email, "password", credentials.get("password"))).statusCode()).isEqualTo(201);
        var response = send("POST", "/api/v1/auth/login", null, credentials);
        assertThat(response.statusCode()).isEqualTo(200);
        var data = json.readTree(response.body());
        return new Account(UUID.fromString(data.path("user").path("id").asString()), email, data.path("accessToken").asString());
    }

    private String issue(Account owner) throws Exception {
        LAST_DELIVERY.set(null);
        assertThat(send("POST", STATUS, owner.bearer(), Map.of()).statusCode()).isEqualTo(202);
        var mail = json.readTree(LAST_DELIVERY.get());
        assertThat(mail.path("to").get(0).asString()).isEqualTo(owner.email());
        var link = Pattern.compile(ORIGIN + "/verify-email#token=([A-Za-z0-9_-]{43})").matcher(mail.path("text").asString());
        assertThat(link.find()).isTrue();
        return link.group(1);
    }

    private HttpResponse<String> confirm(String token) throws Exception {
        return send("POST", CONFIRM, null, Map.of("token", token));
    }

    private void grantPrivacy(Account owner) throws Exception {
        assertThat(send("POST", "/api/v1/users/me/consents", owner.bearer(),
                Map.of("consentType", "PRIVACY_POLICY", "policyVersion", "1.0", "granted", true)).statusCode()).isEqualTo(200);
    }

    private static Map<String, Object> choices() {
        return Map.of("weekly", true, "monthly", true, "inApp", true, "email", true,
                "deliveryTime", "09:00", "quietStart", "21:00", "quietEnd", "07:00");
    }

    private HttpResponse<String> send(String method, String path, String bearer, Map<String, ?> data) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("Origin", ORIGIN).header("X-MindReflect-CSRF", "1");
        if (bearer != null) builder.header("Authorization", "Bearer " + bearer);
        if (data != null) builder.header("Content-Type", "application/json");
        return http.send(builder.method(method, data == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data))).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpServer mailbox() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/emails", request -> {
                LAST_DELIVERY.set(new String(request.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                request.sendResponseHeaders(FAIL_DELIVERY.get() ? 503 : 202, -1);
                request.close();
            });
            server.start();
            return server;
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Mock mailbox unavailable", failure);
        }
    }

    private record Account(UUID id, String email, String bearer) { }
}
