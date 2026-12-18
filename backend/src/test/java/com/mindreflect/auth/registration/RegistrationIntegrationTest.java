package com.mindreflect.auth.registration;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.mindreflect.auth.registration.AuthController.REGISTER_PATH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@ActiveProfiles({"dev", "auth-test"})
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = "app.cors.allowed-origins=http://localhost:5173"
)
class RegistrationIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @MockitoSpyBean
    private PasswordEncoder encoder;

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    @Test
    void registersAnActiveUserWithBcryptAndDefaultPreferences() throws Exception {
        String password = " Example@123 ";
        var result = register("  Test User  ", "  TEST@Example.test  ", password);
        assertThat(result.statusCode()).isEqualTo(201);
        assertThat(result.headers().firstValue("Set-Cookie")).isEmpty();
        JsonNode body = mapper.readTree(result.body());
        UUID userId = UUID.fromString(body.path("id").asString());
        assertThat(body).isEqualTo(mapper.valueToTree(Map.of(
                "id", userId.toString(), "name", "Test User", "email", "test@example.test",
                "role", "USER", "message", "Registration successful")));
        assertThat(result.body()).doesNotContain(password, "password", "token");

        Map<String, Object> account = jdbc.queryForMap("SELECT * FROM users WHERE id = ?", userId);
        assertThat(account).containsEntry("role", "USER").containsEntry("is_active", true)
                .containsEntry("name", "Test User").containsEntry("email", "test@example.test");
        assertThat(account.get("created_at")).isNotNull();
        assertThat(account.get("updated_at")).isNotNull();
        String hash = (String) account.get("password_hash");
        assertThat(hash).startsWith("$2a$12$").isNotEqualTo(password);
        assertThat(encoder.matches(password, hash)).isTrue();
        assertThat(encoder.matches(password.strip(), hash)).isFalse();
        assertThat(result.body()).doesNotContain(hash);

        Map<String, Object> defaults = jdbc.queryForMap("SELECT * FROM user_preferences WHERE user_id = ?", userId);
        assertThat(defaults).containsEntry("timezone", "UTC")
                .containsEntry("weekly_report_enabled", true)
                .containsEntry("monthly_report_enabled", true)
                .containsEntry("notifications_enabled", true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM consent_events WHERE user_id = ?", Long.class, userId)).isZero();
    }

    @Test
    void rejectsRepeatRegistrationEvenWithADifferentEmailCase() throws Exception {
        assertThat(register("First Person", "duplicate@example.test", "Example@123").statusCode()).isEqualTo(201);
        assertConflict(register("Other Person", "duplicate@example.test", "Example@123"));
        assertConflict(register("Other Person", "  DUPLICATE@Example.test ", "Example@123"));
        assertThat(userCount("duplicate@example.test")).isEqualTo(1L);
    }

    @Test
    void resolvesConcurrentDuplicateRequestsWithTheDatabaseIndex(CapturedOutput output) throws Exception {
        String email = "race@example.test";
        String password = "Concurrent@123";
        var bothPassedTheEmailCheck = new CyclicBarrier(2);
        doAnswer(invocation -> {
            bothPassedTheEmailCheck.await(10, TimeUnit.SECONDS);
            return invocation.callRealMethod();
        }).when(encoder).encode(password);

        try (var requests = Executors.newFixedThreadPool(2)) {
            var first = requests.submit(() -> register("First Person", email, password));
            var second = requests.submit(() -> register("Second Person", "RACE@example.test", password));
            var responses = List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));

            assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 409);
            assertConflict(responses.stream().filter(response -> response.statusCode() == 409).findFirst().orElseThrow());
        }
        assertThat(userCount(email)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM user_preferences p JOIN users u ON u.id = p.user_id WHERE u.email = ?
                """, Long.class, email)).isEqualTo(1L);
        assertThat(output.getAll()).doesNotContain(email, password);
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void rejectsInvalidFields(Map<String, String> request, String field, String message) throws Exception {
        var response = post(mapper.writeValueAsString(request));
        assertThat(response.statusCode()).isEqualTo(400);
        var body = mapper.readTree(response.body());
        assertThat(body.path("code").asString()).isEqualTo("VALIDATION_ERROR");
        assertThat(body.path("fieldErrors").path(field).asString()).isEqualTo(message);
        assertThat(userCount("bad@example.test")).isZero();
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of(Map.of("name", "  ", "email", "bad@example.test", "password", "Example@123"),
                        "name", "Enter your full name."),
                Arguments.of(Map.of("name", "𝒜", "email", "bad@example.test", "password", "Example@123"),
                        "name", "Use 2 to 100 characters for your name."),
                Arguments.of(Map.of("name", "Test\0User", "email", "bad@example.test", "password", "Example@123"),
                        "name", "Enter a name without control characters."),
                Arguments.of(Map.of("name", "Test User", "email", "invalid-email", "password", "Example@123"),
                        "email", "Enter a valid email address."),
                Arguments.of(Map.of("name", "Test User", "email", "bad@example.test", "password", "lowercase123"),
                        "password", "Include an uppercase letter, a lowercase letter, a digit, and a special character."),
                Arguments.of(Map.of("name", "Test User", "email", "bad@example.test", "password", "Ab1!"),
                        "password", "Use at least 8 characters."),
                Arguments.of(Map.of("name", "Test User", "email", "bad@example.test", "password", "A1!" + "é".repeat(35)),
                        "password", "Use no more than 72 UTF-8 bytes."));
    }

    @Test
    void acceptsExactly72Utf8Bytes() throws Exception {
        String password = "A1!" + "é".repeat(34) + "z";
        assertThat(register("Test User", "byte-limit@example.test", password).statusCode()).isEqualTo(201);
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, "byte-limit@example.test");
        assertThat(encoder.matches(password, hash)).isTrue();
    }

    @Test
    void requiresAllThreeFields() throws Exception {
        var response = post("{}");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(response.body()).path("fieldErrors")).isEqualTo(mapper.valueToTree(Map.of(
                "name", "Enter your full name.", "email", "Enter your email address.", "password", "Enter a password.")));
    }

    @Test
    void rejectsMalformedJsonAndUnexpectedFields() throws Exception {
        var malformed = post("{\"password\":\"sensitive test value\"");
        assertThat(malformed.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(malformed.body()).path("code").asString()).isEqualTo("INVALID_JSON");
        assertThat(malformed.body()).doesNotContain("sensitive test value");

        var extraField = post(mapper.writeValueAsString(Map.of(
                "name", "Test User", "email", "bad@example.test", "password", "Example@123", "role", "ADMIN")));
        assertThat(extraField.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(extraField.body()).path("code").asString()).isEqualTo("INVALID_JSON");

        var wrongType = post(mapper.writeValueAsString(Map.of(
                "name", 123, "email", "bad@example.test", "password", "Example@123")));
        assertThat(wrongType.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(wrongType.body()).path("code").asString()).isEqualTo("INVALID_JSON");
        assertThat(userCount("bad@example.test")).isZero();
    }

    @Test
    void rollsBackUserCreationWhenTheDatabaseRejectsPreferences(CapturedOutput output) throws Exception {
        jdbc.execute("""
                CREATE FUNCTION reject_test_preferences() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF EXISTS (SELECT 1 FROM users WHERE id = NEW.user_id AND email = 'rollback@example.test') THEN
                        RAISE EXCEPTION 'Synthetic preference failure' USING ERRCODE = '23514';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """);
        try {
            jdbc.execute("""
                    CREATE TRIGGER reject_test_preferences BEFORE INSERT ON user_preferences
                    FOR EACH ROW EXECUTE FUNCTION reject_test_preferences()
                    """);
            try {
                var response = register("Test User", "rollback@example.test", "Example@123");
                assertThat(response.statusCode()).isEqualTo(500);
                assertThat(mapper.readTree(response.body()).path("code").asString()).isEqualTo("SERVER_ERROR");
                assertThat(response.body()).doesNotContain("Synthetic preference failure", "23514", "Example@123");
                assertThat(userCount("rollback@example.test")).isZero();
                assertThat(output.getAll()).doesNotContain("Synthetic preference failure", "rollback@example.test", "Example@123");
            } finally {
                jdbc.execute("DROP TRIGGER reject_test_preferences ON user_preferences");
            }
        } finally {
            jdbc.execute("DROP FUNCTION reject_test_preferences()");
        }
    }

    @Test
    void keepsHealthPublicAndDeniesOtherRoutesAndMethods() throws Exception {
        var health = send(request("/actuator/health").GET());
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).isEqualTo("{\"status\":\"UP\"}");

        assertThat(send(request("/api/v1/users/me").GET()).statusCode()).isEqualTo(401);
        List<HttpResponse<String>> denied = List.of(
                send(request(REGISTER_PATH).GET()),
                send(request("/api/v1/reports").GET()));
        assertThat(denied).allSatisfy(response -> {
            assertThat(response.statusCode()).isEqualTo(403);
            assertThat(mapper.readTree(response.body()).path("code").asString()).isEqualTo("ACCESS_DENIED");
        });
    }

    @Test
    void onlyAllowsRegistrationPreflightFromTheConfiguredOrigin() throws Exception {
        var valid = preflight("http://localhost:5173");
        assertThat(valid.statusCode()).isEqualTo(200);
        assertThat(valid.headers().firstValue("Access-Control-Allow-Origin")).contains("http://localhost:5173");
        assertThat(valid.headers().firstValue("Access-Control-Allow-Methods")).contains("POST");
        assertThat(valid.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();

        var invalid = preflight("https://other.example.test");
        assertThat(invalid.statusCode()).isEqualTo(403);
        assertThat(invalid.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }

    private long userCount(String email) {
        return jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Long.class, email);
    }

    private void assertConflict(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(409);
        JsonNode body = mapper.readTree(response.body());
        assertThat(body.path("code").asString()).isEqualTo("EMAIL_ALREADY_REGISTERED");
        assertThat(body.path("fieldErrors").path("email").asString()).isEqualTo("This email address is already registered.");
    }

    private HttpResponse<String> register(String name, String email, String password) throws Exception {
        return post(mapper.writeValueAsString(Map.of("name", name, "email", email, "password", password)));
    }

    private HttpResponse<String> post(String body) throws Exception {
        return send(request(REGISTER_PATH).header("Content-Type", "application/json")
                .header("Origin", "http://localhost:5173").header("X-MindReflect-CSRF", "1")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private HttpResponse<String> preflight(String origin) throws Exception {
        return send(request(REGISTER_PATH).header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(15));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
