# Admin dashboard

The workspace at `/admin` gives administrators access to aggregate product analytics, account status controls, operational health, and an audit history. The sidebar links back to the normal app. Admin sign-in uses the existing account and JWT flow. An administrator can also enter from the dashboard once signed in.

## Account access and safety

Spring Security authorizes the complete admin API subtree against `ROLE_ADMIN`. On each request the role and active state are rechecked against the account record. Registration always creates `USER` accounts. The user profile and admin status routes have no role-assignment operation. The separate admin account projection includes identifier, name, email, registration date, role, and status. Report, conversation, mood, insight, and provider payload fields are absent from admin responses.

Confirm suspension or reactivation in the UI and select a reason category. The backend writes the outcome and verifies the actor again under an account lock. Suspension revokes refresh tokens and records an access-token issuance cutoff. Reactivation permits a fresh login. The prior sessions stay invalid. A database transaction lock serializes administrator status changes and administrator self-account deletion. Administrators cannot suspend themselves or leave the system without an active administrator. [Authorization configuration](https://docs.spring.io/spring-security/reference/servlet/authorization/authorize-http-requests.html)

Admin account and audit lists are paginated, with a page size up to 50. Search matches substrings of operational names and emails or an exact UUID. API access is throttled per administrator per instance, using weighted points with a 150-point UTC minute budget. Date analytics cost five points, and a status mutation costs ten. The API serves private responses with `Cache-Control: no-store`. [API examples](api-contracts.md#administration)

The audit stores actor and target identifiers, time, action, a controlled reason, and outcome. It avoids free-form text that could include wellness information. Account deletion clears the respective identifier through the foreign key. The API exposes the last 365 days. The maintenance role can remove older rows under the deployment retention policy. Runtime access is read and insert only. No admin route edits or removes audit history. [Database rollout](deployment.md)

## Local accounts and synthetic demo

For ordinary local work, register a new dedicated administrator account in the local database with a password chosen at sign-up. A database operator can verify its exact email and UUID, then set `role='ADMIN'` for that single dedicated account in the development database. Use its UUID in the update condition and confirm that one row changed. Sign in again after the role changes. Production administrator provisioning is a separate restricted database operation. The application has no automatic bootstrap credentials or role promotion API.

The browser verification command creates its own PostgreSQL container, seeds 72 synthetic accounts and associated metrics twice to exercise repeatability, and creates a separate synthetic administrator through the normal registration flow and a local database fixture. It makes no external provider requests. The demo SQL requires explicit confirmation, the database name `mindreflect_admin_demo`, and role `admin_demo_runner`. It refuses unexpected accounts and uses non-login password placeholders for demo members. The Vite development-only demo label distinguishes this dataset.

Build the backend and install frontend dependencies before running the command from the repository root on Windows.

```powershell
powershell.exe -NoProfile -File .\scripts\verify-admin.ps1
```

Pass `-JavaExecutable` and `-ChromeExecutable` for other installation paths. The runner prints the local directory under `test-results/` for screenshots and query plans and cleans up its processes and database. [Product analytics architecture](product-analytics.md) · [Metric dictionary](metric-dictionary.md)

## Operational health

The health workspace checks the responding backend, a bounded PostgreSQL connectivity query, and the local report worker. A scheduler heartbeat signals recent notification scans. Provider indicators use configuration and recent recorded outcomes, with unknown shown until there is a relevant attempt. No external probes are sent to Groq or the email provider. Failure records are aggregated by feature and category. Provider keys, database URLs, and exception payloads stay out of these responses.
