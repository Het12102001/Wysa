# Production database deployment plan

Supabase manages production PostgreSQL. The backend runs with `SPRING_PROFILES_ACTIVE=prod`. Provision and verify these settings before deployment.

1. Open the Supabase project's Connect panel. Use the direct connection on port 5432 when the backend can reach it. For an IPv4-only backend, use the shared Supavisor **session** pooler connection on port 5432. Use the selected endpoint's host and username format for both login roles. Direct connections use the role name and the shared pooler uses `<role>.<project-ref>`. Avoid transaction-mode pooler endpoints for Flyway and the application pool. [Supabase PostgreSQL connection options](https://supabase.com/docs/guides/database/connecting-to-postgres)
2. Enable SSL enforcement in Supabase. Download the project CA certificate and make it available to the backend at the path in `DB_SSL_ROOT_CERT`. The JDBC URL uses `sslmode=verify-full` to validate the certificate and hostname for both Spring and Flyway. Use an absolute path without whitespace or JDBC URL query delimiters for the certificate mount. [Supabase SSL enforcement](https://supabase.com/docs/guides/platform/ssl-enforcement)
3. Disable the Data API in the Supabase dashboard and keep `mindreflect` out of the exposed schema list. Provision that schema before deployment, owned by the dedicated migration role. Restrict schema and table privileges for `PUBLIC`, `anon`, `authenticated`, and `service_role`. Give the separate runtime role `CONNECT`, schema `USAGE`, and only the explicit table permissions each implemented feature needs. Keep schema creation, DDL and Flyway history access with the migration role. For consent history, grant the runtime role only `SELECT` and `INSERT` on `mindreflect.consent_events` when consent writes are enabled. Account deletion can still cascade from `users`. Leave provider-managed schemas and roles untouched. [Supabase Data API controls](https://supabase.com/docs/guides/api/securing-your-api)
4. Set the values below in the backend hosting platform's secret and environment configuration. The runtime and Flyway credentials must stay server-side. Set `VITE_API_BASE_URL` to the public HTTPS Spring origin if the browser calls the backend directly. Configure `CORS_ALLOWED_ORIGINS` with the deployed HTTPS frontend origin. Bring up one backend instance first and verify Flyway completes before exposing the service.
5. Check that the health endpoint returns `UP` from the deployment and is readable from the frontend origin. Confirm TLS for both database logins and verify the runtime role cannot change the schema or update Flyway history. Review the connection budget before scaling backend instances.

For registration, the runtime role needs `SELECT` and `INSERT` on `mindreflect.users` and `mindreflect.user_preferences`. Database defaults are read back by Hibernate. The registration transaction has no write access requirement on consent or token tables.

Authentication also needs `SELECT`, `INSERT`, and `UPDATE` on `mindreflect.refresh_tokens`. PostgreSQL requires `UPDATE` privilege on at least one `users` column for the row lock. Grant column-level `UPDATE (updated_at)` on `mindreflect.users` to the runtime role for that purpose. [PostgreSQL SELECT privileges](https://www.postgresql.org/docs/17/sql-select.html)

Preferences need `UPDATE` on `mindreflect.user_preferences`. Consent needs `SELECT` and `INSERT` on `mindreflect.consent_events` only. Withdrawal cleanup needs `SELECT` and `DELETE` on `mindreflect.chat_insights` and `mindreflect.reports`, plus `SELECT` on `mindreflect.conversations` for the ownership condition. Account deletion needs `DELETE` on `mindreflect.users`. The existing foreign keys cascade to consent history and other child records. Keep direct consent-event update and delete privileges withheld. Account deletion uses the same trusted exact origin and custom header checks as session requests.

| Backend variable | Production value |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | `prod` |
| `DB_HOST` | Supabase direct host or session pooler hostname |
| `DB_PORT` | Port shown for that direct or session endpoint, typically `5432` |
| `DB_NAME` | Database name in the project's connection details, typically `postgres` |
| `DB_USER`, `DB_PASSWORD` | Restricted runtime login and password |
| `FLYWAY_DB_USER`, `FLYWAY_DB_PASSWORD` | Dedicated migration login and password |
| `DB_SSL_ROOT_CERT` | Absolute path to the Supabase CA certificate |
| `SERVER_PORT` | Backend HTTP port supplied by the hosting platform, defaults to `8080` |
| `CORS_ALLOWED_ORIGINS` | Comma-separated frontend origins with scheme and host |
| `JWT_SECRET` | Base64 encoding of at least 32 securely generated random bytes, deployed as a backend-only secret |
| `JWT_ISSUER`, `JWT_AUDIENCE` | Stable deployment-specific claims |
| `JWT_ACCESS_TOKEN_EXPIRATION_SECONDS`, `REFRESH_TOKEN_EXPIRATION_SECONDS` | Defaults and maximums of 900 and 604800 seconds |
| `AUTH_COOKIE_SECURE` | `true`, required in production |
| `AUTH_COOKIE_SAME_SITE` | Prefer `Lax` for same-origin or same-site HTTPS |

The host-only refresh cookie uses HttpOnly, the `/api/v1/auth` path, and a Max-Age tied to the original deadline. Prefer a same-origin reverse proxy or same-site custom domains. Separate sites such as Vercel and Render defaults generally require `SameSite=None; Secure`, and browser third-party cookie restrictions may still block restoration. Validate registration, login, reload, and logout in the actual deployed browser environment. [MDN Set-Cookie](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie)

Configure the `AUTH_RATE_*` variables for the deployment, taking shared proxy source addresses into account. The in-memory limiter applies per instance. Keep the signing key consistent across instances. Replacing it immediately invalidates existing access tokens.

Before public onboarding, review the prototype notice, validate the live permission grants and deletion flow, and establish backup and external AI provider retention and deletion policies. [Privacy and consent design](privacy-and-consent.md)

For chat, grant the runtime role `SELECT`, `INSERT`, `UPDATE`, and `DELETE` on `mindreflect.conversations`, and `SELECT` and `INSERT` on `mindreflect.messages`. Child message and insight removal uses the existing cascades. Load `GROQ_API_KEY` through the backend secret configuration. Set the Groq model, context size, and limits for the deployment and verify its ability to call the configured HTTPS endpoint. The key never belongs in frontend build variables. Review provider retention and portable safety requirements before enabling real-user AI processing. Local mock verification does not establish live Groq behaviour. [Chatbot architecture](chatbot-architecture.md)

For manual mood tracking, grant the runtime role `SELECT`, `INSERT`, `UPDATE`, and `DELETE` on `mindreflect.mood_entries`. The account deletion cascade and Flyway-managed uniqueness constraints also apply. [Mood tracking](mood-tracking.md)

Conversation analysis also needs runtime `INSERT` and `UPDATE` on `mindreflect.chat_insights`, in addition to the existing `SELECT` and `DELETE` grants. Run Flyway V2 using the migration login before admitting runtime traffic. [Conversation analysis](conversation-analysis.md)

Wellness reporting requires `SELECT`, `INSERT`, `UPDATE`, and `DELETE` on `mindreflect.reports` and `mindreflect.report_feedback`. Flyway V3 installs source-invalidation triggers that run with the triggering runtime role's privileges. Flyway V4 extends those triggers to monthly snapshots using the same grants. Apply the existing runtime grants for reports before enabling writes to sources on the upgraded deployment. [Weekly reporting](weekly-reports.md) · [Monthly reporting](monthly-reports.md)

Report notification delivery needs `SELECT`, `INSERT`, `UPDATE`, and `DELETE` on `mindreflect.notifications`, in addition to the existing preferences and account grants. On rollout, set `NOTIFICATION_SCHEDULER_ENABLED=false` until migration and runtime grants are verified. Keep real email disabled through sender-domain, provider, and deployment testing. [Notification deployment](notifications-and-delivery.md#production-considerations)

Apply Flyway V6 before starting the admin-enabled package. For the analytics tables, grant the runtime role `SELECT`, `INSERT`, `UPDATE`, and `DELETE` on `analytics_activity`, `analytics_report_periods`, and `analytics_operations`. Grant only `SELECT` and `INSERT` on `admin_audit`. Add column-level account updates for `is_active` and `sessions_invalid_before` alongside the existing user-row lock permission. Keep role assignment with the database operator. Existing refresh-token update privileges cover revocation. Schedule an owner-role retention job for audit rows older than 365 days. Review provider and deployment risks before enabling production email. [Admin rollout and access](admin-dashboard.md)

Apply Flyway V7 with the migration role before admitting the upgraded runtime. Grant the runtime role `SELECT`, `INSERT`, `UPDATE`, and `DELETE` on `mindreflect.email_verifications` and column-level `UPDATE (email_verified_at)` on `mindreflect.users`. Keep account role and email-address administration with the database operator. Verify the existing refresh-token reads and session cutoff grants with the restricted runtime login. Access JWTs issued before V7 lack a session-family claim. A valid refresh cookie can refresh them into the new format, and an expired session requires sign-in. [Production readiness and recovery](production-readiness.md)

Apply Flyway V8 for Forgot Password. Grant the runtime role `SELECT`, `INSERT`, `UPDATE`, and `DELETE` on `mindreflect.password_resets`, plus column-level `UPDATE (password_hash)` on `mindreflect.users`. The existing email provider and public frontend origin supply the reset link, and the existing refresh-token grants allow session revocation. Test mail delivery to a synthetic staging account before enabling recovery for users. [OWASP password reset guidance](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html)

The frontend applies a production content policy to the built HTML. Configure a same-origin API proxy or set `VITE_API_BASE_URL` at build time to the exact HTTPS Spring API origin. Vercel uses the checked-in frontend headers. An alternate HTTPS host must apply the corresponding frame, referrer, permissions, and transport policies. Keep the public Spring service behind a trusted HTTPS endpoint and apply HSTS and ingress limits there. Spring ignores client forwarding headers for application identity and rate limits. [Vercel project settings](https://vercel.com/docs/project-configuration)

Flyway migrations and authentication have been verified locally. Supabase staging migration, runtime grants, and deployed browser verification remain pending.

## Render portfolio deployment

Connect the GitHub repository in Render and use branch `main` for both services. Keep PostgreSQL on Supabase.

| Render service | Settings |
| --- | --- |
| Backend | Free Web Service with the Docker runtime. Set the root directory to `backend` and the health check path to `/actuator/health`. The Dockerfile uses port `10000`. |
| Frontend | Static Site with the root directory `frontend`. Set Node to version 24, build with `npm ci && npm run build`, and publish `dist`. |

Use the frontend's HTTPS URL for backend `CORS_ALLOWED_ORIGINS`. Set `AUTH_COOKIE_SECURE=true` and `AUTH_COOKIE_SAME_SITE=Lax`. Add the Supabase certificate as a Render secret file and set `DB_SSL_ROOT_CERT` to its mounted path. Enter the remaining required database and JWT values from the table above in the backend service environment.

Leave `VITE_API_BASE_URL` unset for the Render build. In the static site's redirect and rewrite settings, add the following **Rewrite** rules in order so the browser uses the frontend origin for API requests and refresh cookies. [Render rewrite documentation](https://render.com/docs/redirects-rewrites)

| Source | Destination |
| --- | --- |
| `/api/*` | `https://<backend-service>.onrender.com/api/*` |
| `/actuator/health` | `https://<backend-service>.onrender.com/actuator/health` |
| `/*` | `/index.html` |

Add the response headers in `frontend/vercel.json` using the static site's Headers settings, including `Cache-Control: no-store` on the verification and password reset routes. Keep real email and the scheduler disabled for the initial demo. Verify the backend health route, sign in through the static site, reload the browser, and save a synthetic mood check-in before sharing the link. [Render static sites](https://render.com/docs/static-sites)
