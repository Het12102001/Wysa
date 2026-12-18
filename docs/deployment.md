# Production database deployment plan

Supabase manages production PostgreSQL. The backend runs with `SPRING_PROFILES_ACTIVE=prod`. Provision and verify these settings before deployment.

1. Open the Supabase project's Connect panel. Use the direct connection on port 5432 when the backend can reach it. For an IPv4-only backend, use the shared Supavisor **session** pooler connection on port 5432. Use the selected endpoint's host and username format for both login roles. Direct connections use the role name and the shared pooler uses `<role>.<project-ref>`. Avoid transaction-mode pooler endpoints for Flyway and the application pool. [Supabase PostgreSQL connection options](https://supabase.com/docs/guides/database/connecting-to-postgres)
2. Enable SSL enforcement in Supabase. Download the project CA certificate and make it available to the backend at the path in `DB_SSL_ROOT_CERT`. The JDBC URL uses `sslmode=verify-full` to validate the certificate and hostname for both Spring and Flyway. Use an absolute path without whitespace or JDBC URL query delimiters for the certificate mount. [Supabase SSL enforcement](https://supabase.com/docs/guides/platform/ssl-enforcement)
3. Disable the Data API in the Supabase dashboard and keep `mindreflect` out of the exposed schema list. Provision that schema before deployment, owned by the dedicated migration role. Restrict schema and table privileges for `PUBLIC`, `anon`, `authenticated`, and `service_role`. Give the separate runtime role `CONNECT`, schema `USAGE`, and only the explicit table permissions each implemented feature needs. Keep schema creation, DDL and Flyway history access with the migration role. For consent history, grant the runtime role only `SELECT` and `INSERT` on `mindreflect.consent_events` when consent writes are enabled. Account deletion can still cascade from `users`. Leave provider-managed schemas and roles untouched. [Supabase Data API controls](https://supabase.com/docs/guides/api/securing-your-api)
4. Set the values below in the backend hosting platform's secret and environment configuration. The runtime and Flyway credentials must stay server-side. Set `VITE_API_BASE_URL` at frontend build time to the public HTTPS Spring origin. Configure `CORS_ALLOWED_ORIGINS` with the deployed HTTPS frontend origin. Bring up one backend instance first and verify Flyway completes before exposing the service.
5. Check that the health endpoint returns `UP` from the deployment and is readable from the frontend origin. Confirm TLS for both database logins and verify the runtime role cannot change the schema or update Flyway history. Review the connection budget before scaling backend instances.

For registration, the runtime role needs `SELECT` and `INSERT` on `mindreflect.users` and `mindreflect.user_preferences`. Database defaults are read back by Hibernate. The registration transaction has no write access requirement on consent or token tables.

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

Flyway V1 is verified locally. Supabase provisioning, production migrations, and live deployment verification are pending.
