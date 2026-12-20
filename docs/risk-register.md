# Production readiness risk register

| ID | Severity | Component and evidence | Status and required action |
| --- | --- | --- | --- |
| R13-01 | High | Groq live chat succeeded. The live conversation-analysis request returned HTTP 400 with the earlier JSON-object configuration. | Structured requests now use documented strict JSON schemas for GPT-OSS and still pass through local validators. The revised provider path needs a separately authorized live recheck. Weekly and monthly live calls were stopped after the analysis error. |
| R13-02 | High | V1–V7 and a V6 upgrade passed against disposable PostgreSQL 17. | Validate the Supabase staging connection, certificate, role grants, backup, restore, and migration before production. |
| R13-03 | High | Verification and reminder delivery use a loopback mock during regression. | Enable real email only after sender DNS, approved staging recipient, link delivery, provider retention, and deployed origin are verified. |
| R13-04 | Medium | Registration returns a generic receipt. Signed-in accounts can request and confirm email with single-use tokens. | Locally addressed. The production address-verification journey depends on the live email and deployment checks. Account recovery remains a future enhancement. |
| R13-05 | Medium | Unique-user histories begin with opt-in instrumentation. | Documented product limitation. Earlier anonymous totals cannot establish unique users or retention. |
| R13-06 | Medium | Notification opt-outs are recorded without a reliable historical eligibility denominator. | Documented product limitation. The opt-out percentage remains unavailable. |
| R13-07 | Medium | Cross-period conversation evidence is scoped conservatively. Monthly evidence selection is bounded. | Documented product limitation. Future changes require privacy and evidence validation. |
| R13-08 | Medium | Application limiters keep bounded instance-local state. | Confirm trusted ingress rate limits and pool sizing before horizontal scaling. |
| R13-09 | High | AI output validation and crisis responses cover known patterns. | Clinical and multilingual safety review are required before a wellness rollout. Automated checks cannot establish reliability for all situations. |
