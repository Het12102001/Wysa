# REST API contracts

| State | Surface | Contract |
| --- | --- | --- |
| Implemented | `GET /actuator/health` | Public health status, HTTP 200 and `{"status":"UP"}` while healthy. The endpoint responds with HTTP 503 and `{"status":"DOWN"}` when Spring reports the application or database as down. |
| Planned | Authentication and accounts | Registration is the first review checkpoint for this boundary. Custom Spring Security and JWT are planned. |
| Planned | Conversations | Chat and conversation operations. |
| Planned | Mood tracking | Mood entry operations. |
| Planned | Reports | Reporting operations. |

The milestone that implements each boundary will confirm the business routes, payloads and authorization rules. A request that fails before reaching a healthy application is surfaced as unavailable in the landing page.
