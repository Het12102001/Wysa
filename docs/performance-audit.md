# Performance audit

The local baseline used Java 21, PostgreSQL 17 in Docker, Vite 8, and Chrome on the development machine. Both baseline test suites were independently verified. The initial frontend run had two 5-second test timeouts while the Java suite was active. A single-worker rerun against an unchanged frontend copy passed all 91 tests.

## Browser payload

| Production asset | V6 baseline | V7 build | Change |
| --- | --- | --- | --- |
| Entry JavaScript | 399.09 kB / 127.42 kB gzip | 370.34 kB / 119.81 kB gzip | 7.2% smaller / 6.0% smaller gzip |
| Entry CSS | 38.41 kB / 9.48 kB gzip | 33.01 kB / 8.39 kB gzip | 14.1% smaller / 11.5% smaller gzip |

Chat, settings, and email verification load by route. Admin, reports, and chart bundles remain deferred. The notification badge skips an initial duplicate unread-count request, and the insight panel waits when its tab is hidden. The size measurements describe built assets. Browser runs verify functional rendering and responsive interactions. Lighthouse measurements remain pending.

## PostgreSQL and protected HTTP requests

The protected-request query now selects an authorization Boolean and checks the live family using the V7 partial index. It replaces the per-request entity load. The check intentionally adds a session lookup so revocation takes effect immediately. Report, notification, and analysis workers keep provider network calls outside database write transactions.

Run `scripts/verify-admin.ps1 -BaselineJar <V6-JAR>` from the repository root to execute the same synthetic protected requests with both releases. The runner starts two loopback backends against a disposable V7 database so both workloads see the same records. Migrations are disabled for the older package in this local benchmark only. Each endpoint receives three warmups followed by 48 requests at concurrency four. The runner writes median latency, P95, and error counts to `http-benchmark.json`. `analytics-query-plans.txt` records PostgreSQL plans for rolling active users and cohort retention against 5,000 synthetic participants and 150,000 activity-day rows. The local results do not model production poolers, network latency, or concurrent real-user traffic.

| Protected read | V6 median / P95, ms | V7 median / P95, ms |
| --- | ---: | ---: |
| Account profile | 23.69 / 33.18 | 17.75 / 24.59 |
| Account preferences | 25.59 / 29.53 | 25.81 / 38.64 |
| Consent state | 22.44 / 34.84 | 21.65 / 27.08 |
| Conversation list | 19.37 / 23.10 | 21.90 / 31.39 |
| Today's mood | 28.14 / 37.61 | 37.58 / 51.86 |
| Weekly report availability | 39.56 / 138.08 | 47.80 / 62.84 |
| Monthly report availability | 38.35 / 53.37 | 37.15 / 47.65 |
| Weekly report history | 25.79 / 35.55 | 22.68 / 38.10 |
| Monthly report history | 25.65 / 36.92 | 25.78 / 41.87 |
| Notification center | 23.11 / 29.45 | 20.47 / 23.98 |

The HTTP run used one registered benchmark account alongside 72 synthetic demo participants, plus the synthetic admin. All 960 measured requests returned HTTP 200. The benchmark account had current privacy acknowledgement and sparse wellness data. Some V7 results were slower, including today's mood and conversation list. These runs are measurements of the local request path and do not establish a production latency regression. The aggregate SQL run measured 59.156 ms for rolling active users and 169.368 ms for retention.
