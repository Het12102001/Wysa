# MindReflect AI

Read the milestone brief and the relevant files in docs/ before editing. Preserve existing work and implement one reviewable checkpoint at a time. Stop after each requested checkpoint and report what changed, what was verified and what is blocked. Use docs/database-schema.md and the versioned Flyway migrations as the approved schema reference.

Use a modular Spring Boot monolith with Java 21, Spring Data JPA, Hibernate, Flyway, and PostgreSQL. Use React with JavaScript and JSX, Vite, Tailwind CSS, React Router, Axios and Lucide. Keep browser data access behind the Spring Boot REST API. Use custom Spring Security and JWT when implementing authentication.

Group backend code by feature. Keep each feature's controller, service, and DTOs in its package. Place shared JPA entities and repositories in the package that owns their data.

Use Docker PostgreSQL 17 locally, Testcontainers PostgreSQL for integration tests, and Supabase PostgreSQL in production. Use server-side environment variables and verified TLS with the Supabase CA. Support direct or session pooler connections for both Spring and Flyway. Disable the Supabase Data API and use separate least-privilege runtime and migration roles. Keep Supabase Auth and SDKs out of the application. Preserve the approved 11-table logical schema.

Use synthetic test data and keep credentials and sensitive content out of source, browser bundles and logs. Never claim a test or deployment succeeded without verification. Do not commit, push or deploy automatically.
