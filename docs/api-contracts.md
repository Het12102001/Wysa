# REST API contracts

| State | Surface | Contract |
| --- | --- | --- |
| Implemented | `GET /actuator/health` | Public health status, HTTP 200 and `{"status":"UP"}` while healthy. The endpoint responds with HTTP 503 and `{"status":"DOWN"}` when Spring reports the application or database as down. |
| Implemented | `POST /api/v1/auth/register` | Public registration. Returns the same HTTP 201 receipt for a new or already registered address. |
| Implemented | `POST /api/v1/auth/login` | Returns an access token and sets the refresh cookie. |
| Implemented | `POST /api/v1/auth/refresh` | Rotates the refresh cookie and returns a new access token. |
| Implemented | `POST /api/v1/auth/logout` | Revokes access and refresh tokens for the current session family, clears the cookie, and returns HTTP 204. |
| Implemented | `GET, POST /api/v1/users/me/email-verification` | Reads the signed-in account's verification status or requests a verification email. |
| Implemented | `POST /api/v1/auth/verify-email` | Consumes an unexpired link token and verifies the bound account address. |
| Implemented | `GET /api/v1/users/me` | Returns the active account represented by the bearer JWT. |
| Implemented | `GET /api/v1/users/me/preferences` | Reads the authenticated account's preferences. |
| Implemented | `PUT /api/v1/users/me/preferences` | Validates and replaces the four preference values. |
| Implemented | `GET /api/v1/users/me/consents` | Returns current-policy consent status. |
| Implemented | `POST /api/v1/users/me/consents` | Records a consent decision and returns updated status. |
| Implemented | `DELETE /api/v1/users/me` | Verifies the current password and confirmation, deletes the account, and clears the refresh cookie. |
| Implemented | `POST /api/v1/conversations` | Create a conversation. |
| Implemented | `GET /api/v1/conversations` | List the authenticated user's conversations. |
| Implemented | `GET, PATCH, DELETE /api/v1/conversations/{conversationId}` | Read, rename, archive, restore, or delete. |
| Implemented | `GET, POST /api/v1/conversations/{conversationId}/messages` | Read older messages or send a new message. |
| Implemented | `GET, POST /api/v1/conversations/{conversationId}/analysis` | Read the current insight or request analysis of the current user-message revision. |
| Implemented | `GET, PUT /api/v1/moods/today` | Read or replace today's mood check-in in the saved timezone. |
| Implemented | `GET /api/v1/moods`, `GET /api/v1/moods/summary` | Read owned history or aggregated statistics for a date range. |
| Implemented | `DELETE /api/v1/moods/{id}` | Remove one owned check-in. |
| Implemented | `GET, POST, PUT /api/v1/reports/weekly/…` | On-demand weekly availability, reports, retry, feedback, and engagement. |

The milestone that implements each boundary will confirm the business routes, payloads and authorization rules. A request that fails before reaching a healthy application is surfaced as unavailable in the landing page.

## Register an account

Send `POST /api/v1/auth/register` with `Content-Type: application/json`, `X-MindReflect-CSRF: 1`, and a trusted `Origin`.

```json
{
  "name": "Test User",
  "email": "test@example.com",
  "password": "Example@123"
}
```

HTTP 201 Created returns a generic receipt. The matching response for an existing address leaves that account intact.

```json
{
  "message": "Registration request received."
}
```

| Field | Rules |
| --- | --- |
| `name` | Required, 2 to 100 characters after stripping surrounding whitespace. |
| `email` | Required, valid email format, maximum 255 characters. The server strips surrounding whitespace and lowercases with `Locale.ROOT`. PostgreSQL enforces case-insensitive uniqueness. |
| `password` | Required, at least 8 characters and at most 72 UTF-8 bytes. It must contain an uppercase letter, a lowercase letter, a digit, and a punctuation character or symbol. The server preserves it as entered. |

The request accepts only these three fields. The browser validates password confirmation before submitting. The service assigns the active `USER` account and stores the BCrypt hash with cost 12. The user and the database-default preferences are written in one transaction. Preferences do not grant consent. The confirmation links to sign-in.

### Errors

```json
{
  "status": 400,
  "code": "VALIDATION_ERROR",
  "message": "Please correct the highlighted fields.",
  "fieldErrors": {
    "email": "Enter a valid email address."
  }
}
```

| Status | Code | Meaning |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | Required or invalid fields. `fieldErrors` identifies fields to fix. |
| 400 | `INVALID_JSON` | Malformed, missing, or unexpected JSON input. |
| 500 | `SERVER_ERROR` | Generic message for an unexpected failure. |
| 403 | `ACCESS_DENIED` | The route or method is outside this milestone's public allowlist. |

Login and registration apply configurable source and normalized-account limits. Successful login returns the account ID and profile.

## Email verification

Use a bearer token with `GET /api/v1/users/me/email-verification`. The response is `200 {"verified":false,"available":true}` for an unverified account with a configured provider. The same route accepts a JSON `POST {}` and returns `202` after the provider accepts the message. A signed-in account with an already verified address also receives `202` when email is configured. The public confirmation endpoint accepts JSON `{"token":"<token from the email fragment>"}` with the trusted Origin and CSRF header. It returns `204` on success and a generic `400` for invalid, expired, or consumed links. The service returns `429` with `Retry-After` for rate limits and `503` if email is unavailable or acceptance cannot be confirmed. Verification responses use `Cache-Control: no-store`. [Lifecycle and configuration](email-verification.md)

Requests with API bodies over 64 KiB receive `413`. The response includes an application-generated `X-Request-ID` for correlation.

## Login and session lifecycle

All auth POSTs require a trusted exact `Origin`, `X-MindReflect-CSRF: 1`, and `Content-Type: application/json`. From the browser, use credentials for login, refresh, and logout so cookies can be sent and accepted. A command-line client must send the trusted origin header explicitly.

### Login

`POST /api/v1/auth/login` expects two strings. Email uses the registration normalization rules. Password verification preserves whitespace and accepts up to 72 UTF-8 bytes.

```json
{"email":"test@example.com","password":"Example@123"}
```

HTTP 200 returns the following shape with `Cache-Control: no-store`. The refresh credential is only in a host-only `Set-Cookie` header.

```json
{
  "accessToken": "<signed JWT>",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "user": {"id":"c60270c0-174a-4d5c-b870-fd46aadc48e1","name":"Test User","email":"test@example.com","role":"USER"}
}
```

### Refresh and logout

Send an empty JSON object to `POST /api/v1/auth/refresh` or `POST /api/v1/auth/logout`. The server reads the refresh token only from the `mindreflect_refresh` cookie. Refresh returns the login response shape with a new access token and updated cookie. Reusing a rotated token revokes its family, clears the cookie, and returns 401. Logout is idempotent and sends 204 with a matching cookie deletion header even if the cookie is missing, expired, or revoked.

### Current user

Send `GET /api/v1/users/me` with `Authorization: Bearer <access-token>`. HTTP 200 includes the current account identity and creation time.

```json
{"id":"c60270c0-174a-4d5c-b870-fd46aadc48e1","name":"Test User","email":"test@example.com","role":"USER","createdAt":"2026-12-18T10:00:00Z"}
```

| Status | Code | Meaning |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR`, `INVALID_JSON` | Invalid login request. |
| 401 | `INVALID_CREDENTIALS` | Same response for unknown email, wrong password, and inactive account. |
| 401 | `INVALID_SESSION`, `AUTHENTICATION_REQUIRED` | Invalid refresh session or missing/invalid access token. |
| 403 | `CSRF_REJECTED`, `ACCESS_DENIED` | A protection check or route restriction rejected the request. Cross-origin requests can be rejected by CORS before an application error is returned. |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Auth POSTs accept JSON. |
| 429 | `RATE_LIMITED` | Login or registration exceeded its source or account limit. See `Retry-After`. |
| 500 | `SERVER_ERROR` | Unexpected failure with a generic message. |

## Preferences, consent, and account deletion

All routes derive the account from `Authorization: Bearer <access-token>`. Request bodies for mutations use `Content-Type: application/json`. The account deletion request also requires a trusted `Origin`, `X-MindReflect-CSRF: 1`, and browser credentials for cookie clearing.

### Preferences

`GET /api/v1/users/me/preferences` returns HTTP 200. Send the same four fields to `PUT /api/v1/users/me/preferences` and receive HTTP 200 with the saved values.

```json
{"timezone":"Asia/Kolkata","weeklyReportEnabled":true,"monthlyReportEnabled":true,"notificationsEnabled":false}
```

Timezone uses the Java runtime's named IANA timezone IDs. A numeric offset, invalid identifier, or missing field returns 400. Preference flags are separate from consent. [Java timezone identifiers](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/time/ZoneId.html)

### Consent

`GET /api/v1/users/me/consents` returns the current policy version and status for all four types. For example, an account with only the privacy notice acknowledged returns:

```json
{
  "policyVersion": "1.0",
  "consents": {
    "PRIVACY_POLICY": {"granted": true, "currentVersionAccepted": true},
    "AI_PROCESSING": {"granted": false, "currentVersionAccepted": false},
    "CONVERSATION_ANALYSIS": {"granted": false, "currentVersionAccepted": false},
    "REPORT_GENERATION": {"granted": false, "currentVersionAccepted": false}
  }
}
```

To record a decision, `POST /api/v1/users/me/consents` returns the same response shape with HTTP 200.

```json
{"consentType":"AI_PROCESSING","granted":true,"policyVersion":"1.0"}
```

Current-version grants are reflected in both fields. Missing, withdrawn, and outdated grants have both fields false. To withdraw, send `granted: false`. An older valid policy version is accepted for withdrawal. Malformed fields or an outdated grant return 400. [Consent rules and cleanup](privacy-and-consent.md)

### Account deletion

`DELETE /api/v1/users/me` accepts the following request.

```json
{"password":"Example@123","confirmation":"DELETE"}
```

HTTP 204 clears the refresh cookie. An incorrect confirmation returns 400, an incorrect password returns 403 with `INCORRECT_PASSWORD`, an exceeded attempt limit returns 429 with `Retry-After`, and invalid authentication returns 401. A failed database deletion rolls back and returns a generic 500.

## Conversations and messages

All requests require a bearer JWT. Conversation lookups use the authenticated account and return HTTP 404 for missing or foreign conversations, including for administrators.

- `POST /api/v1/conversations` accepts `{}` or `{"title":"Evening reflection"}` and returns HTTP 201 with `id`, `title`, `status`, `createdAt`, and `updatedAt`.
- `GET /api/v1/conversations?page=0&size=20&status=ACTIVE` returns `items`, `page`, `size`, `totalElements`, and `hasNext`. The maximum size is 50. The optional status filter accepts `ACTIVE` and `ARCHIVED`.
- `GET /api/v1/conversations/{conversationId}` returns conversation metadata. `PATCH` accepts either title or status, for example `{"status":"ARCHIVED"}`. Use `ACTIVE` to restore it. `DELETE` returns 204 and removes its messages and associated chat insights.
- `GET /api/v1/conversations/{conversationId}/messages?size=30` returns `items` in chronological order and a nullable `nextCursor`. Pass it as `cursor` to load older messages. The maximum size is 100. Archived conversations remain readable.

Send `POST /api/v1/conversations/{conversationId}/messages` with a client-generated UUID in `Idempotency-Key`.

```json
{"content":"I want to reflect on my day."}
```

HTTP 201 returns the conversation ID and the two stored messages. The following IDs and reflection are synthetic.

```json
{
  "conversationId": "c60270c0-174a-4d5c-b870-fd46aadc48e1",
  "userMessage": {"id":"da4d322a-fadc-8dab-8318-388ec9cff099","sender":"USER","content":"I want to reflect on my day.","createdAt":"2026-12-18T10:00:00Z"},
  "assistantMessage": {"id":"da4d322a-fadc-8dab-8318-388ec9cff098","sender":"ASSISTANT","content":"What part of your day would you like to start with?","createdAt":"2026-12-18T10:00:00.000001Z"}
}
```

Messages must contain 1 to 4,000 characters. Current privacy acknowledgement and AI processing consent are needed to send. A retry uses the original key and text. The same completed key returns the saved pair without contacting the provider again.

| Status | Code or meaning |
| --- | --- |
| 400 | Invalid request, message, idempotency key, or pagination. |
| 401 | Authentication required. |
| 403 | `CONSENT_REQUIRED`. |
| 404 | `CONVERSATION_NOT_FOUND`. |
| 409 | Archived conversation, in-progress send, changed conversation, or conflicting reuse of a key. |
| 429 | Chat quota or provider throttling, with `Retry-After`. |
| 502 | `INVALID_AI_RESPONSE`. |
| 503 | `AI_SERVICE_UNAVAILABLE`. |
| 504 | `AI_SERVICE_TIMEOUT`. |

[Chatbot architecture and retry semantics](chatbot-architecture.md)

## Mood check-ins

These endpoints require a bearer JWT. The backend derives ownership and today's local date. `GET /api/v1/moods/today` returns HTTP 200 with `entryDate`, `timezone`, and `entry`. The entry is null before the first check-in.

Send `PUT /api/v1/moods/today` with current privacy acknowledgement.

```json
{"moodScore":4,"note":"I took a quiet break."}
```

Responses use HTTP 201 for creation and 200 for replacement. Both return the same shape as today's GET. The entry includes `id`, `moodScore`, `moodLabel`, `note`, `entryDate`, `createdAt`, and `updatedAt`. Omitted, null, and blank notes clear a previously saved note. The server accepts integer scores 1–5 and notes up to 1,000 Unicode code points.

- `GET /api/v1/moods?from=2026-12-01&to=2026-12-31&page=0&size=30` returns `items`, `page`, `size`, `totalElements`, and `hasNext`. Page size defaults to 30 with a maximum of 100.
- `GET /api/v1/moods/summary?from=2026-12-12&to=2026-12-18` returns the requested period, timezone, total and eligible days, recorded and missing days, average and extrema, all five distribution counts, and the chronological trend. Empty aggregates and absent daily scores are null.
- `DELETE /api/v1/moods/{id}` returns HTTP 204 for an owned entry and 404 for an unknown or foreign UUID. Summary queries reflect deletions immediately.

Date ranges are inclusive ISO calendar dates and span at most 366 days. History defaults to the latest 30 local dates and summary defaults to seven. Omitted end means today. Omitted start counts back from the end using the endpoint default. An entirely future summary returns 400. Missing or outdated privacy acknowledgement returns 403 with `PRIVACY_ACKNOWLEDGEMENT_REQUIRED` for writes. Mutation throttling returns HTTP 429 with `Retry-After`. [Mood tracking data and calculations](mood-tracking.md)

## Conversation analysis

Send a bearer JWT to `GET /api/v1/conversations/{conversationId}/analysis` to read the current state. `POST` to the same URL with an empty body to request analysis. A queued or active revision returns 202. A completed or ineligible revision returns 200. The endpoint returns 404 for missing or foreign conversations and 401 for unauthenticated requests.

An example successful status after completion follows.

```json
{
  "conversationId": "c60270c0-174a-4d5c-b870-fd46aadc48e1",
  "status": "COMPLETED",
  "reason": null,
  "inputComplete": true,
  "sourceAt": "2026-12-18T10:00:00Z",
  "analyzedAt": "2026-12-18T10:00:10Z",
  "model": "openai/gpt-oss-120b",
  "promptVersion": "wellness-analysis-v1",
  "insight": {
    "schemaVersion": 1,
    "emotionalSignals": [],
    "themes": ["Daily routines"],
    "positiveMoments": [],
    "challenges": [],
    "copingStrategies": ["Taking a short walk"],
    "goals": [],
    "summary": "The user described taking a short walk.",
    "evidenceQuality": "LIMITED"
  }
}
```

GET returns `READY` for an eligible revision and `SKIPPED` with `EMPTY_CONVERSATION`, `INSUFFICIENT_CONTENT`, or `CONSENT_REQUIRED` when analysis is unavailable. Missing permission on POST returns 403 with `ANALYSIS_CONSENT_REQUIRED`. Throttled or queued-at-capacity requests return 429 with `Retry-After`. Poll GET while processing. Recoverable provider or lease failures appear as `FAILED` with a safe reason. Only a completed current revision carries an insight. [Conversation analysis details](conversation-analysis.md)

## Weekly reports

All requests require a bearer JWT and report ownership. Private responses use `Cache-Control: no-store`. Current privacy acknowledgement is required for saved reports. Availability can return `CONSENT_REQUIRED` to explain the next action.

| Method and path | Result |
| --- | --- |
| `GET /api/v1/reports/weekly/availability` | Latest completed week and availability status, without report content. |
| `POST /api/v1/reports/weekly/generate` | Request the latest completed week with `{}`, or choose a Monday with `{"weekStart":"2026-12-14"}` within the latest eight completed weeks. |
| `GET /api/v1/reports/weekly?page=0&size=10` | Report metadata ordered from newest to oldest. Maximum page size is 30. |
| `GET /api/v1/reports/weekly/{id}` | Current status, period, permitted statistics, narrative and structured feedback. |
| `POST /api/v1/reports/weekly/{id}/retry` | Explicitly retry an allowed partial or failed report or regenerate a stale snapshot. |
| `PUT /api/v1/reports/weekly/{id}/feedback` | Upsert a vote such as `{"helpful":true,"reason":"RELEVANT"}`. The reason is optional. |
| `POST /api/v1/reports/weekly/{id}/events` | Return 204 for a valid `{"type":"OPENED"}` or `{"type":"ENGAGED"}` event on an available report. |

Queued generation returns 202. An existing or insufficient-data result returns 200. Empty periods have no report ID. Requests return 404 for missing or foreign reports, 403 for unacknowledged privacy, and 429 with `Retry-After` when retry cooldowns, throttling, or queue capacity apply. Feedback and engagement require a readable report. Stale reports return status metadata with their earlier content removed. [Weekly reporting rules](weekly-reports.md)

## Monthly reports

Monthly endpoints use the same JWT, ownership, `Cache-Control: no-store`, status codes, and retry rules as weekly reports. The default is the last completed local calendar month. Supply `YYYY-MM` for one of the 12 most recently completed months. Malformed, current, future, and out-of-window months return `400 INVALID_REPORT_MONTH`. Saved report IDs beyond the generation window remain accessible through history.

| Method and path | Result |
| --- | --- |
| `GET /api/v1/reports/monthly/availability?month=2026-11` | Selected month, inclusive local start and end, saved timezone, and availability without report content. The query parameter is optional. |
| `POST /api/v1/reports/monthly/generate` | Request the last completed month with `{}` or a historical month with `{"month":"2026-11"}`. |
| `GET /api/v1/reports/monthly?page=0&size=10` | Saved monthly report metadata, newest first, with a maximum page size of 30. |
| `GET /api/v1/reports/monthly/{id}` | Status, period, permitted statistics, optional validated reflection, and feedback. |
| `POST /api/v1/reports/monthly/{id}/retry` | Explicitly retry a partial or failed snapshot when allowed, or regenerate a stale one. |
| `PUT /api/v1/reports/monthly/{id}/feedback` | Save or update a vote such as `{"helpful":true,"reason":"RELEVANT"}`. |
| `POST /api/v1/reports/monthly/{id}/events` | Return 204 for `{"type":"OPENED"}`, `{"type":"ENGAGED"}`, or `{"type":"COMPARISON_VIEWED"}` on a readable report. |

Monthly statistics add `statistics.month` with check-in rate, tied most-frequent moods, extreme-score dates, clipped weekly segments, normalized rates for both months, and supported theme changes. `statistics.mood.dailyTrend` contains one row per local calendar date with nullable `moodScore`. `statistics.comparison.averageDifference` is null when either period has fewer than seven check-ins. Narrative and statistics can be absent based on coverage, consent, or lifecycle state. [Monthly reporting rules](monthly-reports.md)

For example, `GET /api/v1/reports/monthly/availability?month=2026-11` returns the following for an eligible month without a report.

```json
{
  "id": null,
  "period": { "start": "2026-11-01", "end": "2026-11-30", "timezone": "Asia/Kolkata" },
  "status": "NOT_GENERATED",
  "reason": null,
  "generatedAt": null,
  "retryable": false,
  "retryAt": null,
  "statistics": null,
  "reflection": null,
  "feedback": null
}
```

## Report notifications

All routes require a bearer JWT and current privacy acknowledgement. Private responses use `Cache-Control: no-store`. Notification and report lookups are scoped to the authenticated owner. The application creates reminders through the scheduler.

| Method and path | Result |
| --- | --- |
| `GET /api/v1/notifications?page=0&size=12` | Recent visible reminders with `items`, `page`, `hasNext`, and `unreadCount`. Maximum page size is 30. |
| `GET /api/v1/notifications/unread-count` | `{ "count": 2 }` for unread in-app items that still have eligible sources. |
| `PATCH /api/v1/notifications/{id}/read` | Return 204 after marking one in-app reminder read. Repeating the action is safe. |
| `PATCH /api/v1/notifications/read-all` | Return 204 after marking visible in-app reminders read. |
| `POST /api/v1/notifications/{id}/open` | Accept `{ "channel": "IN_APP" }` or `{ "channel": "EMAIL" }`. Mark the in-app row read where applicable and return the exact destination. |
| `POST /api/v1/notifications/{id}/report-opened` | Accept `channel` and `reportId`, and return 204. Attribution requires a recent matching click and an owned readable report. |
| `GET /api/v1/notifications/preferences` | Current reminder flags, timezone, delivery and quiet times, and email readiness. |
| `PUT /api/v1/notifications/preferences` | Update cadence, channels, and times. |
| `PATCH /api/v1/users/me/preferences` | Update only the timezone with `{ "timezone": "Asia/Kolkata" }`. Existing reminder choices are read within the account transaction. |

`POST /{id}/open` returns `{ "cadence": "WEEKLY", "periodStart": "2026-05-25", "reportId": null }` before report generation. The matching score-only or AI report can be generated explicitly. `GET /api/v1/reports/weekly/availability?weekStart=2026-05-25` checks one completed week with the existing eight-week selection limit. Monthly destinations use their `month` parameter.

Example settings request.

```json
{
  "weekly": true, "monthly": true, "inApp": true, "email": false,
  "deliveryTime": "09:00", "quietStart": "22:00", "quietEnd": "08:00"
}
```

Missing or foreign reminders return 404. A reminder whose sources disappear between listing and opening returns `409 NOTIFICATION_REPORT_UNAVAILABLE`. Enabling email without verified and configured delivery returns `409 NOTIFICATION_EMAIL_UNAVAILABLE`. Privacy withdrawal returns 403 for subsequent private notification requests. [Notification rules](notifications-and-delivery.md)

## Administration

Every `/api/v1/admin` route requires a current bearer token for an active administrator. An unauthenticated request returns 401 and a regular user returns 403. Read endpoints use `Cache-Control: no-store`. Sensitive status actions require an explicit reason and are audited.

| Method and endpoint | Request and response |
| --- | --- |
| `GET /api/v1/admin/overview?start=2026-11-01&end=2026-12-01` | UTC executive metrics, equivalent previous range, tracking start, chart data, and definition notes. Both dates may be omitted for the last 30 complete days. |
| `GET /api/v1/admin/analytics/{section}` | Sections are `acquisition`, `activation`, `engagement`, `retention`, `features`, `reports`, `funnels`, `notifications`, and `ai-performance`. Report routes accept `cadence=ALL|WEEKLY|MONTHLY`. Notifications also accept `channel=ALL|IN_APP|EMAIL`. Start is inclusive and end exclusive. Valid ranges span 7–90 complete UTC days. |
| `GET /api/v1/admin/users?search=synthetic&status=ACTIVE&page=0&size=20` | `items`, `page`, and `hasNext` for operational account projections. Status supports `ALL`, `ACTIVE`, and `SUSPENDED`. |
| `GET /api/v1/admin/users/{id}` | Account identifier, name, email, creation date, role, and current status. |
| `PATCH /api/v1/admin/users/{id}/status` | `{"active":false,"reason":"SECURITY"}` suspends the account. Allowed reasons are `SECURITY`, `USER_REQUEST`, `POLICY`, `ACCOUNT_RESTORED`, and `OTHER`. A successful response is the updated account projection. Protected actions return 409. |
| `GET /api/v1/admin/system-health` | Safe check status, observations, and aggregated recent failure counts. |
| `GET /api/v1/admin/audit-history?page=0&size=20` | Paginated actor and target IDs, timestamp, action, reason, and outcome. |
| `GET /api/v1/users/me/analytics-preference` | Current signed-in user's `{"enabled":false}` preference. |
| `PUT /api/v1/users/me/analytics-preference` | Update with `{"enabled":true}` after acknowledgement. Turning it off clears linked measurements. |

A suppressed metric has a nullable value structure such as `{"value":null,"state":"SUPPRESSED","numerator":null,"denominator":null}`. A measured rate can return `{"value":50.0,"state":"AVAILABLE","numerator":6,"denominator":12}`. Other states are `INSUFFICIENT` and `NOT_TRACKED`. The table and funnel descriptors reuse this structure for consistent visibility. [Metric dictionary](metric-dictionary.md)
