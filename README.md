# MindReflect AI

MindReflect AI is a web application for everyday reflection and emotional awareness. It includes registration, login, onboarding, privacy settings, private wellness chat, manual mood tracking, optional conversation insights, and on-demand weekly reflections, backed by the approved 11-table PostgreSQL schema.

## Stack and layout

- Java 21, Maven Wrapper, Spring Boot 4.0.x, Spring Data JPA, Hibernate, Flyway, Actuator and Testcontainers.
- React with JavaScript and JSX, Vite, Tailwind CSS, React Router, Axios, Lucide, Recharts and Vitest.
- Docker PostgreSQL 17 for development, containerized PostgreSQL for integration testing, and managed Supabase PostgreSQL for production.
- Spring Security Resource Server verifies JWT access tokens. Spring Boot owns database access and rotates opaque refresh cookies.

| Path | Contents |
| --- | --- |
| `backend/` | Spring application, configuration profiles, Maven Wrapper and integration tests |
| `frontend/` | Vite app, landing page, health client and frontend tests |
| `docs/` | Architecture, schema record, REST boundaries and production deployment plan |
| `prompts/` | Milestone workspace |
| `.github/workflows/ci.yml` | Backend and frontend checks |
| `docker-compose.yml`, `.env.example` | Local PostgreSQL configuration |

## Local setup on Windows

Install Java 21, Node.js 24 with npm, Git, and Docker Desktop with Compose. Start Docker Desktop. The wrapper downloads Maven on first use. A global Maven installation is optional.

From the repository root, in the PowerShell session that will run the backend:

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
$envPath = (Resolve-Path .env).Path
$envLines = Get-Content -LiteralPath $envPath
if (-not ($envLines -match '^JWT_SECRET=\S+$')) {
    $signingBytes = New-Object byte[] 32
    $generator = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $generator.GetBytes($signingBytes) } finally { $generator.Dispose() }
    $settings = @($envLines | Where-Object { $_ -notmatch '^JWT_SECRET=' })
    $settings += 'JWT_SECRET=' + [Convert]::ToBase64String($signingBytes)
    [IO.File]::WriteAllLines($envPath, [string[]]$settings, [Text.UTF8Encoding]::new($false))
}
docker compose config --quiet
docker compose up -d --wait postgres
docker compose ps

Get-Content .env | ForEach-Object {
    if ($_ -match '^([A-Z_][A-Z0-9_]*)=(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process')
    }
}
Set-Location backend
.\mvnw.cmd spring-boot:run
```

Copy the example only on initial setup. The PowerShell loader uses the example's plain `KEY=value` format. Set `JAVA_HOME` to the Java 21 installation in that session if the wrapper detects a different Java version. Check [local backend health](http://localhost:8080/actuator/health) or run `Invoke-RestMethod http://localhost:8080/actuator/health`.

Open a second PowerShell session from the repository root:

```powershell
Set-Location frontend
Copy-Item .env.example .env
npm.cmd ci
npm.cmd run dev
```

Open the [local frontend](http://localhost:5173) and choose **Create an account**. Use synthetic details and a password such as `Example@123`. Choose **Sign in** from the confirmation, complete onboarding, and use **Settings** to save your timezone, update consent, or delete the synthetic account. Reload to confirm choices persist. After deletion, visiting `/dashboard` should send you back to sign-in.

Use `localhost` for both browser-facing URLs so they are same-site. The local database connection can continue using `127.0.0.1`.

## Environment variables

Docker Compose reads root `.env` for PostgreSQL configuration. The Spring process reads environment variables explicitly exported to its process. Vite loads `frontend/.env` and embeds its `VITE_` values in the browser bundle.

| Variable | Purpose |
| --- | --- |
| `DB_HOST` | Spring database hostname. Local example uses `127.0.0.1`. |
| `DB_PORT` | Spring database port. Local Compose publishes `5433`. |
| `DB_NAME` | Database name used by Compose and Spring. |
| `DB_USER`, `DB_PASSWORD` | Local database login used by Compose and Spring. |
| `SERVER_PORT` | Spring HTTP port, default `8080`. |
| `CORS_ALLOWED_ORIGINS` | Comma-separated frontend origins. Local default is `http://localhost:5173`. |
| `VITE_API_BASE_URL` | Browser-visible Spring API base URL, local default `http://localhost:8080`. |
| `JWT_SECRET` | Required Base64 signing key, generated from at least 32 random bytes and kept server-side. |
| `JWT_ISSUER`, `JWT_AUDIENCE` | Defaults to `mindreflect-ai` and `mindreflect-api`. |
| `JWT_ACCESS_TOKEN_EXPIRATION_SECONDS`, `REFRESH_TOKEN_EXPIRATION_SECONDS` | Defaults and maximums of 900 and 604800 seconds. |
| `AUTH_COOKIE_SECURE`, `AUTH_COOKIE_SAME_SITE` | Local defaults are `false` and `Lax`. Production requires Secure cookies. |
| `AUTH_RATE_WINDOW_SECONDS`, `AUTH_RATE_CAPACITY` | Default rate limit window and maximum key count are 300 seconds and 10000 keys. |
| `AUTH_RATE_LOGIN_SOURCE`, `AUTH_RATE_LOGIN_ACCOUNT` | Login limits of 40 attempts per network peer and 10 per normalized account per window. |
| `AUTH_RATE_REGISTER_SOURCE`, `AUTH_RATE_REGISTER_ACCOUNT` | Registration limits of 15 attempts per network peer and 6 per normalized account per window. |
| `AUTH_RATE_DELETE_SOURCE`, `AUTH_RATE_DELETE_ACCOUNT` | Deletion re-verification limits of 20 attempts per network peer and 5 per account per window. |
| `GROQ_API_KEY`, `GROQ_BASE_URL`, `GROQ_MODEL` | Backend-only provider key, endpoint and model. The defaults are Groq HTTPS and `openai/gpt-oss-120b`. |
| `GROQ_CONNECT_TIMEOUT_SECONDS`, `GROQ_READ_TIMEOUT_SECONDS`, `GROQ_MAX_COMPLETION_TOKENS`, `GROQ_TEMPERATURE` | Defaults of 5 seconds, 30 seconds, 1024 tokens and 0.5. |
| `CHAT_CONTEXT_MAX_MESSAGES`, `CHAT_CONTEXT_MAX_CHARACTERS`, `CHAT_MODEL_CONTEXT_TOKENS` | Defaults of 20 historical messages, 16000 characters and a 131072-token model window. |
| `CHAT_PER_MINUTE`, `CHAT_PER_DAY`, `CHAT_MAX_CONCURRENT`, `CHAT_RATE_CAPACITY` | Defaults of 5, 30, 4 and 10000 local counters. |

See the [Supabase deployment plan](docs/deployment.md) for production environment variables, verified TLS, session pooler connectivity and database grants. Keep real environment files and database credentials out of Git and the browser.

## Verification

From the repository root:

```powershell
Push-Location backend
.\mvnw.cmd -v
.\mvnw.cmd clean verify
Pop-Location

Push-Location frontend
npm.cmd ci
npm.cmd test
npm.cmd run build
Pop-Location
```

The backend tests use isolated PostgreSQL 17 containers and require a running Docker engine. They exercise registration, JWT validation, concurrent refresh, reuse detection, cookie handling, and logout. Frontend tests cover both forms, protected navigation, session restoration, and single-flight refresh. CI runs these checks on GitHub Actions.

## Troubleshooting

- If Docker cannot connect to the engine, start Docker Desktop and check `docker info`.
- If PostgreSQL cannot bind to port 5433, identify the existing listener before freeing the port. Testcontainers uses a separate host port.
- If PostgreSQL rejects the local login, confirm the environment loaded into Spring matches the credentials used to initialize the volume. PostgreSQL applies initialization variables when the volume is first created.
- If backend health is `DOWN` or startup fails, check `docker compose ps`, then review backend logs for connectivity or Flyway errors.
- If direct health requests work but the frontend reports unavailable, verify the actual page origin matches `CORS_ALLOWED_ORIGINS` and restart Vite after changing `VITE_API_BASE_URL`.

### Run alongside another database on port 5433

Use a temporary Compose override from the repository root after creating `.env`. This example publishes PostgreSQL on `127.0.0.1:15433` without changing the project default.

```powershell
$composeOverride = Join-Path $env:TEMP ("mindreflect-compose-" + [guid]::NewGuid() + ".yml")
@('services:', '  postgres:', '    ports: !override', '      - "127.0.0.1:15433:5432"') |
    Set-Content -LiteralPath $composeOverride -Encoding ascii
docker compose -f docker-compose.yml -f $composeOverride up -d --wait postgres
Remove-Item -LiteralPath $composeOverride
```

Load `.env` as shown in the standard setup, then set `$env:DB_PORT = "15433"` in the backend PowerShell session before starting Maven. The frontend commands stay the same.

## Milestone status

Milestone 6 adds authenticated conversation management and wellness chat with limited conversation history. To use live chat locally, set the Groq key in the root `.env`, load it using the backend startup instructions, grant AI processing in Settings, and select **Start a conversation**. The application can start without the key. Ordinary generation then reports temporary unavailability, while account and conversation management remain available. Automated tests override the provider with a loopback mock and need no real key. [Chatbot architecture](docs/chatbot-architecture.md) · [AI safety](docs/ai-safety.md) · [Privacy and consent](docs/privacy-and-consent.md)

Milestone 7 adds a daily check-in directly on the dashboard. Open **Mood** for seven- and 30-day trends, a monthly calendar, and recent history. The saved account timezone determines the date of each new check-in. The feature works with current privacy acknowledgement alone. [Mood tracking](docs/mood-tracking.md)

Milestone 8 adds optional conversation analysis to the chat workspace. Grant AI processing and conversation analysis, then use **Reflection insights** in a conversation with a meaningful user message. The backend needs the same Groq setup as chat. `ANALYSIS_MIN_WORDS`, `ANALYSIS_MAX_MESSAGES` and `ANALYSIS_MAX_INPUT_BYTES` configure the eligibility threshold and input limits. [Conversation analysis](docs/conversation-analysis.md)

Milestone 9 adds **Weekly reflection** on the dashboard. Start with the last completed week, or browse saved reports and submit structured feedback. Mood-based reports work with privacy acknowledgement. Personalized narratives use current AI processing, conversation analysis, and report generation permissions plus eligible conversation insights. [Weekly reporting](docs/weekly-reports.md)

Milestone 10 adds **Monthly reflection**. Select one of the last 12 completed calendar months, view mood coverage and clipped weekly summaries, and compare against the previous month. Monthly reflections use the same consent and feedback workflow with a separate narrative prompt and evidence rules. [Monthly reporting](docs/monthly-reports.md)

Milestone 11 adds the notification bell and a history of weekly and monthly reflection reminders. Use **Settings → Report notifications** to choose cadences, delivery channels, and local quiet hours. Email is disabled by default and requires explicit opt-in and a verified address. [Notifications and local delivery testing](docs/notifications-and-delivery.md)

In **Settings → Profile**, request a verification link when email is configured. Verifying the address leaves reminder delivery off until you enable it. [Email verification](docs/email-verification.md) · [Production readiness](docs/production-readiness.md)

Milestone 12 adds the protected admin workspace at `/admin`. Administrators can manage account status, review audited actions, and explore UTC aggregate product metrics. Users can enable optional product measurement from Settings. Use the disposable synthetic browser workflow to review the workspace locally. [Admin setup and verification](docs/admin-dashboard.md) · [Metric definitions](docs/metric-dictionary.md)
