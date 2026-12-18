package com.mindreflect;

import java.net.URI;
import java.sql.Connection;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("dev")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = "management.endpoints.web.cors.allowed-origins=http://localhost:5173"
)
class MindReflectApplicationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    @LocalServerPort
    private int port;

    @Test
    void connectsToPostgres() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
            assertThat(connection.getMetaData().getDatabaseMajorVersion()).isEqualTo(17);
            assertThat(connection.isValid(2)).isTrue();
        }
    }

    @Test
    void initializesFlywayWithValidationAndCleanDisabled() {
        var configuration = flyway.getConfiguration();
        assertThat(configuration.getLocations()).extracting(location -> location.getDescriptor())
                .containsExactly("classpath:db/migration");
        assertThat(configuration.isCleanDisabled()).isTrue();
        assertThat(configuration.isValidateOnMigrate()).isTrue();
        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
    }

    @Test
    void exposesHealthStatusAndAllowsTheDevelopmentOrigin() {
        var response = RestClient.create().get()
                .uri(URI.create("http://localhost:" + port + "/actuator/health"))
                .header("Origin", "http://localhost:5173")
                .retrieve()
                .toEntity(String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getContentType()).isNotNull()
                .matches(type -> MediaType.APPLICATION_JSON.isCompatibleWith(type)
                        || type.getSubtype().endsWith("+json"));
        assertThat(response.getHeaders().getAccessControlAllowOrigin()).isEqualTo("http://localhost:5173");
        assertThat(response.getBody()).isEqualTo("{\"status\":\"UP\"}");
    }
}
