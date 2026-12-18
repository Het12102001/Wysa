# Mood tracking

A check-in records how the user describes their own mood. The tracker is a space for personal reflection. A clinician can provide a medical assessment when needed.

| Score | Label | Display |
| --- | --- | --- |
| 1 | VERY_LOW | Very low |
| 2 | LOW | Low |
| 3 | NEUTRAL | Neutral |
| 4 | GOOD | Good |
| 5 | VERY_GOOD | Very good |

## Daily lifecycle

The backend uses the authenticated account's saved IANA timezone and an injectable clock to determine today's calendar date. The `entry_date` column maps to `LocalDate`. PostgreSQL maintains `created_at` and `updated_at` as instants. A timezone change applies immediately to subsequent reads and writes for today. Existing entries keep their original calendar dates. Moving across the international date line can make a previously recorded date appear ahead of today. That entry remains visible in its calendar month and is excluded from elapsed-day statistics until its date becomes eligible again.

`PUT /api/v1/moods/today` requires current privacy acknowledgement. The transaction acquires the PostgreSQL account row lock shared with preferences, consent changes, and account deletion. It reads the timezone and checks the acknowledgement under that lock, then inserts or updates the matching owned row through JPA. PostgreSQL enforces unique `(user_id, entry_date)` as a second invariant. The same row ID and creation timestamp survive updates. The backend derives the label from the submitted score. PUT replaces both fields, with empty, blank, omitted, or null notes clearing the previous note.

The owner can read and delete entries regardless of optional AI permissions. Owners can write for today and explore earlier dates using history and the monthly calendar. Deletion immediately affects future reads and summaries. Account deletion cascades through the existing foreign key.

## Statistics

History accepts inclusive ISO dates and uses deterministic date-descending pages with UUID as the secondary key. The recent view shows the latest 30 local dates. The calendar loads each selected month independently.

Summaries accept inclusive periods of up to 366 calendar days, with seven days as the default. The 30-day trend uses an explicit start and end date. `totalDays` counts every requested date. `eligibleDays` counts requested dates through today. Today's date is eligible as soon as that local day begins. `missingDays` subtracts recorded days from eligible days. An entirely future summary is rejected. The chronological trend returns null on missing or future dates. The chart leaves gaps and keeps the score axis at 1–5. [Recharts handling of missing values](https://recharts.github.io/en-US/examples/LineChartConnectNulls/)

Only eligible recorded entries contribute to the mean, extrema and distribution. The mean rounds half up to one decimal place. Empty periods return null mean, highest and lowest scores. The distribution includes all five categories, with counts of zero where applicable. Notes are excluded from summary queries and responses. Averages and distributions describe self-reported entries for the selected period. The display avoids making claims about improvement or clinical outcomes.

## Privacy and future integration

Mood scores and notes stay in Spring Boot and PostgreSQL. The API keeps notes out of URLs, errors, logs, and summary payloads. The existing authenticated owner is required even for users with the administrator role. Local and production database providers follow the existing deployment plan. [Privacy and consent](privacy-and-consent.md) · [Deployment plan](deployment.md)

Internally authorized report features can call `MoodSummaryService.summarize(userId, start, end)` with explicit date boundaries. Future reports should distinguish self-reported mood data from AI-inferred conversation insights. Report workers must account for deletions before publishing and define what happens to already published reports whose source entries no longer exist.

The mutation limiter admits up to 20 PUT or DELETE attempts per account per UTC minute with a maximum of 10,000 active keys. Counters are instance-local and reset on restart. A deployment spanning multiple replicas would need coordinated limits. Historical entry dates stay fixed and the check-in form writes the server's current local day. [API examples](api-contracts.md#mood-check-ins)
