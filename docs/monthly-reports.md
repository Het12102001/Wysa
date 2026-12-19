# Monthly wellness reports

Open **Monthly reflection** from the dashboard to select one of the last 12 completed calendar months. The most recently completed month is selected by default. The monthly workspace contains saved history, statistical coverage, an optional reflection, and editable structured feedback. Existing reports remain in history beyond the selection window. On-demand reports require current privacy acknowledgement and at least one eligible check-in or user-authored conversation message.

## Calendar and statistics

The month starts on day one and ends on its last calendar day in the account's saved IANA timezone. Timestamp queries use the inclusive local midnight on day one and the exclusive local midnight on day one of the next month. These instants account for daylight-saving changes and leap years. A saved report retains the timezone it used at creation. The adjacent previous month uses the same timezone and the same permission rules.

| Metric | Definition |
| --- | --- |
| Mood coverage | Check-in dates divided by all dates in the month, displayed as a percentage. One trend slot per date. Missing mood values leave chart gaps and are listed in a text alternative. |
| Mood distribution and summary | Counts at scores 1 through 5, mean of recorded scores, highest and lowest values with all matching dates, and all tied most-frequent moods. Empty means and extrema are unavailable. |
| Conversation activity | Distinct conversations with an eligible owned user message, and number of eligible user messages. |
| Active days | Unique local dates with a check-in or an eligible user message. |
| Weekly breakdown | Local Monday–Sunday segments clipped at the month's boundaries, including partial first or last weeks. Each segment counts its check-ins, mean recorded mood, active days, and distinct conversations. A conversation can appear in several segments. |
| Previous-month activity | Raw counts are shown with check-in and active-day percentages normalized by the number of days in each month, and conversations normalized per seven calendar days. |
| Previous-month mood | Show the difference between displayed means only when each month has at least seven check-ins. |
| Previous-month themes | Both months need at least two eligible insights and complete coverage of the qualifying rows within the query cap. Show up to six changes in distinct conversation counts where a theme recurred in at least one month. |

Means and rates round half up to one decimal place. A conversation-only month leaves mood values unavailable. Missing data indicates coverage. [Mood tracking](mood-tracking.md)

## Evidence and AI contract

With all AI-related report consents, the backend uses current, completed conversation insights with complete analyzed input confined to the selected month. A conversation with a user message outside the month can contribute in-month activity while its insight is excluded. The backend reads up to 80 qualifying insights per month. It deduplicates normalized themes per conversation. Two or more distinct supporting conversations are required for a recurring theme. Other observations retain their individual coverage. The prior month influences deterministic comparison only.

The existing Groq client sends `monthly-reflection-v1` and a bounded set of eligible structured labels with anonymous references using JSON object mode. Only current-month labels are sent. The request excludes raw messages, mood data, exact dates, account data, and source IDs. The model returns schema version 1 with a referenced overview, referenced reflections, zero or two to three optional referenced suggestions, and an optional referenced question. The backend validates exact keys, types, length and count limits, reference membership, recurrence support, and heuristic safety rules before persistence. Boundaries and deterministic statistics are calculated in Java and PostgreSQL. [Groq structured output documentation](https://console.groq.com/docs/structured-outputs)

## Lifecycle and privacy

Monthly and weekly reports share Spring Data JPA repositories, the existing report and feedback tables, a bounded job worker, and a claim transaction that locks the account row. A unique account/cadence/period constraint prevents duplicate rows. A lease token fences async completion. The worker checks consent, source fingerprints, and the active lease before dispatch and before persistence. A month without data creates no report. A month without scoped narrative input reaches a statistics-only partial state and makes no provider request. A provider or validation failure leaves a readable partial report and a safe retry state. A source snapshot permits three attempts including the initial one. Explicit retries respect cooldown and queue limits.

V4 extends V3's snapshot and invalidation machinery to both cadences. Invalidation covers relevant changes in the current month or comparison month, including edits or deletions of contributing source data. It scrubs the snapshot and narrative within the source transaction. An owner can explicitly regenerate the stale row using its retained identity. Mood note-only edits preserve the snapshot. Revoking AI processing, conversation analysis, or report generation deletes affected report data via the existing consent workflow. Current privacy acknowledgement still permits new mood-only reports. Feedback is keyed to the owner's report and removed by the report deletion cascade. The frontend uses the authenticated Spring Boot API. [Privacy and consent](privacy-and-consent.md) · [API contracts](api-contracts.md#monthly-reports) · [Database schema](database-schema.md)

## Product decisions and limits

New monthly reports use completed calendar months, compare seven-check-in minimums, summarize clipped weekly segments, and use a monthly reflection prompt. Weekly reports use a Monday–Sunday period, a three-check-in comparison threshold, and the weekly prompt. Both reports expose coverage, present the narrative as reflection, and preserve statistics when narrative generation is unavailable. The dashboard shows the period and availability. Sensitive report content is rendered in the authenticated detail view.

The generation window is 12 completed months. Long-running or cross-month conversations can reduce qualitative coverage. Capped evidence can suppress the theme comparison. Validated narratives can still miss context or misstate the evidence. Both report types share the per-instance queue. The production Supabase migration and Groq narrative quality need validation in their respective environments. [Weekly reporting](weekly-reports.md)

## Product analytics

Monthly signals use the `monthly_report_` prefix and structured log fields for event and outcome. Events cover `availability`, `generation_requested`, `generation_completed`, `generation_failed`, `opened`, `returned_to`, `comparison_viewed`, `engaged`, `feedback_submitted`, and `feedback_updated`. Report timestamps deduplicate first opens, first comparison and coverage interactions, and a first return at least 30 minutes after opening. The database keeps one current helpfulness vote per report. Event logs omit source details, mood values, narratives, identifiers, and feedback values. Availability is measured per request.

| Metric | Numerator and denominator |
| --- | --- |
| Adoption | Eligible users who generate a report divided by eligible users for that month. |
| Opening | Unique readers divided by owners of usable reports. |
| Repeat readership | Readers who return divided by readers. |
| Comparison and engagement | Readers who open the comparison or interact with coverage divided by readers. Compute each rate separately. |
| Helpfulness | Current helpful votes divided by current valid votes. |
| Consecutive readership | Owners who open both months divided by preceding-month readers with a usable report in the following month. |
| Reliability | Personalized, statistics-only, and provider-partial completions divided by accepted attempts. Track claimed attempts that end in stale or persistence failure separately. Queue rejection is counted separately because no attempt was accepted. |

Use unavailable for a zero denominator. Reproducing historical adoption requires cohort eligibility snapshots. These measures describe product use and feedback. [Weekly analytics](weekly-reports.md#product-analytics)
