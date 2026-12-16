# FairShare

Shared expense management web application built with Java 21, Spring Boot 4.1.3, Thymeleaf, Spring Security, Spring Data JPA, H2 (dev), and PostgreSQL + Flyway (prod).

> FairShare tracks shared expenses, balances, simplified debt suggestions, and manually recorded repayments. It does not process or transfer money.

## Local Development (H2)

Default profile is `dev` using a persistent file-based H2 database (`./data/fairshare`).

```bash
./mvnw spring-boot:run
```

Run tests:

```bash
./mvnw test
```

## Required Production Environment Variables

| Variable | Description | Example |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | Active Spring profile | `prod` |
| `PORT` | HTTP server port (set automatically by Render) | `8080` |
| `SPRING_DATASOURCE_URL` | PostgreSQL JDBC URL with TLS certificate verification (`sslmode=verify-full`) | `jdbc:postgresql://<host>/<db>?sslmode=verify-full` |
| `SPRING_DATASOURCE_USERNAME` | PostgreSQL username | `fairshare_user` |
| `SPRING_DATASOURCE_PASSWORD` | PostgreSQL password | *(secret)* |
| `SESSION_COOKIE_SECURE` | Enforce `Secure` flag on session and remember-me cookies | `true` |
| `REMEMBER_ME_KEY` | Stable random secret for signing persistent remember-me cookies (required in `prod`) | *(secret)* |
| `APP_BASE_URL` | Canonical trusted HTTPS origin used to build password reset links (required in `prod`; HTTPS enforced) | `https://your-fairshare-domain.example.com` |

Optional password reset tuning variables (defaults shown): `PASSWORD_RESET_TOKEN_TTL_MINUTES=15`, `PASSWORD_RESET_IP_MAX_REQUESTS=10`, `PASSWORD_RESET_ACCOUNT_MAX_REQUESTS=5`, `PASSWORD_RESET_SUBMIT_IP_MAX_REQUESTS=10`, `PASSWORD_RESET_RATE_LIMIT_WINDOW_MINUTES=15`, `PASSWORD_RESET_CLEANUP_ENABLED=true`, `PASSWORD_RESET_CLEANUP_RETENTION_MINUTES=60`, `PASSWORD_RESET_CLEANUP_BATCH_SIZE=500`, `PASSWORD_RESET_CLEANUP_INTERVAL_MS=3600000`, `PASSWORD_RESET_CLEANUP_INITIAL_DELAY_MS=60000`.

In `prod` mode:
- Flyway runs migrations from `src/main/resources/db/migration` (`V1__init_schema.sql`, `V2__persistent_logins.sql`, `V3__group_management_v2.sql`, `V4__external_auth_identities.sql`, `V5__password_reset_tokens.sql`, `V6__user_session_version.sql`).
- `fairshare.password-reset.require-https=true` and `fairshare.email.require-https-base-url=true` reject insecure `http://` overrides at startup.
- Hibernate runs with `ddl-auto=validate` and `show-sql=false`.
- H2 console is disabled, error stack traces/messages are suppressed, and session cookies enforce `HttpOnly`, `Secure`, and `SameSite=Lax`.
- `server.forward-headers-strategy=native` restricts `X-Forwarded-*` trust to internal reverse-proxy IPs.
- Automatic live updates: authenticated read-only ETag/304 polling (`GET /groups/{id}/live` every 5s, `GET /dashboard/live` & `GET /groups/live` every 15s) pauses when the tab is hidden, refreshes on tab focus, and backs off exponentially on errors.
- Health check endpoint: `GET /health`.

## Deploying on Render + Neon PostgreSQL

1. **Create a Neon PostgreSQL database:**
   - Create a project and database (e.g. `fairshare`) in Neon.
   - Note the host, database name, username, and password.
   - Construct the JDBC URL with full TLS certificate + hostname verification (Neon uses public CA certificates included in the Java 21 truststore):
     `jdbc:postgresql://<neon-host>/fairshare?sslmode=verify-full`
   - Production uses a compact HikariCP pool (`maximum-pool-size=5`, `minimum-idle=1`, `connection-timeout=20000`) and caps container JVM memory (`-Xms128m -Xmx256m -XX:MaxMetaspaceSize=128m`) for Render's 512 MB RAM tier.
2. **Create a Render Web Service:**
   - Connect your Git repository and select **Docker** as the runtime (uses the root `Dockerfile`).
   - Set **Health Check Path** to `/health`.
   - Add the required environment variables listed above in the Render dashboard (`SPRING_PROFILES_ACTIVE=prod`, `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `SESSION_COOKIE_SECURE=true`).
   - Deploy. Render terminates TLS at the edge and forwards HTTPS traffic to the container port.

## Docker Startup (Local / Self-Hosted)

```bash
docker build -t fairshare:latest .
docker run -d --name fairshare \
  -p 8080:8080 \
  --env-file .env \
  fairshare:latest
```

## Optional Google OAuth 2.0 / OpenID Connect Setup

Google Sign-In is enabled automatically when both `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` are set. When omitted, FairShare runs with email/password authentication only.

1. In [Google Cloud Console](https://console.cloud.google.com/), select or create a project and configure the **OAuth consent screen** (External, scopes: `openid`, `email`, `profile`).
2. Under **Credentials -> Create Credentials -> OAuth client ID** (Application type: **Web application**), add Authorized redirect URIs:
   - Local development: `http://localhost:8080/login/oauth2/code/google`
   - Production (Render): `https://<your-render-domain>/login/oauth2/code/google`
3. Set `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` in your environment (or Render dashboard).
4. Existing password users are never auto-linked by email; they can log in with their password and link Google from **Settings** after confirming their current password.

## Optional Transactional Email (Brevo v3 HTTPS API)

Transactional email delivery is disabled by default (`EMAIL_ENABLED=false`, backed by `NoOpEmailService`).

To enable email delivery via Brevo:
1. Verify a sender address/domain in Brevo and create a Brevo v3 API key.
2. Set the environment variables:
   - `EMAIL_ENABLED=true`
   - `BREVO_API_KEY=<your-brevo-api-key>`
   - `EMAIL_FROM_ADDRESS=<verified-sender-email>`
   - `EMAIL_FROM_NAME=FairShare` (optional; defaults to `FairShare`)
3. If `EMAIL_ENABLED=true` and `BREVO_API_KEY` or `EMAIL_FROM_ADDRESS` is missing, the application fails fast at startup.
4. When email is enabled, explicit password and Google sign-ins asynchronously send a security notification (`New sign-in to your FairShare account`); remember-me restorations, failed logins, account linking, polling, and logouts do not trigger notifications.

## Security & Operational Notes (Password Recovery)

Public password recovery routes (`/forgot-password`, `/forgot-password/sent`, `/reset-password`) enforce CSRF, `Cache-Control: no-store`, `Referrer-Policy: no-referrer`, bounded IP/account rate limiting, and PRG generic confirmations. Before deploying to production, note these requirements and remaining limitations:

- **PostgreSQL verification required:** Flyway migrations (`V1`–`V6`), `ddl-auto=validate`, `SELECT ... FOR UPDATE` locking, JPQL updates/deletes, and bounded token cleanup have only been tested on H2 in-memory databases; verify against an actual PostgreSQL (Neon) instance before launch.
- **Reverse-proxy IP handling on Render:** Production trusts `X-Forwarded-For`/`X-Forwarded-Proto` only from Tomcat's default internal proxy IPs (`server.forward-headers-strategy=native`). Confirm `request.getRemoteAddr()` and `request.isSecure()` behind Render's actual proxy chain (including whether CGNAT `100.64.0.0/10` appears); never widen `internal-proxies` to trust arbitrary addresses.
- **Production logging:** Keep `INFO`/`WARN` logging in production; avoid `DEBUG`/`TRACE` on Spring Security and `RestClient` packages.
- **Single-instance in-memory state:** Auth and password-reset rate limiters, `SessionRegistry`, and queued unsent emails live in memory and reset on Render sleep/restart. The limiters bound memory strictly at 10,000 keys per map and fail closed if all slots are actively blocked.
- **Residual risks & trade-offs:**
  - Account-enumeration timing differences from DB write paths remain (no artificial sleeps or dummy DB writes are used, avoiding HikariCP pool/thread exhaustion and Neon compute waste).
  - Strict atomic remember-me token rotation protects against stolen-token racing, but two simultaneous requests carrying the exact same pre-rotation cookie (e.g., two browser tabs opening right after session expiry) can trigger `CookieTheftException` and revoke that user's persistent tokens.
  - Distributed requests from many IPs can still consume Brevo free-tier daily email quotas (~300/day).
