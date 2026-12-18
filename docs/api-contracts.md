# REST API contracts

| State | Surface | Contract |
| --- | --- | --- |
| Implemented | `GET /actuator/health` | Public health status, HTTP 200 and `{"status":"UP"}` while healthy. The endpoint responds with HTTP 503 and `{"status":"DOWN"}` when Spring reports the application or database as down. |
| Implemented | `POST /api/v1/auth/register` | Public account creation. Returns HTTP 201 and a safe account response. |
| Planned | Login and sessions | Spring Security with JWT. |
| Planned | Conversations | Chat and conversation operations. |
| Planned | Mood tracking | Mood entry operations. |
| Planned | Reports | Reporting operations. |

The milestone that implements each boundary will confirm the business routes, payloads and authorization rules. A request that fails before reaching a healthy application is surfaced as unavailable in the landing page.

## Register an account

Send `POST /api/v1/auth/register` with `Content-Type: application/json`.

```json
{
  "name": "Test User",
  "email": "test@example.com",
  "password": "Example@123"
}
```

HTTP 201 Created returns only the new account's public fields.

```json
{
  "id": "c60270c0-174a-4d5c-b870-fd46aadc48e1",
  "name": "Test User",
  "email": "test@example.com",
  "role": "USER",
  "message": "Registration successful"
}
```

| Field | Rules |
| --- | --- |
| `name` | Required, 2 to 100 characters after stripping surrounding whitespace. |
| `email` | Required, valid email format, maximum 255 characters. The server strips surrounding whitespace and lowercases with `Locale.ROOT`. PostgreSQL enforces case-insensitive uniqueness. |
| `password` | Required, at least 8 characters and at most 72 UTF-8 bytes. It must contain an uppercase letter, a lowercase letter, a digit, and a punctuation character or symbol. The server preserves it as entered. |

The request accepts only these three fields. The browser validates password confirmation before submitting. The service assigns the active `USER` account and stores the BCrypt hash with cost 12. The user and the database-default preferences are written in one transaction. Preferences do not grant consent. Registration ends with an account confirmation screen. Session creation, login, email verification, and password recovery are later milestones.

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
| 409 | `EMAIL_ALREADY_REGISTERED` | The email already exists, including when two requests race. |
| 500 | `SERVER_ERROR` | Generic message for an unexpected failure. |
| 403 | `ACCESS_DENIED` | The route or method is outside this milestone's public allowlist. |

The public 409 response reveals that the submitted email already exists. Account abuse controls remain a production consideration.
