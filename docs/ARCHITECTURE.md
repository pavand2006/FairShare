# FairShare V1.1 — Architecture

FairShare is a server-rendered Spring Boot web application for tracking shared group expenses, computing member balances, simplifying debts, and recording manual settlements.

## Architectural Style

- **Monolithic Layered MVC + Server-Side Rendering (SSR):** Requests flow through Spring Security filters to Spring MVC controllers, transactional service classes, Spring Data JPA repositories, and Thymeleaf HTML templates.
- **No Separate SPA / Frontend Build:** Client-side behavior uses vanilla JavaScript (`src/main/resources/static/js/app.js`) and CSS (`src/main/resources/static/css/style.css`) served directly by Spring Boot under a strict `Content-Security-Policy` (`default-src 'self'`).
- **Single-Instance Deployment Profile:** Designed for containerized execution on Render's 512 MB RAM tier paired with Neon serverless PostgreSQL.

## System Overview

```mermaid
flowchart TB
    Browser["User Browser (Thymeleaf + Vanilla JS)"]
    Proxy["Render Reverse Proxy (TLS Termination)"]
    Filters["Spring Security Filter Chain\n(Headers, Rate Limit, Session Version, Remember-Me, CSRF)"]
    Controllers["Spring MVC Controllers\n(Auth, PasswordReset, Dashboard, Group, Expense, Settlement, LiveSync, Settings, Legal, Health)"]
    Services["Domain Services\n(User, ExternalAuth, Group, Expense, Balance, DebtSimplification, Settlement, Activity, PasswordReset, LoginNotification)"]
    Repos["Spring Data JPA Repositories"]
    DB[("PostgreSQL (prod + Flyway V1-V6)\n/ H2 (dev)")]
    Google["Google OAuth 2.0 / OIDC"]
    Brevo["Brevo v3 HTTPS API\n(Async Executors)"]

    Browser -->|HTTPS| Proxy
    Proxy -->|HTTP + X-Forwarded-*| Filters
    Filters --> Controllers
    Controllers --> Services
    Services --> Repos
    Repos --> DB
    Filters -.->|OAuth2 / OIDC| Google
    Services -.->|Async RestClient| Brevo
```

## Package Structure (`com.fairshare`)

| Package | Responsibility |
|---|---|
| `com.fairshare.config` | Security filter chain, conditional Google OAuth client registration, email/Brevo `RestClient` & async executor, password reset properties & bounded cleanup scheduler, dev H2 schema compatibility initializer |
| `com.fairshare.controller` | Web endpoints for landing/legal pages (`HomeController`), auth (`AuthController`), password recovery (`PasswordResetController`), dashboard (`DashboardController`), groups (`GroupController`), expenses (`ExpenseController`), settlements (`SettlementController`), ETag polling (`LiveSyncController`), account settings/Google linking (`AccountSettingsController`), and DB health (`HealthController`) |
| `com.fairshare.dto` | Form-binding request objects with Jakarta Validation annotations and immutable view records |
| `com.fairshare.model` | JPA entities (`User`, `ExpenseGroup`, `GroupMember`, `Expense`, `ExpenseSplit`, `Settlement`, `PersistentLogin`, `ExternalIdentity`, `PasswordResetToken`) and domain enums |
| `com.fairshare.repository` | Spring Data JPA repositories including `PESSIMISTIC_WRITE` locking queries for concurrency-sensitive operations |
| `com.fairshare.security` | Custom `FairShareUserDetails`, bounded rate limiters (`AuthRateLimitFilter`, `PasswordResetRateLimiter`), `SessionVersionValidationFilter`, remember-me token rotation & theft recovery, OIDC user service, and login success/failure handlers |
| `com.fairshare.service` | Core business logic, financial calculations, debt simplification, transactional email dispatch, and domain exceptions |

## Core Workflows

### 1. Expense Splitting & Balance Calculation
- **Equal Split (`ExpenseService.calculateEqualShares`):** Divides `totalAmount` (scale 2) by `participantCount` using `RoundingMode.DOWN` to get the base share, then distributes any remainder paise (`₹0.01` increments) deterministically to the first participants sorted by `userId` ascending.
- **Custom Split:** Validates that each selected participant has a non-negative scale-2 share and that the sum equals the expense total exactly.
- **Balance Engine (`BalanceService`):** Computes each member's net balance from persisted records as:
  `netBalance = totalPaid - totalOwed + settlementsSent - settlementsReceived`

### 2. Debt Simplification (`DebtSimplificationService`)
- Verifies that all member net balances in a group sum to `0.00`.
- Loads debtors (`netBalance < 0`) and creditors (`netBalance > 0`) into two max-heaps (`PriorityQueue`) ordered by amount descending, breaking ties by ascending `userId`.
- Greedily matches the largest debtor with the largest creditor, emitting `min(debt, credit)` transfer suggestions until both heaps are empty.

### 3. Settlement Recording (`SettlementService`)
- FairShare **records** manual repayments (Cash, UPI, Bank Transfer, Card, Other) and does **not** process or transfer actual funds.
- Acquires a `PESSIMISTIC_WRITE` lock on the `ExpenseGroup` row, verifies active membership, revalidates the requested settlement against current balances/suggestions, and enforces idempotency via a unique `(group_id, from_user_id, idempotency_key)` constraint.

### 4. Automatic Live Synchronization (`LiveSyncController` + `app.js`)
- FairShare uses **periodic HTTP polling with ETag validation**, not WebSockets.
- `app.js` polls read-only fragment endpoints:
  - `GET /groups/{id}/live` every **5 seconds** on group detail pages.
  - `GET /dashboard/live` and `GET /groups/live` every **15 seconds** on dashboard and group list pages.
- Each endpoint computes a SHA-256 `ETag` over the serialized view state (including `currentUserRole` on group details so ownership transfers update management controls automatically) and returns `304 Not Modified` when unchanged, or a Thymeleaf HTML fragment with `Cache-Control: no-store` when updated.
- Polling pauses when `document.hidden` is true, resumes on `visibilitychange`, applies exponential backoff on transient failures, and redirects on `401`/`403`/`404`.

### 5. Asynchronous Transactional Email (`EmailConfig`, `BrevoEmailService`, `LoginNotificationService`, `PasswordResetService`)
- Disabled by default (`EMAIL_ENABLED=false`, wired to `NoOpEmailService`).
- When enabled (`EMAIL_ENABLED=true`), `BrevoEmailService` sends emails over HTTPS (`https://api.brevo.com/v3/smtp/email`) using Spring `RestClient` with 5s connect/read timeouts and no automatic retries.
- **Login notifications** run on a bounded `loginNotificationExecutor` (core 1, max 4, queue 32, `DiscardPolicy`) after explicit password or Google sign-ins.
- **Password reset emails** run on a bounded `passwordResetEmailExecutor` (core 2, max 2, queue 32, `AbortPolicy`) with pre-reserved capacity; rejected dispatches recover token state rather than leaving users locked out.
