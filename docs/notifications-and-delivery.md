# Report notifications and delivery

## In-app reminders

MindReflect sends availability reminders for completed weeks and calendar months. The default is Monday and the first of the month at 9:00 a.m. in the saved IANA timezone, with quiet hours from 10:00 p.m. to 8:00 a.m. Settings controls each cadence, in-app delivery, email opt-in, the delivery time, and quiet hours. Equal quiet-hour endpoints disable the quiet interval. A later start and earlier end define an overnight interval. The notification center retains up to 90 days of reminders.

A reminder uses generic signed-in copy and the exact calendar period. The scheduler asks the report feature whether the period has eligible data under the current privacy and AI permissions. One recorded check-in is enough for a mood-only reminder. Empty periods and reports already opened are suppressed. The scheduler never calls report generation. Opening a reminder marks it read and directs the user to an existing owned report or offers explicit generation for that period. A missing or expired destination offers navigation back to report history. The notification list and email worker recheck source eligibility, so deleted sources can remove a reminder from view even when its deduplication record is retained. Current privacy acknowledgement is required throughout. Privacy withdrawal removes managed reminders, and account deletion cascades to their rows.

## Scheduler and database

Spring Scheduler scans an indexed due cursor on existing `user_preferences` rows every minute by default. Each tick considers at most 100 due owners and eight email groups. A PostgreSQL user-row lock with `SKIP LOCKED` serializes reminder creation with preferences, consent changes, and concurrent workers. It advances the cursor and creates reminders in one transaction. Preference changes reset the cursor. Each scan considers the latest boundary per cadence. The scheduler catches up within 24 hours of the quiet-adjusted delivery time and drops older opportunities. It takes the earlier occurrence of an ambiguous delivery time and moves nonexistent times forward through the DST gap. Quiet hours ending in a repeated interval use the later occurrence. [Spring scheduling](https://docs.spring.io/spring-framework/reference/integration/scheduling.html) · [PostgreSQL locking](https://www.postgresql.org/docs/17/sql-select.html#SQL-FOR-UPDATE-SHARE)

Flyway V5 uses the existing 11 tables. It adds notification timing and channel preferences, verified-address metadata, report-period notification uniqueness, action timestamps, and a delivery lease. Weekly/monthly collisions produce two in-app items and one email with both exact destinations when the reminders are due in the same scan. The email leader stores the delivery state for the group. The scheduler prunes expired rows in bounded batches.

## Optional email

Email starts disabled. The configured modes are `disabled`, loopback `mock` under the development or test profile, and `resend` via HTTPS. The frontend's trusted origin is configured on the backend. Resend requires a configured sender and server-side API key. It uses an idempotency key derived from an opaque delivery ID. Email links require the usual sign-in, preserve the intended destination, and contain an opaque notification ID and a channel marker. The backend checks the owner, period, availability, and channel. A settings link lets a user turn off email. The plain-text message has no wellness details, tracking pixels, attachments, or session credentials. [Resend idempotency keys](https://resend.com/docs/dashboard/emails/idempotency-keys)

A claim transaction sets a two-minute lease and releases database locks before the network request. A second check verifies that the lease, account, destination, address, consent, and email choices are current and that quiet hours permit delivery. Retries run after two and ten minutes, with up to three attempts and a 24-hour deadline. Timeouts, server failures, and expired processing leases have uncertain acceptance and retain the same provider key on retries. Permanent failure, exhausted uncertain outcomes, suppression, and provider acceptance are stored as distinct states. Disabling email or a cadence cancels pending deliveries, including a grouped delivery containing that cadence. An in-flight request may already have reached the provider when a preference changes. Provider acceptance is measured separately from inbox delivery.

Registered accounts start unverified. This milestone has no address-verification flow or method for users to mark themselves verified. Real delivery therefore remains gated even with an API key configured. Address changes clear verification. A future verified-address flow needs its own review before production email can be enabled for users.

## Local configuration

Use the Docker PostgreSQL setup in the README and start the backend with the `dev` profile. Default in-app mode needs no email service. The notification integration tests use a disposable database, a Java test clock, verified synthetic address fixtures, and a loopback HTTP mock. Run from `backend` with `.\mvnw.cmd "-Dtest=NotificationIntegrationTest,NotificationScheduleTest" test`. The tests validate failure, recovery, and idempotency without contacting an email provider.

For the Chrome workflow on Windows, run the backend verification first and install the frontend dependencies. Then run `powershell.exe -NoProfile -File .\scripts\verify-notifications.ps1` from the project root. The script uses Java 21, Chrome, Docker PostgreSQL 17, and Node.js with built-in WebSocket and Fetch support. Set `-JavaExecutable` and `-ChromeExecutable` if those products are installed elsewhere. It runs Vite on port 5175, starts loopback mocks, uses a controlled test clock, prints the screenshot directory, and stops its processes and database after verification.

For a local mock service, set `NOTIFICATION_EMAIL_MODE=mock`, `NOTIFICATION_MOCK_ENDPOINT=http://127.0.0.1:<port>/emails`, and `NOTIFICATION_PUBLIC_ORIGIN=http://localhost:5173`. Mock dispatch accepts only synthetic `.test` recipients. Use disposable database fixtures for verified test accounts and retain the default disabled email mode with personal data. The mock accepts the same JSON fields as the provider plus an idempotency header. Return 202 to simulate provider acceptance, 429 to simulate throttling, or 503 to exercise uncertain outcomes. Set `NOTIFICATION_SCHEDULER_ENABLED=false` to pause background processing locally.

## Product analytics

Events use the `notification_` prefix with cadence, channel, and outcome. They capture eligible and suppressed reminders, creation, in-app availability, first read, first action by channel, first attributed report open, email attempts and outcomes, preference changes, and opt-in or opt-out. Read and click timestamps deduplicate repeated actions. Attribution requires an owned notification click and a matching readable report within seven days of that channel's first click. Each logical notification can attribute one open across its channels. Existing weekly and monthly open events measure total readership. Attribution is an additional signal, so totals and attributed events must avoid double counting. Event logs omit account identifiers, addresses, wellness data, report text, and notification IDs.

| Metric | Numerator / denominator |
| --- | --- |
| Notification coverage | Eligible report periods with an in-app reminder / eligible report periods |
| Read rate | Unique notifications marked read / available in-app notifications |
| Click-through rate | Unique notification actions per channel / available notifications for that channel |
| Report conversion | Unique attributed report opens / unique notification actions |
| Email acceptance | Provider-accepted email groups / attempted email deliveries |
| Opt-out rate | Users who disabled a channel / users with that channel enabled at period start |
| Report helpfulness | Current positive votes / current valid votes |
| Repeat report engagement | Users who revisited a report / users who opened a report |

Use unavailable for zero denominators. Historical channel cohorts and distinct eligible users require a privacy-reviewed aggregate or snapshot. The application records event signals and bounded engagement timestamps. They measure use and feedback. Establishing a causal effect requires a separate experiment. [Monthly reporting analytics](monthly-reports.md#product-analytics)

## Production considerations

Production stays on Supabase PostgreSQL via Spring Boot with verified TLS and a least-privilege runtime login. Apply V5 with the migration role and add the notification table grants before enabling the scheduler on a rollout. Size scan frequency and the database pool for the deployment. Keep real email disabled until address verification, sender DNS, provider retention, and deployed sign-in links have been reviewed. Browser and email tests use synthetic data and local providers. [Deployment plan](deployment.md)
