# Prototype privacy notice and consent design

**Version 1.0. This notice is for the prototype and requires review before public onboarding.** MindReflect AI provides a space for wellness reflection. Use qualified professionals for diagnosis or treatment and local emergency services for urgent help. The app makes no claim of medical benefit or regulatory compliance.

## Information and purpose

| Information | Purpose |
| --- | --- |
| Name, email, password hash, session records | Create and protect the account. |
| Timezone and report and notification preferences | Respect local time, report frequency, and notification choices as those features become available. |
| Versioned consent events | Record acknowledgement and optional processing choices. |
| Conversations and self-reported moods when those features are available | Give users a record of their reflections and, when separately authorized, help generate insights and reports. |

Future AI features may send relevant content to an external AI provider when the necessary permissions are current. Conversation analysis and AI-generated reports have their own controls. Provider choice, contractual use, retention, and deletion terms remain open production requirements. No data is sent to an AI provider by the preferences, consent, or deletion flows.

## Versioning and processing checks

The current version is set by `ConsentService.POLICY_VERSION`. Update the frontend notice and documentation alongside a material policy change. A grant must explicitly name the current version. A withdrawal can name an older version and takes effect through the latest event. Missing, withdrawn, or outdated grants are ineffective. The privacy acknowledgement is presented separately from the optional permissions.

The service serializes preference changes, consent events, and account deletion using the same PostgreSQL user-row lock. Events are append-only. The latest event is selected per type by timestamp descending and UUID ascending. While holding the lock, each new event gets a timestamp at least one microsecond later than the previous newest event for that user. Identical consecutive type, version, and decision submissions keep the existing event.

Future features must use these checks:

| Feature | Required current acknowledgement and permissions |
| --- | --- |
| External AI chat | Privacy acknowledgement and AI processing |
| Conversation insight extraction | Privacy acknowledgement, AI processing, and conversation analysis |
| AI-generated reports | Privacy acknowledgement, AI processing, conversation analysis, and report generation |
| Scheduled reports | All AI-generated report requirements and the corresponding weekly or monthly preference |
| Optional notifications | The notification preference and any checks required by the originating feature |

The backend exposes `ConsentService` checks and `PreferencesService.allowsOptionalNotifications`. Future workers must recheck before work starts, immediately before every external AI request, and before publishing or persisting results. For persistence, acquire the same user-row lock and check consent in the write transaction. Discard results when permission is no longer valid. Design pending job cancellation and in-flight external calls in their feature milestones.

## Withdrawal and account deletion

- Withdrawing AI processing or conversation analysis removes the user's derived chat insights and reports. Withdrawing report generation removes the user's reports and keeps chat insights. Withdrawing the privacy acknowledgement through the API also removes derived insights and reports and requires onboarding again.
- Report deletion cascades to its linked notifications and feedback. The withdrawal transaction includes cleanup and the new history event. Original conversations, messages, and self-reported moods remain unchanged by withdrawal.
- Account deletion requires an authenticated user, current password verification, and exact `DELETE` confirmation. It removes the account and associated records in the active database. It clears the refresh cookie and prevents prior refresh and access tokens from authenticating. The single-instance password re-verification limit bounds attempts.
- The runtime database role can read and insert consent events. Foreign keys cascade account deletion without granting direct update or delete privileges on that table. [PostgreSQL foreign keys](https://www.postgresql.org/docs/17/ddl-constraints.html)

Withdrawal cannot recall data already processed by a provider. Live deletion and backup expiration are separate. Backup retention, restore handling, external AI retention, and privacy notice review remain requirements before public onboarding. The product does not guarantee deletion from copies outside the active database.
