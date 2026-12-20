# Architecture

MindReflect AI uses a modular monolith. React sends HTTP requests to one Spring Boot backend. The backend owns all application data access through Spring Data JPA, Hibernate and PostgreSQL. Flyway owns changes to the database schema. Hibernate validates the schema on startup. The backend process uses UTC so JDBC connections are independent of the host's time zone.

| Environment | PostgreSQL |
| --- | --- |
| Development | PostgreSQL 17 in Docker Compose, published on loopback port 5433 |
| Integration tests | An isolated PostgreSQL 17 Testcontainers instance with an ephemeral host port |
| Production | Supabase PostgreSQL, reached only by the backend over verified TLS |

The production profile uses the same direct or Supabase session pooler endpoint for Flyway and the runtime datasource, with separate credentials. The browser receives only the Spring API base URL. The Supabase Data API stays disabled. See [deployment planning](deployment.md).

## Implemented boundary

The public HTTP surface includes health, registration, login, refresh, logout, and email link confirmation. Current-user, preferences, consent, account deletion, conversation, and mood endpoints require a bearer JWT. Spring Security denies other endpoints by default. [API contracts](api-contracts.md)

Flyway V1 implements the approved 11-table schema, including ownership-safe foreign keys for report attachments, chat insight sources, and refresh token replacements. PostgreSQL enforces uniqueness and maintains update timestamps. Feature-specific JPA mappings follow their respective milestones. [Database schema](database-schema.md)

The registration controller, service, and DTOs live in `com.mindreflect.auth.registration`. Shared Hibernate entities and Spring Data JPA repositories live in `com.mindreflect.users`. The service hashes passwords for both new and duplicate attempts. New accounts and default preferences are inserted in one transaction. A duplicate or concurrent conflict returns the same public receipt as a new registration.

## Authentication and sessions

`auth.login` verifies credentials with BCrypt. Unknown users are checked against a dummy BCrypt hash at the same configured cost. Spring Security validates HS256 JWTs carrying `sub`, `sid`, `iss`, `aud`, `iat`, `exp`, `jti`, and `role`. Tokens default to 15 minutes. The protected-request projection checks current role, active account status, issuance cutoff, and a live refresh-token family. Logout or reuse revocation immediately blocks that family's access tokens. [Spring Security JWT](https://docs.spring.io/spring-security/reference/7.0/servlet/oauth2/resource-server/jwt.html)

`auth.session` hashes random 32-byte opaque refresh credentials with SHA-256 and stores the hashes in `refresh_tokens`. Login starts a family with a seven-day deadline. Refresh and logout acquire the PostgreSQL user row lock before inspecting token state. A rotation writes a replacement, revokes the old token, and preserves the family and original expiry. If two requests present the same token, one can succeed. The second detects reuse and commits family-wide revocation before returning 401. Access and refresh credentials for that family then fail authorization. Other signed-in devices retain their own families.

The browser sends an exact trusted Origin, a non-simple `X-MindReflect-CSRF: 1` header, and JSON for every auth POST. The application checks all three before processing the request. Spring CORS allows credentials only for the session endpoints and uses an explicit origin allowlist. This CSRF policy assumes trusted origins run trusted scripts and browser cross-origin requests follow preflight rules. SameSite provides an additional cookie restriction. [OWASP CSRF guidance](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html)

React keeps access tokens in memory and restores the session through the HttpOnly cookie on startup. The protected Axios client retries a 401 once after a shared refresh. Login and refresh use a separate client. Web Locks serialize cookie-changing requests across same-origin tabs where supported, and BroadcastChannel shares sign-out events without credentials. Older browsers and tabs on distinct origins can still race. Authentication rejections clear state, while connectivity failures show a recoverable state. [Web Locks API](https://developer.mozilla.org/en-US/docs/Web/API/Web_Locks_API)

The fixed-window login and registration limiter uses the socket peer address and normalized email in bounded single-process memory. It ignores forwarding headers. On restart the counters reset, and multiple replicas need a shared rate-limiting strategy. Behind a reverse proxy, multiple users can share the same observed peer address.

## Planned boundaries

Weekly and monthly reporting and report notification delivery live in the monolith. [Database schema](database-schema.md)

## Chat and conversations

The `conversations` package owns conversation metadata and ownership checks. The `chat` package owns message history, the versioned wellness prompt, provider dispatch, and atomic turn persistence. It verifies current consent before the network call and again under the existing user lock before saving. Durable message IDs provide completed-send replay using the existing schema. [Chatbot architecture](chatbot-architecture.md) · [AI safety](ai-safety.md)

The `insights` package analyzes user-authored messages on explicit request, with a dedicated prompt and bounded executor. It reuses the Groq transport and consent synchronization already used by chat. Flyway V2 adds insight lifecycle and provenance fields. The reusable query service provides current, consented insights for future reports. [Conversation analysis](conversation-analysis.md)

## Daily mood tracking

The `moods` package owns the Hibernate mood entry mapping, authenticated daily saves, deletion, paginated history, and deterministic aggregate calculations. Mood writes serialize against timezone changes, privacy changes, and account deletion using the existing user-row lock. The reusable summary service reads dates and scores only. The React dashboard and mood workspace share the daily check-in component. [Mood tracking](mood-tracking.md)

## Wellness reports

The `reports` package aggregates existing mood summaries and period-confined insights, claims a weekly or monthly report under the account lock, and dispatches optional Groq narrative generation through a shared bounded worker. Flyway V3 adds snapshot metadata and source-invalidation triggers. V4 applies the same lifecycle to monthly snapshots and adds a comparison interaction timestamp. The two cadences have separate REST routes, period and coverage rules, and narrative prompts. [Weekly reporting](weekly-reports.md) · [Monthly reporting](monthly-reports.md)

The `notifications` package owns reminder scheduling, the authenticated center, settings, and the optional email adapter. It reuses report eligibility, uses V5's indexed schedule cursor and unique period keys, and rechecks permissions and source freshness for delivery. The account row lock serializes scheduling with preferences and consent changes. External email calls run outside transactions under a bounded delivery lease. [Notification architecture](notifications-and-delivery.md)

The `verification` package shares the email adapter. V7 adds an expiring digest per account and an active-session index. Address changes clear verification and email opt-in in the same transaction. Verification never changes a user's role or selects consent options. [Email verification](email-verification.md) · [Threat model](threat-model.md)

The `admin` package serves an account projection, audited status changes, bounded aggregate PostgreSQL queries, and health indicators. The `analytics` package records opted-in product activity and report-period stages and separately captures anonymous operational outcomes. V6 adds these projections and the administrative audit table. Privileged access still uses the existing role and session model. [Admin workspace](admin-dashboard.md) · [Analytics architecture](product-analytics.md)

## Preferences and privacy

The `preferences`, `consent`, and `account` packages use the authenticated UUID and the existing PostgreSQL schema. Writes lock the user row before updating preferences, appending a consent event and removing derived data, or deleting the account. Account deletion requires password verification with a separate bounded limit, and it reuses the refresh cookie clearing response. [Spring Data JPA locking](https://docs.spring.io/spring-data/jpa/reference/jpa/locking.html)

React checks server-side acknowledgement before opening the dashboard. Onboarding saves preferences and explicit optional choices before acknowledging the privacy notice. Settings stays accessible so users can review the notice, withdraw optional permissions, and delete their account. [Privacy and consent design](privacy-and-consent.md)
