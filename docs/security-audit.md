# Milestone 13 security audit

The review uses OWASP ASVS 5 and the OWASP REST Security guidance. It covers the Spring API, React browser client, PostgreSQL access, background jobs, and configured providers. Verification uses synthetic local accounts. [OWASP ASVS](https://asvs.owasp.org/) · [OWASP REST Security](https://cheatsheetseries.owasp.org/cheatsheets/REST_Security_Cheat_Sheet.html)

## Priorities

| Priority | Finding | Planned verification |
| --- | --- | --- |
| Critical deployment gate | Verify the TLS connection, migration owner, and restricted Supabase runtime role on staging before rollout. | Startup and migration tests locally, with staging evidence tracked separately. |
| High | Logout and token-family revocation must invalidate protected access immediately. | Exercise session isolation, refresh rotation, logout, and access checks against disposable PostgreSQL. |
| High | Registration currently discloses whether an email address is registered. Email ownership cannot currently be established in the application. | Validate uniform registration receipts, private resend, single-use verification, and explicit notification opt-in. |
| High | Frontend delivery requires a production content policy and referrer controls. | Inspect the production build and exercise normal rendering, charts, navigation, and verification in Chrome. |
| Medium | Review request sizes, notification preference updates, provider failure paths, analytics privacy, and operational correlation. | Check bounded responses, ownership, and documented limits without real account data. |
| Medium | Review route payloads, navigation, form and dialog focus, and chart alternatives. | Compare build sizes and check representative routes at mobile, tablet, and desktop widths. |
| Low | Improve reproducible checks and record open deployment risks. | Verify documentation, clean builds, and existing CI steps. |

## Confirmed findings and resolutions

| Finding | Impact and mitigation | Evidence and remaining risk |
| --- | --- | --- |
| Issued access JWTs outlived explicit logout | V7 links each JWT to its refresh family and checks family status, role, and activity before authorizing a protected request. | Authentication regression checks rotation, reuse, logout, independent sessions, expiry, and account status. Revocation applies to subsequent requests. |
| Registration disclosed a registered address | A generic receipt and BCrypt work on both paths remove the explicit distinction. The uniqueness constraint still protects the stored account on concurrent requests. | Registration integration checks equal response bodies and statuses, unchanged existing accounts, and concurrent insertion. Request timing still varies with the database and network. |
| Address ownership was unproven | Signed-in verification uses one hashed, expiring link and explicit browser confirmation. Reminder delivery remains gated by verification and separate opt-in. | Backend and Chrome verify expiry, replay, resend cooldown, address change, disabled delivery controls, and successful mock verification. Real sender and hosted link behavior are deployment checks. |
| Missing browser response controls and total API body limit | The built frontend provides an exact connect policy and restricts scripts. The API sends CSP, referrer, frame, and permissions directives and bounds known-length and streamed bodies at 64 KiB. | Chrome exercised the built CSS, chart assets, dynamic routes, and confirmation flow. Backend tests cover security headers and oversized requests. Hosted ingress still needs verification. |

## Dependency and secrets evidence

`npm audit` reported zero advisories for the resolved frontend inventory. Maven's resolved graph contained 151 versioned packages. OSV's batch query returned zero known advisories for that inventory. The checks include development or test dependencies and reflect the advisories available at execution time. CI now runs the locked npm install and a high-severity npm audit gate before tests and build. [OSV batch lookup](https://google.github.io/osv.dev/post-v1-querybatch/)

The local review checked tracked environment filenames, repository paths, and common provider-key and private-key patterns. `.env` and `frontend/.env` are ignored. Checks printed filenames and aggregate results only. Provider credentials remain outside source and browser builds. This targeted review has limited coverage of unusual secret formats and historical forks.
