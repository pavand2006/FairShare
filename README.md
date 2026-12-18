# FairShare (V1.1)

FairShare is a full-stack shared expense management web application built with Java 21, Spring Boot 4.1.3, Thymeleaf, Spring Security 7.1.3, Spring Data JPA, H2 (local development/testing), and PostgreSQL with Flyway (production).

> **Important:** FairShare tracks shared expenses, member balances, simplified repayment suggestions, and manually recorded settlements. It does **not** process, hold, or transfer actual money.

## Live Demo

- **Production URL:** [https://fairshare-v11.onrender.com](https://fairshare-v11.onrender.com)
- **Cold-Start Notice:** FairShare is hosted on Render's free tier. After periods of inactivity, the container sleeps and the first request can take 30–60 seconds to wake up.

## Problem Statement

Splitting bills across trips, roommates, and group events quickly becomes error-prone when tracked in spreadsheets or chat threads. Manual settlement often results in redundant pairwise payments (A pays B, B pays C, C pays A). FairShare centralizes shared expense ledgers, computes exact per-member balances in INR (`₹`) using fixed-scale decimal arithmetic, simplifies group debts into minimal transfers, and keeps group views synchronized across members.

## Key Features

- **Traditional Registration & Authentication:** Email/password registration with email normalization, validation, BCrypt hashing, and session-based login.
- **Google OAuth 2.0 / OpenID Connect:** Optional `Continue with Google` sign-in (`openid`, `profile`, `email`) with verified-email enforcement, Google `sub` mapping, and explicit password-verified linking/unlinking in `/settings`.
- **Persistent Login:** Optional 30-day `remember-me` authentication backed by rotating database tokens (`persistent_logins`) and `HttpOnly`/`SameSite=Lax`/`Secure` cookies.
- **Login Notification Emails:** Asynchronous security notification emails sent via the Brevo v3 HTTPS API on explicit password and Google sign-ins (disabled by default via `EMAIL_ENABLED=false`).
- **Password Recovery:** Public `/forgot-password` and `/reset-password` flow using 256-bit `SecureRandom` tokens (stored as SHA-256 hashes, 15-minute TTL, single-use atomic consumption) and cross-session invalidation via `users.session_version`.
- **Group Creation & Invitation Codes:** Create groups (`ExpenseGroup`) with `SecureRandom` invite codes and join existing groups.
- **Member Management & Ownership Transfer:** Owner-only group soft deletion (when all balances are `₹0.00`), member leave (`INACTIVE` status preserving financial history) with safe rejoin, and atomic ownership transfer.
- **Equal & Custom Expense Splitting:** `EQUAL` splits with deterministic remainder distribution and `CUSTOM` splits with strict server-side sum and precision validation.
- **Balance Calculation:** Computes per-member net balances (`totalPaid - totalOwed + settlementsSent - settlementsReceived`) and dashboard receivable/owed totals.
- **Debt Simplification:** Deterministic minimal-transfer repayment suggestions using two `PriorityQueue`s.
- **Settlement Recording:** Logs manual repayments (Cash, UPI, Bank Transfer, Card, Other) with `PESSIMISTIC_WRITE` group locking, balance revalidation, and database-backed idempotency keys.
- **Automatic Live Synchronization:** Periodic HTTP polling (`ETag` / `304 Not Modified`) updating group details (every 5s) and dashboard/group lists (every 15s) without WebSockets.
- **PostgreSQL Persistence & Flyway Migrations:** Versioned schema migrations `V1`–`V6` with Hibernate `ddl-auto=validate` in production.
- **Privacy Policy & Terms of Service:** Public `/privacy` and `/terms` pages linked from the landing, login, and registration pages.

## Application Screenshots

### Public & Authentication

**Landing Page (`/`)**

![FairShare landing page](docs/screenshots/landing-page.png)

**Login Page (`/login`)** — Email/password sign-in, 30-day persistent login option, password recovery link, Google Sign-In, and legal links.

![FairShare login page](docs/screenshots/login-page.png)

### Dashboard & Groups

**Empty Dashboard (`/dashboard`)** — Initial `₹0.00` balance snapshot, empty groups card, and empty recent activity state.

![FairShare empty dashboard](docs/screenshots/dashboard-empty.png)

**Empty Groups List (`/groups`)** — Group directory empty state with Create Group and Join Group actions.

![FairShare empty groups page](docs/screenshots/groups-empty.png)

**Group Detail & Member Balances (`/groups/{id}`)** — *Goa trip* overview with masked invitation code, members, member balances, and suggested settlements.

![FairShare group detail and member balances](docs/screenshots/group-detail-balances.png)

### Expenses & Settlements

**Equal-Split Expense Form (`/groups/{id}/expenses/new`)** — Recording an equal-split group expense (*Dinner*, `₹600`, Food).

![FairShare equal-split expense form](docs/screenshots/expense-equal-split.png)

**Expenses & Settlement History (`/groups/{id}`)** — Group detail lower section showing Suggested Settlements, empty Settlement History (*No recorded payments yet*), the recorded equal-split *Dinner* (`₹600.00`) expense, and owner-only Group Settings.

![FairShare group expenses and settlement history](docs/screenshots/group-expenses-and-settlement-history.png)

### Account Settings & Mobile View

**Account Settings (`/settings`)** — Profile details and password-verified Google Sign-In linking.

![FairShare account settings](docs/screenshots/account-settings.png)

**Mobile Landing View (`/`)** — Responsive mobile layout on `fairshare-v11.onrender.com`.

<img src="docs/screenshots/mobile-landing.png" alt="FairShare mobile landing page" width="320" />

## Technology Stack

| Layer | Technology |
|---|---|
| Language | Java 21 |
| Framework | Spring Boot 4.1.3 (`spring-boot-starter-webmvc`, `thymeleaf`, `data-jpa`, `validation`, `security`, `oauth2-client`, `flyway`) |
| Security | Spring Security 7.1.3 |
| View Layer | Thymeleaf, HTML5, CSS3, Vanilla JavaScript |
| Database (Dev / Test) | H2 (file-based `./data/fairshare` for `dev`; in-memory for automated tests) |
| Database (Production) | PostgreSQL 17 (Neon) + Flyway (`flyway-database-postgresql`) |
| Email Delivery | Brevo v3 HTTPS API via Spring `RestClient` (optional) |
| Build & Runtime | Maven Wrapper (`./mvnw`), Docker (Eclipse Temurin 21 JDK/JRE) |

## System Architecture

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for detailed component and request-flow documentation.

```mermaid
flowchart LR
    Browser["Browser (Thymeleaf + Vanilla JS)"] -->|HTTPS| Proxy["Render Reverse Proxy"]
    Proxy -->|HTTP + X-Forwarded-*| Security["Spring Security Filters"]
    Security --> MVC["Spring MVC Controllers"]
    MVC --> Services["Transactional Services"]
    Services --> JPA["Spring Data JPA"]
    JPA --> DB[("PostgreSQL (prod) / H2 (dev)")]
    Security -.->|OIDC| Google["Google OAuth 2.0"]
    Services -.->|Async HTTPS| Brevo["Brevo v3 API"]
```

## Database ER Diagram

See [docs/DATABASE.md](docs/DATABASE.md) for full column definitions, constraints, indexes, and Flyway migration history (`V1`–`V6`).

```mermaid
erDiagram
    users ||--o{ expense_groups : creates
    users ||--o{ group_members : joins
    expense_groups ||--o{ group_members : has
    expense_groups ||--o{ expenses : contains
    users ||--o{ expenses : pays
    expenses ||--o{ expense_splits : splits
    users ||--o{ expense_splits : owes
    expense_groups ||--o{ settlements : tracks
    users ||--o{ settlements : sends
    users ||--o{ settlements : receives
    users ||--o{ external_identities : links
    users ||--o{ password_reset_tokens : requests
```

## Expense Splitting & Debt Simplification Algorithms

- **Equal Splitting (`ExpenseService.calculateEqualShares`):**
  - Uses `BigDecimal` at scale `2`.
  - Computes `baseShare = totalAmount.divide(count, 2, RoundingMode.DOWN)` and `remainderPaise = totalAmount - (baseShare * count)`.
  - Distributes `₹0.01` to each of the first `remainderPaise` participants sorted by ascending `userId` so shares always sum exactly to `totalAmount`.
- **Custom Splitting:**
  - Validates that every selected participant has a non-negative scale-2 share, no duplicate participants exist, and the sum of shares equals the expense total exactly.
- **Debt Simplification (`DebtSimplificationService.simplifyBalances`):**
  - Asserts the group net balance sum is `0.00`.
  - Places debtors (`net < 0`) and creditors (`net > 0`) into two max-heaps (`PriorityQueue`) ordered by absolute amount descending, then ascending `userId`.
  - Repeatedly matches the largest debtor and largest creditor for `min(debt, credit)` until all balances settle.

## Authentication & Security Architecture

See [docs/SECURITY.md](docs/SECURITY.md) for the complete security design. Key controls include:

- **BCrypt & Password Policy:** 8–72 characters and max 72 UTF-8 bytes enforced consistently across registration and password reset.
- **Session & Remember-Me Revocation:** `users.session_version` is checked by `SessionVersionValidationFilter` and incremented on password reset, invalidating stale sessions and remember-me tokens.
- **No Email Auto-Linking:** Google OAuth accounts are matched by `(provider, sub)` only; existing password users must authenticate with their password in `/settings` to link Google.
- **Rate Limiting:** In-memory IP and account rate limiters (`AuthRateLimitFilter`, `PasswordResetRateLimiter`) bounded at `10,000` keys per map with fail-closed behavior.
- **HTTP & Recovery Headers:** CSRF protection on all state-changing `POST`s, strict `Content-Security-Policy` (`default-src 'self'`), `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy`, plus `Cache-Control: no-store` and `Referrer-Policy: no-referrer` on password recovery routes.

## Project Directory Structure

```text
FairShare/
├── Dockerfile
├── pom.xml
├── docs/
│   ├── ARCHITECTURE.md
│   ├── DATABASE.md
│   ├── SECURITY.md
│   └── screenshots/
│       └── README.md
└── src/
    ├── main/
    │   ├── java/com/fairshare/
    │   │   ├── config/          # Security, OAuth, Email, PasswordReset, Dev H2 init
    │   │   ├── controller/      # MVC controllers, LiveSync, Health
    │   │   ├── dto/             # Form requests & immutable view records
    │   │   ├── model/           # JPA entities & enums
    │   │   ├── repository/      # Spring Data JPA repositories & PESSIMISTIC_WRITE queries
    │   │   ├── security/        # Filters, rate limiters, OIDC & remember-me handlers
    │   │   └── service/         # Business logic, algorithms, email, exceptions
    │   └── resources/
    │       ├── application*.properties
    │       ├── db/migration/    # Flyway V1..V6 SQL migrations
    │       ├── static/          # CSS, JS (app.js), favicon.svg
    │       └── templates/       # Thymeleaf views & layout fragments
    └── test/
        └── java/com/fairshare/  # Integration & security regression tests
```

## Local Installation & Running

### Prerequisites
- Java 21 JDK
- Maven Wrapper (`./mvnw`, included in repository)

### Run Locally (`dev` profile with file-based H2)

```bash
git clone https://github.com/pavand2006/FairShare.git
cd FairShare
./mvnw spring-boot:run
```

The app starts at `http://localhost:8080` using `./data/fairshare` (H2). Google OAuth and Brevo email delivery are disabled unless configured.

## Environment Variable Reference

Never commit real secrets. Production requires `SPRING_PROFILES_ACTIVE=prod`.

| Variable | Required in `prod` | Default / Example | Purpose |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | Yes | `prod` | Active Spring profile (`dev` by default locally) |
| `PORT` | No (Render sets it) | `8080` | HTTP server port |
| `SPRING_DATASOURCE_URL` | Yes | `jdbc:postgresql://<host>/<db>?sslmode=verify-full` | PostgreSQL JDBC URL with TLS verification |
| `SPRING_DATASOURCE_USERNAME` | Yes | `<db-username>` | PostgreSQL username |
| `SPRING_DATASOURCE_PASSWORD` | Yes | `<db-password>` | PostgreSQL password |
| `REMEMBER_ME_KEY` | Yes | `<random-secret>` | Signing key for persistent remember-me cookies |
| `APP_BASE_URL` | Yes | `https://<your-domain>` | Canonical HTTPS origin for password reset links |
| `SESSION_COOKIE_SECURE` | No | `true` | Enforce `Secure` flag on session/remember-me cookies |
| `GOOGLE_CLIENT_ID` | No | `<google-oauth-client-id>` | Enables Google Sign-In when paired with secret |
| `GOOGLE_CLIENT_SECRET` | No | `<google-oauth-client-secret>` | Google OAuth client secret |
| `EMAIL_ENABLED` | No | `false` | Enables Brevo email delivery when `true` |
| `BREVO_API_KEY` | If `EMAIL_ENABLED=true` | `<brevo-api-key>` | Brevo v3 API key |
| `EMAIL_FROM_ADDRESS` | If `EMAIL_ENABLED=true` | `<verified-sender-email>` | Verified Brevo sender address |
| `EMAIL_FROM_NAME` | No | `FairShare` | Sender display name |

## Testing & Verification

Run the default H2 regression suite (isolated from external DB, OAuth, and Brevo environment variables via `pom.xml` Surefire configuration):

```bash
./mvnw test
```

Package the executable JAR:

```bash
./mvnw package
```

### Verified Test Results
- **Default H2 Suite (`./mvnw package`):** `Tests run: 129, Failures: 0, Errors: 0, Skipped: 6`.
  - **123 H2 integration & security tests passed** covering auth, registration, Google OAuth, persistent login, password reset security & web flow, group management V2, expenses/splits, balances, debt simplification, settlements, Live Sync, email service isolation, and legal pages.
  - **6 tests skipped** (`PostgresConcurrencyIntegrationTests`), which are opt-in and require `-Dfairshare.postgres.test.enabled=true` with a dedicated test PostgreSQL instance.
- **Separately Verified PostgreSQL Concurrency Suite:** The 6 opt-in tests in `PostgresConcurrencyIntegrationTests` were previously executed and passed in a separate targeted run against a disposable local Docker PostgreSQL 17.12 container (commit `d07d373`), covering concurrent password reset consumption/issuance, remember-me rotation and theft revocation, reset vs remember-me creation race, idempotent settlement concurrency, ownership transfer race, and concurrent first-time Google OAuth registration. They are not executed during default H2 builds unless `-Dfairshare.postgres.test.enabled=true` is explicitly enabled.

## Docker & Cloud Deployment

Build and run the multi-stage non-root container (`Dockerfile`):

```bash
docker build -t fairshare:latest .
docker run -d --name fairshare -p 8080:8080 --env-file .env fairshare:latest
```

Production deployment uses:
- **Render (Docker Web Service, 512 MB RAM tier):** Non-root `fairshare` user, JVM memory capped (`-Xms128m -Xmx256m -XX:MaxMetaspaceSize=128m`), health check at `GET /health`.
- **Neon PostgreSQL 17:** Connection pool tuned (`maximum-pool-size=5`, `minimum-idle=1`), `sslmode=verify-full`, Flyway `V1`–`V6`, and `ddl-auto=validate`.

## Known Limitations

- **Render Free-Tier Cold Starts:** Container sleeps when idle; initial requests incur startup latency and in-memory state (rate limiters, `SessionRegistry`, queued unsent emails) resets on sleep/restart.
- **Periodic Polling (Not WebSockets):** Live Sync polls every 5s/15s via `ETag` rather than pushing updates over WebSockets.
- **No Actual Payment Processing:** Settlement entries record manual off-platform repayments only.
- **Google OAuth Testing Mode:** `GoogleOAuthConfig.java` requests only basic `openid`, `profile`, and `email` scopes. While the Google Cloud OAuth consent screen remains in Testing mode with formal OAuth publishing and verification deferred, basic Google Sign-In has been successfully tested with an unlisted user; email/password registration and login also remain available.
- **Email Deliverability & Quota:** Transactional emails rely on Brevo free-tier quotas and sender domain reputation.
- **Unresolved Production Proxy Verification:** Tomcat `server.forward-headers-strategy=native` restricts `X-Forwarded-*` trust to default internal proxy IPs; exact `request.getRemoteAddr()` and `request.isSecure()` behavior behind Render's proxy chain must be verified in the live environment.
- **No Self-Service Deletion / Export & No Formal Audit:** Automated account deletion/data export is not implemented in the UI, and no third-party security audit or regulatory compliance certification is claimed.

## Privacy Policy & Terms of Service

- **Privacy Policy:** [https://fairshare-v11.onrender.com/privacy](https://fairshare-v11.onrender.com/privacy) ([privacy.html](file:///Users/pavan/FairShare/src/main/resources/templates/privacy.html))
- **Terms of Service:** [https://fairshare-v11.onrender.com/terms](https://fairshare-v11.onrender.com/terms) ([terms.html](file:///Users/pavan/FairShare/src/main/resources/templates/terms.html))

## Developer & Support

- **Developer:** Pavan D
- **GitHub:** [https://github.com/pavand2006/FairShare](https://github.com/pavand2006/FairShare)
- **Support & Privacy Contact:** [fairshare1912@gmail.com](mailto:fairshare1912@gmail.com)
