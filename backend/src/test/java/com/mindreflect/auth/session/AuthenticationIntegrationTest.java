package com.mindreflect.auth.session;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import static com.mindreflect.auth.registration.AuthController.REGISTER_PATH;
import static com.mindreflect.security.AuthRoutes.*;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles({"dev", "auth-test"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {"app.cors.allowed-origins=http://localhost:5173",
                "app.auth.rate.login-account=3", "app.auth.rate.register-account=3"})
class AuthenticationIntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";
    private static final String PASSWORD = " Test@123ABC ";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private JwtDecoder jwtDecoder;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private String passwordHash;

    @BeforeAll
    void createSyntheticHash() {
        passwordHash = encoder.encode(PASSWORD);
    }

    @Test
    void logsInWithNormalizedEmailAndPersistsOnlyAHashedRefreshToken() throws Exception {
        String email = account(true);
        var response = login("  " + email.toUpperCase(java.util.Locale.ROOT) + "  ", PASSWORD);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        var body = json.readTree(response.body());
        String token = body.path("accessToken").asString();
        assertThat(body.path("expiresIn").asInt()).isEqualTo(900);
        assertThat(body.path("tokenType").asString()).isEqualTo("Bearer");
        assertThat(body.path("user").path("email").asString()).isEqualTo(email);
        assertThat(body.path("user").path("role").asString()).isEqualTo("USER");
        assertThat(body.path("user").size()).isEqualTo(4);

        var jwt = jwtDecoder.decode(token);
        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
        assertThat(jwt.getClaims().keySet()).containsExactlyInAnyOrder("sub", "iss", "aud", "iat", "exp", "jti", "sid", "role");
        assertThat(jwt.getSubject()).isEqualTo(body.path("user").path("id").asString());
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));

        String cookie = cookie(response);
        assertThat(cookie).contains("Path=/api/v1/auth", "HttpOnly", "SameSite=Lax", "Max-Age=")
                .doesNotContain("Domain=", "Secure");
        String raw = rawCookie(response);
        assertThat(Base64.getUrlDecoder().decode(raw)).hasSize(32);
        assertThat(response.body()).doesNotContain(raw, passwordHash);
        var row = row(raw);
        assertThat(row.get("token_family_id")).isNotNull();
        assertThat(row.get("revoked_at")).isNull();
        assertThat(me(token).statusCode()).isEqualTo(200);
        var profile = json.readTree(me(token).body());
        assertThat(profile.path("id").asString()).isEqualTo(jwt.getSubject());
        assertThat(profile.path("createdAt").isString()).isTrue();
        assertThat(profile.size()).isEqualTo(5);
    }

    @Test
    void returnsIdenticalErrorsForUnknownWrongAndInactiveCredentials() throws Exception {
        String active = account(true);
        String inactive = account(false);
        var wrong = login(active, PASSWORD.strip());
        var unknown = login(UUID.randomUUID() + "@example.test", PASSWORD);
        var disabled = login(inactive, PASSWORD);
        for (var response : List.of(wrong, unknown, disabled)) {
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
            assertThat(json.readTree(response.body()).path("code").asString()).isEqualTo("INVALID_CREDENTIALS");
        }
        assertThat(wrong.body()).isEqualTo(unknown.body()).isEqualTo(disabled.body());
    }

    @Test
    void validatesLoginInputBeforeIssuingCredentials() throws Exception {
        var invalid = post(LOGIN, Map.of("email", "bad", "password", ""), null);
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(json.readTree(invalid.body()).path("fieldErrors").size()).isEqualTo(2);
        assertThat(login(account(true), "é".repeat(37)).statusCode()).isEqualTo(400);
    }

    @Test
    void rejectsMissingTamperedExpiredOrIncorrectlyScopedJwt() throws Exception {
        assertThat(me(null).statusCode()).isEqualTo(401);
        var login = login(account(true), PASSWORD);
        String token = access(login);
        String altered = token.substring(0, token.lastIndexOf('.') + 1) + "A".repeat(43);
        assertThat(me(altered).statusCode()).isEqualTo(401);

        var claims = jwtDecoder.decode(token);
        String subject = claims.getSubject();
        String session = claims.getClaimAsString("sid");
        Instant now = Instant.now();
        assertThat(me(signed(subject, session, "mindreflect-ai", "mindreflect-api", now.minusSeconds(60), now.minusSeconds(1)))
                .statusCode()).isEqualTo(401);
        assertThat(me(signed(subject, session, "other-issuer", "mindreflect-api", now.minusSeconds(1), now.plusSeconds(60)))
                .statusCode()).isEqualTo(401);
        assertThat(me(signed(subject, session, "mindreflect-ai", "other-audience", now.minusSeconds(1), now.plusSeconds(60)))
                .statusCode()).isEqualTo(401);
        assertThat(me(signed("bad-subject", session, "mindreflect-ai", "mindreflect-api", now.minusSeconds(1), now.plusSeconds(60)))
                .statusCode()).isEqualTo(401);
    }

    @Test
    void rejectsAccessAndRefreshForInactiveAndDeletedUsers() throws Exception {
        String email = account(true);
        var session = login(email, PASSWORD);
        String jwt = access(session);
        jdbc.update("UPDATE users SET is_active = FALSE WHERE email = ?", email);
        assertThat(me(jwt).statusCode()).isEqualTo(401);
        assertThat(post(REFRESH, Map.of(), rawCookie(session)).statusCode()).isEqualTo(401);
        jdbc.update("DELETE FROM users WHERE email = ?", email);
        assertThat(me(jwt).statusCode()).isEqualTo(401);
    }

    @Test
    void rotatesAndRetainsFamilyAndHardDeadlineThenRevokesOnReuse() throws Exception {
        var initial = login(account(true), PASSWORD);
        String old = rawCookie(initial);
        var rotated = post(REFRESH, Map.of(), old);
        assertThat(rotated.statusCode()).isEqualTo(200);
        assertThat(access(rotated)).isNotEqualTo(access(initial));
        String next = rawCookie(rotated);
        assertThat(next).isNotEqualTo(old);
        var original = row(old);
        var successor = row(next);
        assertThat(me(access(initial)).statusCode()).isEqualTo(200);
        assertThat(original.get("revoked_at")).isNotNull();
        assertThat(original.get("replaced_by_token_id")).isEqualTo(successor.get("id"));
        assertThat(original.get("expires_at")).isEqualTo(successor.get("expires_at"));
        assertThat(original.get("token_family_id")).isEqualTo(successor.get("token_family_id"));

        var reuse = post(REFRESH, Map.of(), old);
        assertThat(reuse.statusCode()).isEqualTo(401);
        assertThat(cookie(reuse)).contains("Max-Age=0", "Path=/api/v1/auth", "HttpOnly", "SameSite=Lax");
        assertThat(row(next).get("revoked_at")).isNotNull();
        assertThat(me(access(initial)).statusCode()).isEqualTo(401);
        assertThat(me(access(rotated)).statusCode()).isEqualTo(401);
        assertThat(post(REFRESH, Map.of(), next).statusCode()).isEqualTo(401);
    }

    @Test
    void letsOnlyOneConcurrentRefreshRotateAndCommitsReuseRevocation() throws Exception {
        String cookie = rawCookie(login(account(true), PASSWORD));
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> { start.await(); return post(REFRESH, Map.of(), cookie); });
            var second = executor.submit(() -> { start.await(); return post(REFRESH, Map.of(), cookie); });
            start.countDown();
            var responses = List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
            assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(200, 401);
            String replacement = rawCookie(responses.stream().filter(r -> r.statusCode() == 200).findFirst().orElseThrow());
            assertThat(row(replacement).get("revoked_at")).isNotNull();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_family_id = ?",
                    Long.class, row(cookie).get("token_family_id"))).isEqualTo(2L);
        }
    }

    @Test
    void rejectsMissingExpiredAndRevokedRefreshTokens() throws Exception {
        String first = rawCookie(login(account(true), PASSWORD));
        var inBody = post(REFRESH, Map.of("refreshToken", first), null);
        assertThat(inBody.statusCode()).isEqualTo(401);
        jdbc.update("""
                UPDATE refresh_tokens SET created_at = now() - INTERVAL '2 days', expires_at = now() - INTERVAL '1 day'
                WHERE token_hash = ?
                """, hash(first));
        var expired = post(REFRESH, Map.of(), first);
        assertThat(expired.statusCode()).isEqualTo(401);
        assertThat(cookie(expired)).contains("Max-Age=0");

        String revoked = rawCookie(login(account(true), PASSWORD));
        jdbc.update("UPDATE refresh_tokens SET revoked_at = greatest(now(), created_at) WHERE token_hash = ?", hash(revoked));
        assertThat(post(REFRESH, Map.of(), revoked).statusCode()).isEqualTo(401);
    }

    @Test
    void logsOutOnlyTheCurrentFamilyAndClearsCookiesOnRepeatedRequests() throws Exception {
        String email = account(true);
        var first = login(email, PASSWORD);
        String current = rawCookie(first);
        var separateSession = login(email, PASSWORD);
        String otherDevice = rawCookie(separateSession);
        for (var response : List.of(post(LOGOUT, Map.of(), current), post(LOGOUT, Map.of(), current), post(LOGOUT, Map.of(), null))) {
            assertThat(response.statusCode()).isEqualTo(204);
            assertThat(response.body()).isEmpty();
            assertThat(cookie(response)).contains("Max-Age=0", "HttpOnly", "SameSite=Lax", "Path=/api/v1/auth");
        }
        assertThat(row(current).get("revoked_at")).isNotNull();
        assertThat(row(otherDevice).get("revoked_at")).isNull();
        assertThat(post(REFRESH, Map.of(), current).statusCode()).isEqualTo(401);
        assertThat(post(REFRESH, Map.of(), otherDevice).statusCode()).isEqualTo(200);
        assertThat(me(access(first)).statusCode()).isEqualTo(401);
        assertThat(me(access(separateSession)).statusCode()).isEqualTo(200);
    }

    @Test
    void rejectsOversizedFiniteAndStreamedJsonRequests() throws Exception {
        String body = "{\"email\":\"" + "a".repeat(65536) + "\"}";
        for (var input : List.of(HttpRequest.BodyPublishers.ofString(body), HttpRequest.BodyPublishers.ofInputStream(
                () -> new java.io.ByteArrayInputStream(body.getBytes(java.nio.charset.StandardCharsets.UTF_8))))) {
            var response = send(request(LOGIN).header("Origin", ORIGIN).header(CSRF_HEADER, "1")
                    .header("Content-Type", "application/json").POST(input));
            assertThat(response.statusCode()).isEqualTo(413);
            assertThat(json.readTree(response.body()).path("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");
        }
    }

    @Test
    void enforcesTrustedOriginCustomHeaderAndJsonOnAuthPosts() throws Exception {
        for (String path : List.of(REGISTER_PATH, LOGIN, REFRESH, LOGOUT)) {
            assertThat(send(request(path).header("Content-Type", "application/json").header(CSRF_HEADER, "1")
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))).statusCode()).isEqualTo(403);
            assertThat(send(request(path).header("Content-Type", "application/json").header("Origin", ORIGIN)
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))).statusCode()).isEqualTo(403);
            assertThat(send(request(path).header("Content-Type", "text/plain").header("Origin", ORIGIN)
                    .header(CSRF_HEADER, "1").POST(HttpRequest.BodyPublishers.ofString("{}"))).statusCode()).isEqualTo(415);
            assertThat(send(request(path).header("Content-Type", "application/json").header("Origin", "https://other.example.test")
                    .header(CSRF_HEADER, "1").POST(HttpRequest.BodyPublishers.ofString("{}"))).statusCode()).isEqualTo(403);
        }
        var preflight = send(request(REFRESH).header("Origin", ORIGIN).header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type,x-mindreflect-csrf")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()));
        assertThat(preflight.statusCode()).isEqualTo(200);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Origin")).contains(ORIGIN);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Credentials")).contains("true");
    }

    @Test
    void appliesLimitsToNormalizedLoginAndRegistrationAccounts() throws Exception {
        String email = account(true);
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThat(login(email, "wrong@123").statusCode()).isEqualTo(401);
        }
        assertLimited(login(email.toUpperCase(java.util.Locale.ROOT), PASSWORD));

        String newEmail = UUID.randomUUID() + "@example.test";
        Map<String, String> registration = Map.of("name", "Synthetic User", "email", newEmail, "password", PASSWORD);
        assertThat(post(REGISTER_PATH, registration, null).statusCode()).isEqualTo(201);
        assertThat(post(REGISTER_PATH, registration, null).statusCode()).isEqualTo(201);
        assertThat(post(REGISTER_PATH, registration, null).statusCode()).isEqualTo(201);
        assertLimited(post(REGISTER_PATH, registration, null));
        assertThat(login(newEmail, PASSWORD).statusCode()).isEqualTo(200);
    }

    private void assertLimited(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(response.headers().firstValue("Retry-After").map(Long::parseLong).orElse(0L)).isPositive();
        assertThat(json.readTree(response.body()).path("code").asString()).isEqualTo("RATE_LIMITED");
    }

    private String account(boolean active) {
        String email = UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO users (name,email,password_hash,is_active) VALUES ('Synthetic User',?,?,?)",
                email, passwordHash, active);
        return email;
    }

    private String signed(String subject, String session, String issuer, String audience, Instant issuedAt, Instant expiresAt) {
        var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(new SecretKeySpec(new byte[32], "HmacSHA256")));
        var claims = JwtClaimsSet.builder().subject(subject).issuer(issuer).audience(List.of(audience))
                .issuedAt(issuedAt).expiresAt(expiresAt).id(UUID.randomUUID().toString())
                .claim("sid", session).claim("role", "USER").build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private HttpResponse<String> login(String email, String password) throws Exception {
        return post(LOGIN, Map.of("email", email, "password", password), null);
    }

    private HttpResponse<String> post(String path, Map<String, String> body, String cookie) throws Exception {
        var request = request(path).header("Origin", ORIGIN).header(CSRF_HEADER, "1").header("Content-Type", "application/json");
        if (cookie != null) request.header("Cookie", RefreshCookie.NAME + "=" + cookie);
        return send(request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))));
    }

    private HttpResponse<String> me(String accessToken) throws Exception {
        var request = request(CURRENT_USER);
        if (accessToken != null) request.header("Authorization", "Bearer " + accessToken);
        return send(request.GET());
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(15));
    }

    private String access(HttpResponse<String> response) {
        return json.readTree(response.body()).path("accessToken").asString();
    }

    private String cookie(HttpResponse<String> response) {
        return response.headers().firstValue("Set-Cookie").orElseThrow();
    }

    private String rawCookie(HttpResponse<String> response) {
        return cookie(response).split(";", 2)[0].split("=", 2)[1];
    }

    private Map<String, Object> row(String raw) throws Exception {
        return jdbc.queryForMap("SELECT * FROM refresh_tokens WHERE token_hash = ?", hash(raw));
    }

    private String hash(String raw) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.US_ASCII)));
    }
}
