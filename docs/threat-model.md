# Authentication and application threat model

Protect account credentials, session state, wellness content, consent, report evidence, audit records, and provider secrets. Trust boundaries are the browser and Spring API, the runtime role and PostgreSQL, the report and notification workers, and the outbound providers. Account identity comes from Spring Security and ownership queries. Administrative access uses the same authenticated boundary with `ROLE_ADMIN` and a separate allowlist of administrative data.

| Threat | Control and residual risk |
| --- | --- |
| Credential exposure and account discovery | BCrypt cost 12, dummy hashing on unknown login, uniform registration receipts, bounded source and account rate limits. Timing is reduced by similar work and remains dependent on infrastructure. Password recovery is outside the current product. |
| Stolen session | Signed, issuer- and audience-bound HS256 access tokens with a maximum lifetime of 15 minutes. The `sid` claim is checked against an unrevoked refresh family. The browser keeps bearer tokens in memory and uses an HttpOnly refresh cookie. Stolen access remains possible until the session is revoked or expires. |
| Cross-site requests and script execution | Exact origins, JSON and an explicit CSRF header for auth cookie mutations, Secure cookies in production, and a script policy limited to the frontend origin. The style attribute policy supports charts. The HTTPS edge applies HSTS. Browser and proxy behavior must be checked on actual deployment domains. |
| Wrong-account access | Resource ownership comes from the authenticated principal, and internal resource IDs are validated server-side. Account suspension and deletion invalidate access. Admin account metadata and aggregate measurements use separate projections. |
| Inappropriate provider processing | Purpose-specific consent, bounded inputs, locally checked outputs, and permission revalidation before publishing. Provider handling and in-flight external requests have separate retention and cancellation limits. |
| Abuse of costly routes | Bounded request bodies, provider outputs, worker concurrency, timeouts, retries, date filters, and rate limits. The app uses socket peer addresses and ignores client forwarding headers. Limits are instance-local except persisted token cooldowns and database constraints. Provision an edge rate limit and review proxy settings before adding replicas. |

Promotion and role assignment remain restricted database-operator operations. Admin continuity, append-only runtime audit access, and minimum product cohort sizes reduce administrative privacy risks. Cohort suppression and date limits do not establish anonymity. [Security audit](security-audit.md) · [Privacy controls](privacy-and-consent.md)
