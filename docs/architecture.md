# Architecture

MindReflect AI uses a modular monolith. React sends HTTP requests to one Spring Boot backend. The backend owns all application data access through Spring Data JPA, Hibernate and PostgreSQL. Flyway owns changes to the database schema. Hibernate validates the schema on startup. The backend process uses UTC so JDBC connections are independent of the host's time zone.

| Environment | PostgreSQL |
| --- | --- |
| Development | PostgreSQL 17 in Docker Compose, published on loopback port 5433 |
| Integration tests | An isolated PostgreSQL 17 Testcontainers instance with an ephemeral host port |
| Production | Supabase PostgreSQL, reached only by the backend over verified TLS |

The production profile uses the same direct or Supabase session pooler endpoint for Flyway and the runtime datasource, with separate credentials. The browser receives only the Spring API base URL. The Supabase Data API stays disabled and the application uses its own Spring Security and JWT authentication when the authentication milestone is implemented. See [deployment planning](deployment.md).

## Implemented boundary

The public HTTP surface is `GET /actuator/health`. It checks the Spring application and its database connectivity and returns only a status. The temporary landing page calls it using Axios and offers retry when the request fails or the application reports an unhealthy status. The health endpoint accepts cross-origin GET requests from configured frontend origins.

Flyway V1 implements the approved 11-table schema, including ownership-safe foreign keys for report attachments, chat insight sources, and refresh token replacements. PostgreSQL enforces uniqueness and maintains update timestamps. Feature-specific JPA mappings follow their respective milestones. [Database schema](database-schema.md)

## Planned boundaries

Authentication and account management, conversations, mood tracking and reports will live within the monolith. Registration is its own review checkpoint. Define each module's contract and persistence mapping from its approved milestone before implementation. See [API contracts](api-contracts.md) and the [database schema record](database-schema.md).
