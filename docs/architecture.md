# Architecture

MindReflect AI uses a modular monolith. React sends HTTP requests to one Spring Boot backend. The backend owns all application data access through Spring Data JPA, Hibernate and PostgreSQL. Flyway owns changes to the database schema. Hibernate validates the schema on startup. The backend process uses UTC so JDBC connections are independent of the host's time zone.

| Environment | PostgreSQL |
| --- | --- |
| Development | PostgreSQL 17 in Docker Compose, published on loopback port 5433 |
| Integration tests | An isolated PostgreSQL 17 Testcontainers instance with an ephemeral host port |
| Production | Supabase PostgreSQL, reached only by the backend over verified TLS |

The production profile uses the same direct or Supabase session pooler endpoint for Flyway and the runtime datasource, with separate credentials. The browser receives only the Spring API base URL. The Supabase Data API stays disabled and the application uses its own Spring Security and JWT authentication when the authentication milestone is implemented. See [deployment planning](deployment.md).

## Implemented boundary

The public HTTP surface includes `GET /actuator/health` and `POST /api/v1/auth/register`. Health checks the application and its database connectivity and returns only a status. React calls the registration API from `/register` through Axios. Spring Security permits only these methods and routes. Its CORS policy accepts explicit environment-specific frontend origins, with cookies and server sessions disabled. Reassess CSRF protection when refresh-token cookies are introduced. [Spring Security CORS](https://docs.spring.io/spring-security/reference/servlet/integrations/cors.html)

Flyway V1 implements the approved 11-table schema, including ownership-safe foreign keys for report attachments, chat insight sources, and refresh token replacements. PostgreSQL enforces uniqueness and maintains update timestamps. Feature-specific JPA mappings follow their respective milestones. [Database schema](database-schema.md)

The registration controller, service, and DTOs live in `com.mindreflect.auth.registration`. Shared Hibernate entities and Spring Data JPA repositories live in `com.mindreflect.users`. The service hashes the password, inserts the active user, and creates default preferences in one transaction. It maps the named PostgreSQL email uniqueness violation to the same conflict response as its preliminary duplicate check.

## Planned boundaries

Login and account sessions, conversations, mood tracking and reports will live within the monolith. Define each module's contract and persistence mapping from its approved milestone before implementation. See [API contracts](api-contracts.md) and the [database schema record](database-schema.md).
