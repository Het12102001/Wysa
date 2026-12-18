# MindReflect AI

MindReflect AI is a web application for everyday reflection and emotional awareness. The project includes a Spring Boot and React foundation, the approved 11-table PostgreSQL schema, and user registration. Login, chat, mood tracking and reports are planned for later review checkpoints.

## Stack and layout

- Java 21, Maven Wrapper, Spring Boot 4.0.x, Spring Data JPA, Hibernate, Flyway, Actuator and Testcontainers.
- React with JavaScript and JSX, Vite, Tailwind CSS, React Router, Axios, Lucide and Vitest.
- Docker PostgreSQL 17 for development, containerized PostgreSQL for integration testing, and managed Supabase PostgreSQL for production.
- Custom Spring Security and JWT are planned for authentication. Browser database access is mediated by Spring Boot.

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
Copy-Item .env.example .env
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

Open the [local frontend](http://localhost:5173). It displays **Backend connected** after a healthy response. Vite uses port 5173 so it matches the default allowed origin. Select **Create an account** or open [local registration](http://localhost:5173/register). Enter synthetic details and a password such as `Example@123`. A successful submission shows a confirmation. Submitting the same email again should display a conflict beside the email field.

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

The backend tests use isolated PostgreSQL 17 containers and require a running Docker engine. They verify the schema and exercise the real registration API, including concurrent duplicates and transactional rollback. Frontend tests cover health and registration form behavior. CI runs these checks on GitHub Actions.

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

Milestone 3 adds registration on top of the approved Flyway V1 schema. Registration creates an account and default preferences and leaves the user on a confirmation screen. Login is the next feature checkpoint. See [architecture](docs/architecture.md), [database schema](docs/database-schema.md) and [API contracts](docs/api-contracts.md).
