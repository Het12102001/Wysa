# REST API contracts

| State | Surface | Contract |
| --- | --- | --- |
| Implemented | `GET /actuator/health` | Public health status, HTTP 200 and `{"status":"UP"}` while healthy. The endpoint responds with HTTP 503 and `{"status":"DOWN"}` when Spring reports the application or database as down. |
| Implemented | `POST /api/v1/auth/register` | Public account creation. Returns HTTP 201 and a safe account response. |
| Implemented | `POST /api/v1/auth/login` | Returns an access token and sets the refresh cookie. |
| Implemented | `POST /api/v1/auth/refresh` | Rotates the refresh cookie and returns a new access token. |
| Implemented | `POST /api/v1/auth/logout` | Revokes the current refresh family, clears the cookie, and returns HTTP 204. |
| Implemented | `GET /api/v1/users/me` | Returns the active account represented by the bearer JWT. |
| Planned | Conversations | Chat and conversation operations. |
| Planned | Mood tracking | Mood entry operations. |
| Planned | Reports | Reporting operations. |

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
| 409 | `EMAIL_ALREADY_REGISTERED` | The email already exists, including when two requests race. |
| 500 | `SERVER_ERROR` | Generic message for an unexpected failure. |
| 403 | `ACCESS_DENIED` | The route or method is outside this milestone's public allowlist. |

The public 409 response reveals that the submitted email already exists. Login and registration apply configurable source and normalized-account limits.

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
