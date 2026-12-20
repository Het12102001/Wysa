# Database schema

[V1__create_initial_schema.sql](../backend/src/main/resources/db/migration/V1__create_initial_schema.sql) creates the approved 11 business tables. Flyway's schema history is infrastructure metadata. Flyway manages schema changes and Hibernate runs with `ddl-auto=validate`. Feature-specific mappings and application logic are added in their respective milestones.

Each core table has an `id UUID PRIMARY KEY DEFAULT gen_random_uuid()`. All core columns are required unless marked nullable. Core `created_at` columns use `TIMESTAMPTZ DEFAULT NOW()`. Tables with `updated_at` use the same definition and share a `BEFORE UPDATE` trigger that assigns `statement_timestamp()`. This keeps timestamps consistent across rows updated by one statement, including updates issued outside JPA. `entry_date`, `period_start`, and `period_end` are local calendar dates.

V6 retains the 11 core tables and adds four administrative and analytics tables. The activity and report-period projections use composite primary keys so duplicates merge within their measurement unit. They reference a random analytics subject on `users` with deletion cascades. `analytics_operations` stores anonymous bounded event metadata. The append-only `admin_audit` journal references admin actors and account targets with identifiers cleared on deletion. V6 adds optional participation timestamps, a session issuance cutoff, and authenticated notification attribution channel metadata. [Analytics architecture and retention](product-analytics.md)

V7 adds `email_verifications` for a total of 16 application tables. Each row is keyed by `user_id` with deletion cascade. It stores the target address, unique SHA-256 digest, issuance, and expiration. The expiry index supports bounded cleanup. A separate partial index over unrevoked `refresh_tokens` supports the access check. Existing verification timestamps, report data, and preferences survive migration. A subsequent email address change clears confirmation, the pending token, and the reminder email opt-in. [V7 migration](../backend/src/main/resources/db/migration/V7__verified_email_and_session_access.sql)

## Tables

### users

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| name | VARCHAR(100) | Non-blank |
| email | VARCHAR(255) | Non-blank and case-insensitively unique |
| password_hash | VARCHAR(255) | Non-blank password hash |
| role | VARCHAR(20) | `USER` or `ADMIN`, default `USER` |
| is_active | BOOLEAN | Default `TRUE` |
| created_at, updated_at | TIMESTAMPTZ | Common timestamp rules |

Unique index on `LOWER(email)`. Registration normalizes emails before writing them and stores only BCrypt password hashes.

### user_preferences

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| user_id | UUID | Unique FK to `users.id` |
| timezone | VARCHAR(64) | Default `UTC` |
| weekly_report_enabled, monthly_report_enabled, notifications_enabled | BOOLEAN | Default `TRUE` |
| created_at, updated_at | TIMESTAMPTZ | Common timestamp rules |

The unique constraint covers lookups by user. The preferences service will validate IANA time zone identifiers.

### refresh_tokens

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| user_id | UUID | FK to `users.id` |
| token_hash | VARCHAR(128) | Unique refresh token hash |
| token_family_id | UUID | Rotation family |
| expires_at | TIMESTAMPTZ | After `created_at` |
| revoked_at | TIMESTAMPTZ | Nullable, at or after `created_at` |
| replaced_by_token_id | UUID | Nullable, replacement belongs to the same user and family |
| created_at | TIMESTAMPTZ | Common timestamp rules |

The replacement FK references `(id, user_id, token_family_id)`, backed by a unique constraint. A token cannot replace itself. Deleting a replacement clears just the reference. Lookup indexes cover `user_id`, `token_family_id`, and `expires_at`. The authentication milestone will implement rotation and revocation using hashes.

### conversations

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| user_id | UUID | FK to `users.id` |
| title | VARCHAR(200) | Default `New conversation` |
| status | VARCHAR(20) | `ACTIVE` or `ARCHIVED`, default `ACTIVE` |
| created_at, updated_at | TIMESTAMPTZ | Common timestamp rules |

Index on `(user_id, updated_at DESC)`.

### messages

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| conversation_id | UUID | FK to `conversations.id` |
| sender | VARCHAR(20) | `USER` or `ASSISTANT` |
| content | TEXT | Non-blank |
| created_at | TIMESTAMPTZ | Common timestamp rules |

Unique `(conversation_id, id)` supports insight ownership checks. Index on `(conversation_id, created_at, id)` supports ordered reads. Message text, mood notes, report text, and feedback can contain sensitive content. Keep them out of logs and use synthetic fixtures. Finalize application-level encryption and retention before real-user onboarding.

### mood_entries

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| user_id | UUID | FK to `users.id` |
| mood_score | SMALLINT | 1 through 5 |
| mood_label | VARCHAR(30) | Must match the score |
| note | TEXT | Nullable |
| entry_date | DATE | Local calendar date |
| created_at, updated_at | TIMESTAMPTZ | Common timestamp rules |

Approved pairs are `1/VERY_LOW`, `2/LOW`, `3/NEUTRAL`, `4/GOOD`, and `5/VERY_GOOD`. Unique `(user_id, entry_date)` enforces one daily entry and covers date-range lookups by user. Future edits update that entry.

### chat_insights

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| conversation_id | UUID | FK to `conversations.id` |
| source_message_id | UUID | Unique, tied to the conversation by a composite FK |
| emotions, themes, positive_moments, challenges | JSONB | Arrays, default `[]` |
| summary | TEXT | Nullable |
| model_version | VARCHAR(100) | Source model version |
| prompt_version | VARCHAR(30) | Source prompt version |
| created_at | TIMESTAMPTZ | Outcome timestamp for application-managed analysis |
| analysis_state, schema_version | VARCHAR(16), SMALLINT | Nullable for legacy rows. Active rows use PROCESSING, COMPLETED, or FAILED |
| source_at, input_complete | TIMESTAMPTZ, BOOLEAN | Source message timestamp and input completeness, nullable for legacy rows |
| coping_strategies, goals | JSONB | Arrays, default `[]` |
| evidence_quality | VARCHAR(12) | LIMITED, MODERATE, or STRONG for completed analyses |
| lease_id, lease_until | UUID, TIMESTAMPTZ | Present during processing |
| failure_code | VARCHAR(32) | Safe outcome code, present on failure |

The composite FK references `messages(conversation_id, id)`. Flyway V2 adds the analysis columns and a partial index for completed source timelines. PostgreSQL checks JSON collection shape and state metadata consistency. Application validation checks the collection members, provenance, and consent. [Conversation analysis](conversation-analysis.md)

### reports

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| user_id | UUID | FK to `users.id` |
| report_type | VARCHAR(20) | `WEEKLY` or `MONTHLY` |
| period_start, period_end | DATE | Inclusive local calendar dates |
| timezone | VARCHAR(64) | Time zone for that report period |
| title | VARCHAR(200) | Nullable, required for `COMPLETED` |
| summary | TEXT | Nullable, required for `COMPLETED` |
| mood_trends, key_themes, achievements, challenges, recommendations | JSONB | Arrays, default `[]` |
| statistics | JSONB | Object, default `{}` |
| status | VARCHAR(30) | `PENDING`, `PROCESSING`, `COMPLETED`, `FAILED`, or `INSUFFICIENT_DATA`. Default `PENDING` |
| model_version | VARCHAR(100) | Nullable |
| prompt_version | VARCHAR(30) | Nullable |
| retry_count | INTEGER | Nonnegative, default 0 |
| next_retry_at | TIMESTAMPTZ | Nullable |
| processing_started_at | TIMESTAMPTZ | Nullable, required for `PROCESSING` |
| processing_token | UUID | Nullable, required for `PROCESSING` |
| error_code | VARCHAR(100) | Nullable |
| generated_at | TIMESTAMPTZ | Nullable, required for `COMPLETED` |
| opened_at | TIMESTAMPTZ | Nullable, first user open |
| completed_at | TIMESTAMPTZ | Nullable, user completion event at or after `opened_at`. Requires `opened_at` |
| created_at, updated_at | TIMESTAMPTZ | Common timestamp rules |

The end date must be on or after the start date. A week starts Monday and covers seven calendar days. A month starts on the first and covers the entire month, including leap years. Unique `(user_id, report_type, period_start, period_end)` keys reports to their period. Unique `(user_id, id)` supports ownership checks. Lookup indexes cover `(user_id, report_type, period_start DESC)`, `(status, next_retry_at)`, and `(status, processing_started_at)`.

Flyway V3 adds `schema_version`, `source_fingerprint`, `includes_conversations`, `source_conversations`, `narrative`, and `returned_at`. Weekly reports use the existing `statistics` JSONB object, processing lease fields, and feedback table. The status constraint includes PARTIAL and STALE. Source mutation triggers scrub affected live weekly snapshots while preserving their report identity. [Weekly reporting](weekly-reports.md)

Flyway V4 permits monthly snapshots in the existing `reports` table, adds nullable `comparison_viewed_at`, and extends source invalidation to managed monthly reports. The unique cadence/period key and report feedback foreign key serve both cadences in the existing 11-table schema. [Monthly reporting](monthly-reports.md)

### notifications

Flyway V5 stores weekly and monthly availability reminders in this table, independently of report generation. New reminder rows have a unique owner/type/period key, date boundaries, channel state, read and attribution timestamps, and optional email group and lease metadata. Existing report-ready rows retain their composite ownership foreign key. V5 adds reminder scheduling fields to `user_preferences` and nullable `email_verified_at` to `users`. The approved schema has 11 tables. [Notification delivery](notifications-and-delivery.md)

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| user_id | UUID | FK to `users.id` |
| report_id | UUID | Nullable, required for report-ready types and tied to the user by a composite FK |
| type | VARCHAR(30) | `WEEKLY_REPORT_READY`, `MONTHLY_REPORT_READY`, or `GENERAL` |
| title | VARCHAR(200) | Notification title |
| message | TEXT | Notification text |
| is_read | BOOLEAN | Default `FALSE`, true exactly when `read_at` exists |
| created_at | TIMESTAMPTZ | Common timestamp rules |
| read_at | TIMESTAMPTZ | Nullable |

The composite FK references `reports(user_id, id)`. A partial unique index on `(report_id, type)` applies to the two report-ready types. Index on `(user_id, is_read, created_at DESC)`. Use generic wording such as “Your weekly reflection is ready.”

### report_feedback

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| report_id | UUID | Unique, tied to the user by a composite FK |
| user_id | UUID | FK to `users.id` |
| helpfulness_rating | SMALLINT | 1 through 5 |
| is_accurate | BOOLEAN | Nullable |
| feedback | TEXT | Nullable |
| created_at, updated_at | TIMESTAMPTZ | Common timestamp rules |

The composite FK references `reports(user_id, id)`. Index on `user_id`.

### consent_events

| Column | Type | Rules and defaults |
| --- | --- | --- |
| id | UUID | Primary key |
| user_id | UUID | FK to `users.id` |
| consent_type | VARCHAR(50) | `PRIVACY_POLICY`, `AI_PROCESSING`, `CONVERSATION_ANALYSIS`, or `REPORT_GENERATION` |
| policy_version | VARCHAR(30) | Version of the relevant policy |
| granted | BOOLEAN | Grant or withdrawal |
| created_at | TIMESTAMPTZ | Common timestamp rules |

Index on `(user_id, consent_type, created_at DESC, id)`. The runtime role reads and appends these events. Keep its direct update and delete privileges withheld. The consent service orders events by timestamp descending and UUID ascending, serializes changes under the user row lock, and ignores identical consecutive decisions. [Consent and withdrawal rules](privacy-and-consent.md)

## Relationships and deletion

```mermaid
erDiagram
    users ||--o| user_preferences : has
    users ||--o{ refresh_tokens : owns
    refresh_tokens o{--o| refresh_tokens : replaces
    users ||--o{ conversations : owns
    conversations ||--o{ messages : contains
    conversations ||--o{ chat_insights : contains
    messages ||--o| chat_insights : supplies
    users ||--o{ mood_entries : records
    users ||--o{ reports : owns
    users ||--o{ notifications : receives
    reports o|--o{ notifications : references
    reports ||--o| report_feedback : receives
    users ||--o{ report_feedback : provides
    users ||--o{ consent_events : records
```

Preferences allow at most one record per user. Registration creates the record with the database defaults in the same transaction as the account. A general notification may have no report. The composite foreign keys keep insight sources in their own conversation, report notifications and feedback with their own user, and refresh-token replacements in their own user and family. Application routes will still enforce ownership against the authenticated user for reads and writes.

Deleting a user cascades to preferences, refresh tokens, conversations, mood entries, reports, notifications, feedback and consent history. Deleting a conversation cascades to its messages and insights. Deleting a source message removes its insight. Deleting a report removes its attached notifications and feedback. Deleting a replacement token clears only the predecessor's replacement reference.

## JSONB examples

### Insight collections

```json
{
  "emotions": ["stress", "hope"],
  "themes": ["career"],
  "positive_moments": ["Finished a task"],
  "challenges": ["Felt pressed for time"],
  "summary": "The reflection described stress and optimism."
}
```

### Managed report snapshot

The `statistics` JSONB column stores the report snapshot. This excerpt shows recorded and missing daily scores in the shared mood section.

```json
{
  "mood": {
    "recordedDays": 1,
    "totalDays": 30,
    "averageMood": 3.0,
    "dailyTrend": [
      {"date": "2026-11-01", "moodScore": 3},
      {"date": "2026-11-02", "moodScore": null}
    ]
  },
  "activity": {"conversations": 2, "messages": 5, "activeDays": 2}
}
```

The service calculates numeric statistics from stored activity. The separate `narrative` JSONB column stores validated optional reflection sections. [Monthly reporting](monthly-reports.md)

## Report retries and idempotency

The unique cadence and period key gives concurrent requests one row per user and report period. The worker claims an eligible row atomically by setting its status, start time, and a processing token. Finalization and failure updates match the active token. The service enforces retry limits and rechecks consent and source freshness before dispatch and publication. The status-and-time indexes support queries for due retries and abandoned claims.

## Supabase

Local development and Testcontainers use PostgreSQL 17. Production uses the existing private `mindreflect` schema in Supabase with separate migration and runtime credentials supplied through backend environment variables. The direct endpoint or session pooler must use certificate and hostname verification. Keep the Data API disabled and grant runtime access only to the objects the backend uses. Keep Flyway history and DDL access with the migration role. [Deployment plan](deployment.md) · [Supabase connection options](https://supabase.com/docs/guides/database/connecting-to-postgres) · [Supabase Data API controls](https://supabase.com/docs/guides/api/securing-your-api)
