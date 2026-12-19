# Weekly wellness reports

The dashboard offers the most recently completed weekly reflection without exposing its contents. A signed-in user can create a report from **Weekly reflections**, revisit earlier reports in history, and answer **Was this reflection helpful?** Feedback can be changed and uses predefined reasons. Weekly reporting uses the existing Spring Boot application, Groq client, and PostgreSQL database.

## Reporting dates and coverage

A week begins on Monday and ends on Sunday in the account's saved IANA timezone. Timestamp queries use Monday midnight through the next Monday midnight, with an inclusive lower bound and exclusive upper bound. Daylight-saving weeks can have 167 or 169 hours. The dashboard uses the last completed local week. An explicit API request can select any of the eight most recently completed weeks. The period and timezone are stored on first creation. Reopening or regenerating that row uses the stored timezone after preferences change.

Check-ins recorded for the dates in the period and consented user-authored conversation activity are eligible inputs. At least one such entry is required. An empty period returns an availability state and creates neither a report row nor a provider request. Mood-only reports provide recorded statistics. Conversation-only reports retain missing mood days. The app includes conversation activity when all AI-related report permissions are current. Report and notification schedule preferences apply to future scheduling rather than these on-demand requests.

The quantitative snapshot is calculated by Java and PostgreSQL.

| Metric | Definition |
| --- | --- |
| Mood check-ins | Number of recorded mood dates in the week. |
| Average mood | Mean of recorded mood scores rounded half up to one decimal place through the shared mood summary service. |
| Daily trend, distribution, extrema | Seven dated slots, all five distribution counts, and highest and lowest recorded scores. Missing scores and empty extrema are null. |
| Conversation activity | Distinct conversations with an owned user-authored message in the period and count of those messages. |
| Active days | Union of local check-in dates and eligible message dates. Multiple activities on one local date count once. |
| Available insights | Current, completed, supported insights with all analyzed user messages confined to the target week. |
| Conversations without insight coverage | Eligible conversation activity count minus available period-scoped insights. |
| Theme frequency | Distinct included conversations sharing the normalized theme. The UI calls a theme recurring at two or more conversations. |
| Previous-week comparison | Uses the preceding Monday–Sunday with the same timezone and permission rules. The displayed average difference subtracts one displayed mean from the other when both weeks have at least three check-ins. |

Inactivity has no wellness interpretation. The dashboard and reports reuse the same mood scale and chart gaps. [Recharts handling of missing dates](https://recharts.github.io/en-US/examples/LineChartConnectNulls/)

## Attribution and narrative

Revision-level insights can combine several weeks. This feature uses a deliberately conservative rule. The insight must be current, marked complete, and have no older user-authored message before the reporting boundary. If the conversation spans periods or its analysis omitted input, its qualitative observations are excluded. Its eligible message activity can still count. The app reads at most 40 qualifying insights for excerpts of their validated structured fields, aggregates duplicate themes, and displays up to four results per category. It does not reanalyze historical conversations.

The narrative worker sends a bounded set of aggregated, period-scoped insight labels with short anonymous references to Groq JSON object mode. It excludes transcribed messages, exact quotes, account identifiers, mood notes, and deterministic statistics. The separate `weekly-reflection-v1` system prompt requests an overview, reflections, up to three optional suggestions, and an optional question. The response validator enforces exact keys, types, schema version, length and quantity bounds, valid references, and heuristic safety rules. Valid references support traceability and do not prove semantic accuracy. Report text is an AI-generated wellness reflection. [Groq structured output documentation](https://console.groq.com/docs/structured-outputs)

An unavailable or invalid provider response yields a partial report with the validated statistics and safe status. An explicit retry is available after a short delay or a two-minute cooldown after provider throttling. There are at most three attempts per source snapshot and no automatic provider retries. The application reuses `GROQ_API_KEY`, `GROQ_MODEL`, and existing network timeouts. A report with no scoped narrative inputs never calls Groq.

## Persistence, access, and invalidation

Flyway V3 extends `reports` in the existing 11-table schema. The unique user/type/week constraint gives each period one report row. An account-row lock serializes generation claims, and a database token identifies the worker lease. A local executor admits one active and one waiting report job, with up to four new requests per account per UTC minute per instance. The provider call runs outside database transactions. Before dispatch and before the final write, services recheck consent, source fingerprints, and the lease. Interrupted leases become retryable after expiry if attempts remain.

Snapshots persist bounded aggregate data, provenance, generation state, schema and prompt versions, and validated narrative sections. A report can be PROCESSING, COMPLETED, PARTIAL, FAILED, or STALE. Availability can also be NOT_GENERATED, INSUFFICIENT_DATA, or CONSENT_REQUIRED without creating a row. GET requests do not regenerate reports.

Mood score changes, relevant user-message changes, conversation deletion, and changes to a contributing insight trigger invalidation. The source snapshot and narrative are scrubbed in that transaction, while the existing weekly report ID and period remain for explicit regeneration. Mood note-only edits leave reports unchanged because notes are excluded from reporting. A newly appended message can invalidate earlier weeks if it makes one of their contributing insights stale. Feedback is reset when unchanged report identity is reused after a source invalidation. The policy trades some historical availability for conservative privacy protection.

Current privacy acknowledgement is required for access. Qualitative conversation use requires AI processing, conversation analysis, and report generation permission. Withdrawing any of those grants invokes the existing report deletion and feedback cascade. Mood-only generation remains available afterward with current privacy acknowledgement. Account deletion cascades to reports and feedback. Provider requests already sent cannot be recalled. [Privacy and consent](privacy-and-consent.md) · [Weekly endpoints](api-contracts.md#weekly-reports)

## Product analytics

Events use local structured logs with an event name and outcome only. Report rows store the first open, first explicit interaction with the data-coverage disclosure, and first return at least 30 minutes after opening. The report ID and owner are used to deduplicate within PostgreSQL and stay out of event logs. An open represents viewing an available detail page. Engagement represents an explicit interaction. Feedback stores one helpful or not-helpful response with an optional reason per report. Updating it replaces the prior response.

Events are `weekly_report_generation_requested`, `weekly_report_generation_completed`, `weekly_report_generation_failed`, `weekly_report_opened`, `weekly_report_engaged`, `weekly_report_returned_to`, and `weekly_report_feedback_submitted`. Generation completion distinguishes personalized and partial outcomes. The dashboard entry does not emit an impression event.

Future admin aggregation can group by the account's stored report week. Availability is unique users with usable reports divided by eligible users. Open rate uses unique report owners who opened an available report over unique owners with available reports. Engagement rate uses unique engaged readers over unique readers. Helpfulness uses the current helpful votes over all current valid votes. Consecutive readership uses owners who opened both consecutive reports over previous readers who had a report available the following week. Reliability uses accepted attempts as the denominator and separates personalized, partial, and failed outcomes. Undefined ratios should be presented as unavailable if the denominator is zero. Historical eligibility would need cohort snapshots to reproduce past consent and data coverage. These events describe product use and feedback.

Monthly reporting shares the report lifecycle, mood summary service, and queue. It uses calendar-month aggregation, a monthly workspace and prompt, and separately named analytics events. [Monthly reporting](monthly-reports.md)
