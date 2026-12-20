# Production readiness and recovery

The application uses the existing Spring Boot and React deployment, with managed Supabase PostgreSQL in production and Docker PostgreSQL 17 for local development. The controlled verification environment uses local provider mocks except for separately approved Groq smoke requests. [Deployment configuration](deployment.md) · [Open risks](risk-register.md)

## Stage the rollout

1. Provision an isolated Supabase staging database and test the application with a direct or session-pooler connection and `sslmode=verify-full`. Confirm the trusted database certificate and separate Flyway owner and runtime credentials. Restrict managed database roles and disable the Data API for application tables.
2. Save an encrypted, access-controlled backup of the private schema. Use the hosting secret mechanism or a private PostgreSQL password file. Restore the backup into an isolated database and record the resulting recovery time and record checks before rollout.
3. Run Flyway V7 as the migration role while new deployments and scheduled jobs are paused. Match the expected Flyway history, ownership, and grants. Launch the upgraded package with the runtime role and confirm health, login, report reads, verification status, and admin access. Re-enable the scheduler after those checks.
4. Verify CSP, CORS, secure cookies, redirect behavior, HSTS, and a local test account through the deployed browser domains. Validate authorized provider samples and operational failure handling before enabling live provider features. Leave `NOTIFICATION_EMAIL_MODE=disabled` until the verified sender and approved staging recipient checks pass.

## Failure recovery

If V7 fails, leave traffic behind the previous release boundary and inspect the migration owner connection and Flyway validation status. PostgreSQL rolled back the deliberate V7 failure in the local upgrade test, leaving the V6 data and history intact. Fix the cause and rerun migration against an isolated restore before retrying production. If a release fails after a successful upgrade, preserve the upgraded database and use a tested release and schema recovery plan. A pre-V7 binary normally rejects a V7 Flyway history. Verify rollback on an isolated restore before accepting traffic, and record any data written after the backup. Use the approved restore process to recover from a database outage or damaged migration state. Do not rewrite recorded migration checksums to conceal an unexpected change.

The controlled verification commands and measurements are documented in the [security audit](security-audit.md), [performance audit](performance-audit.md), and [accessibility audit](accessibility-audit.md).

## Local acceptance record

| Area | Result |
| --- | --- |
| Authentication, authorization, account deletion, and admin controls | Verified with Spring integration tests and Chrome. The upgraded path rechecks session families and preserves ownership and audit boundaries. |
| Email verification and notifications | Verified with synthetic users and the local email mock, including explicit opt-in, session expiry, and consent withdrawal. |
| Data integrity | Fresh V1–V7, V6-to-V7 upgrade, application startup, existing verified data, and transaction rollback and recovery passed locally. V1–V6 were preserved. |
| AI reliability | Chat authenticated successfully against live Groq. The earlier live analysis call returned HTTP 400. Mock-backed chat, insights, weekly reports, monthly reports, and failure regressions passed. Revised structured requests need live verification. |
| Accessibility and performance | Chrome, axe, mobile viewport checks, and local query and HTTP benchmarks recorded. Final assistive technology review and deployed performance remain open. |
| Release | Production builds pass locally. Staging Supabase, deployed cookie and header checks, and real email delivery require separate verification. |
