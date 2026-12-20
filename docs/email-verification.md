# Email verification

Sign in, open **Settings → Profile**, and choose **Send verification link**. The email leads to `/verify-email`. Select **Verify email address** on that page to consume the link. The confirmation works without a signed-in browser. Settings then shows the verified status. Email report reminders require a separate, explicit opt-in under **Report notifications**. Existing users can continue using their wellness features subject to the usual privacy and consent requirements.

## Token and delivery lifecycle

The authenticated request uses the account's address from PostgreSQL. The server generates 32 random bytes, stores a SHA-256 digest with the account, intended address, and 24-hour deadline, and sends the token through the existing email adapter outside the database transaction. One pending record is allowed per account. A later send replaces the earlier link. The database imposes a 60-second resend cooldown and the API also applies account and socket-peer limits. Four verification sends can be in flight per backend instance. A protected confirmation transaction locks the account and consumes the unexpired record before setting `email_verified_at`. Address changes clear verification and opt-in, and account deletion cascades to the token record. Expired rows are removed in bounded batches.

The link uses a fragment so the initial web request carries no token. React clears the fragment from the current history entry and sends the token in a JSON POST only after an explicit confirmation. This avoids consuming links on email preview. The verification page uses local resources and a no-referrer policy. API responses and telemetry exclude the token. Email providers and recipients necessarily handle the link, so provider retention and tracking settings must be reviewed. [OWASP email verification guidance](https://cheatsheetseries.owasp.org/cheatsheets/Email_Validation_and_Verification_Cheat_Sheet.html)

## Configuration and checks

- `disabled` keeps outbound mail off. The UI shows that verification email is unavailable.
- `mock` requires a loopback mock endpoint and frontend origin. It accepts synthetic `.test` addresses in development or tests only. Use `scripts/verify-notifications.ps1 -ProductionBuild` to exercise the full journey.
- `resend` requires a trusted HTTPS `NOTIFICATION_PUBLIC_ORIGIN`, `NOTIFICATION_EMAIL_FROM`, and a server-side `NOTIFICATION_EMAIL_API_KEY`. Resend idempotency keys distinguish verification emails from report reminders. Review the sender domain, bounce behavior, link handling, and retention before using an approved staging recipient. [Resend idempotency keys](https://resend.com/docs/dashboard/emails/idempotency-keys)

An uncertain delivery can still reach the inbox. A later resend is available after the cooldown. Provider acceptance alone establishes neither inbox delivery nor email ownership.
