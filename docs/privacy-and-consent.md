# Prototype privacy notice and consent design

**Version 1.0. This notice is for the prototype and requires review before public onboarding.** MindReflect AI provides a space for wellness reflection. Use qualified professionals for diagnosis or treatment and local emergency services for urgent help. The app makes no claim of medical benefit or regulatory compliance.

## Information and purpose

| Information | Purpose |
| --- | --- |
| Name, email, password hash, session records | Create and protect the account. |
| Timezone and report and notification preferences | Respect local time, report frequency, and notification choices as those features become available. |
| Versioned consent events | Record acknowledgement and optional processing choices. |
| Optional product activity dates and categorical actions | Measure aggregate use and retention for participants who opt in. |
| Conversations | Give users a record of their reflections and, when separately authorized in later features, help generate insights and reports. |
| Self-reported mood scores, local dates, and optional notes | Show users their own check-in history and deterministic mood statistics. |

Chat sends the current user message and a bounded selection of earlier messages from that same conversation to Groq only with current privacy acknowledgement and AI processing consent. An explicit analysis request also needs conversation analysis consent and sends a bounded selection of user-authored messages to Groq. The backend redacts recognizable credentials and contact details before dispatch. Avoid entering identifying or confidential details. AI-generated reports have a separate permission and are planned for a later milestone. Groq contractual use, retention, and deletion terms remain open production requirements. [AI safety](ai-safety.md) · [Conversation analysis](conversation-analysis.md)

Daily check-ins use self-reported data and stay within Spring Boot and PostgreSQL. Mood notes appear only in the owner's check-in and history responses. Analytics use dates and scores. Owners can read and delete existing entries after withdrawing optional AI consent. [Mood tracking](mood-tracking.md)

## Versioning and processing checks

The current version is set by `ConsentService.POLICY_VERSION`. Update the frontend notice and documentation alongside a material policy change. A grant must explicitly name the current version. A withdrawal can name an older version and takes effect through the latest event. Missing, withdrawn, or outdated grants are ineffective. The privacy acknowledgement is presented separately from the optional permissions.

The service serializes preference changes, consent events, and account deletion using the same PostgreSQL user-row lock. Events are append-only. The latest event is selected per type by timestamp descending and UUID ascending. While holding the lock, each new event gets a timestamp at least one microsecond later than the previous newest event for that user. Identical consecutive type, version, and decision submissions keep the existing event.

These authorization checks apply to feature entry points.

| Feature | Required current acknowledgement and permissions |
| --- | --- |
| External AI chat | Privacy acknowledgement and AI processing |
| Save or update manual mood | Privacy acknowledgement |
| Conversation insight extraction | Privacy acknowledgement, AI processing, and conversation analysis |
| On-demand mood-only weekly statistics | Privacy acknowledgement |
| AI-generated weekly and monthly reports | Privacy acknowledgement, AI processing, conversation analysis, and report generation |
| Scheduled reports | All AI-generated report requirements and the corresponding weekly or monthly preference |
| In-app report reminders | Current privacy acknowledgement, the cadence and channel preferences, and eligible report activity |
| Email report reminders | The same report eligibility, explicit email opt-in, verified address, and configured email delivery |

Account holders can request an address verification email in Settings. The database stores one temporary digest and the intended address. Link confirmation proves receipt at that address and leaves reminder choices under the account holder's control. Email verification links are excluded from analytics. Token expiry, an address change, or account deletion removes or invalidates the record. [Verification and provider handling](email-verification.md)

The backend exposes `ConsentService` checks and `PreferencesService.allowsOptionalNotifications`. Future workers must recheck before work starts, immediately before every external AI request, and before publishing or persisting results. For persistence, acquire the same user-row lock and check consent in the write transaction. Discard results when permission is no longer valid. Design pending job cancellation and in-flight external calls in their feature milestones.

Weekly and monthly narrative generation send a bounded selection of period-attributed structured conversation insights to Groq. The application computes mood statistics and comparisons and keeps them separate from the provider request. Source mutations invalidate derived snapshots and clear report content. Feedback offers fixed reasons and stays in the application database. [Weekly reporting](weekly-reports.md) · [Monthly reporting](monthly-reports.md)

## Withdrawal and account deletion

- Withdrawing AI processing or conversation analysis removes the user's derived chat insights and reports. Withdrawing report generation removes the user's reports and keeps chat insights. Withdrawing the privacy acknowledgement through the API also removes derived insights and reports and requires onboarding again.
- Report deletion cascades to its linked notifications and feedback. The withdrawal transaction includes cleanup and the new history event. Original conversations, messages, and self-reported moods remain unchanged by withdrawal.

The report notification scheduler uses generic availability copy. Mood-only reminders are eligible with current privacy acknowledgement. The notification center rechecks source availability before exposing items, and privacy withdrawal deletes managed reminders and their pending delivery state. Email opt-out stops queued retries. External email requests already transmitted to a provider may finish. Email contains an authenticated destination and a link to settings. [Notification rules and analytics](notifications-and-delivery.md)

Product measurement is off by default. It requires current privacy acknowledgement and an independent Settings opt-in. A database-only pseudonymous subject links UTC day and feature counters and observed report stages. It is purpose-limited and is treated as potentially personal data. Turning measurement off or withdrawing privacy acknowledgement clears linked measurement records. Account deletion cascades to them. A bounded worker prunes the linked measurements after the 180-day retention target. Anonymous provider reliability and notification outcome counts remain operational records. [Product analytics architecture](product-analytics.md)

Administrators access a minimal account projection and aggregate product metrics through separate endpoints. Small participant results are suppressed. Administrative account actions use controlled reason categories and an audit trail. Deleting an account clears its audit actor and target identifiers through the existing database relationships. [Admin workspace privacy](admin-dashboard.md#account-access-and-safety)
- Account deletion requires an authenticated user, current password verification, and exact `DELETE` confirmation. It removes the account and associated records in the active database. It clears the refresh cookie and prevents prior refresh and access tokens from authenticating. The single-instance password re-verification limit bounds attempts.
- The runtime database role can read and insert consent events. Foreign keys cascade account deletion without granting direct update or delete privileges on that table. [PostgreSQL foreign keys](https://www.postgresql.org/docs/17/ddl-constraints.html)

Withdrawal cannot recall data already processed by a provider. Live deletion and backup expiration are separate. Backup retention, restore handling, external AI retention, and privacy notice review remain requirements before public onboarding. The product does not guarantee deletion from copies outside the active database.
