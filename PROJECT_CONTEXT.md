# FairShare — Project Context

## Tech Stack
- **Language:** Java 21
- **Framework:** Spring Boot 4.1.3
- **Build Tool:** Maven Wrapper (`./mvnw`)
- **Frontend:** HTML, CSS, JavaScript, Thymeleaf
- **Persistence:** Spring Data JPA + H2 file-based database (`./data/fairshare`, `dev` profile) and PostgreSQL + Flyway (`prod` profile)
- **Security:** Spring Security 6 (session-based auth, BCrypt, CSRF enabled, strict CSP & security headers, session fixation migration, bounded auth rate limiting, H2 console disabled)
- **Validation:** Jakarta Validation (`spring-boot-starter-validation`)

## Architecture
- **Package root:** `com.fairshare`
- **Layered Spring MVC + Server-Side Rendering (Thymeleaf):**
  - `com.fairshare.config` — `SecurityConfig` (session auth, BCrypt `PasswordEncoder`, persistent 30-day remember-me, CSRF enabled, strict CSP & security headers, session fixation protection, `AuthRateLimitFilter`).
  - `com.fairshare.controller` — `HomeController` (`/`), `AuthController` (`/login`, `/register`), `DashboardController` (`/dashboard`), `GroupController` (`/groups/**`), `ExpenseController` (`/expenses/new`, `/groups/{groupId}/expenses/**`), `SettlementController` (`/groups/{groupId}/settlements/**`), `LiveSyncController` (`/dashboard/live`, `/groups/live`, `/groups/{id}/live`), `HealthController` (`/health`).
  - `com.fairshare.dto` — `RegistrationRequest`, `CreateGroupRequest`, `JoinGroupRequest`, `GroupSummaryView`, `GroupMemberView`, `GroupDetailView`, `ExpenseRequest`, `ExpenseSplitView`, `ExpenseView`, `MemberBalanceView`, `GroupBalanceSummary`, `DashboardBalanceSummary`, `SettlementSuggestion`, `SettlementRequest`, `SettlementView`, `RecentActivityItem`.
  - `com.fairshare.model` — `User` (`users`), `ExpenseGroup` (`expense_groups` with soft delete), `GroupMember` (`group_members` with `MembershipStatus`), `Expense` (`expenses`), `ExpenseSplit` (`expense_splits`), `Settlement` (`settlements` with `idempotency_key`), `PersistentLogin` (`persistent_logins`), `GroupCategory`, `GroupRole`, `MembershipStatus`, `ExpenseCategory`, `SplitMethod`, `PaymentMethod`.
  - `com.fairshare.repository` — `UserRepository`, `ExpenseGroupRepository` (with `PESSIMISTIC_WRITE` group-level locking), `GroupMemberRepository`, `ExpenseRepository`, `ExpenseSplitRepository`, `SettlementRepository`, `PersistentLoginRepository`.
  - `com.fairshare.security` — `FairShareUserDetails`, `AuthRateLimitFilter`, `JpaPersistentTokenRepository`.
  - `com.fairshare.service` — `UserService`, `GroupService`, `ExpenseService`, `BalanceService`, `DebtSimplificationService`, `SettlementService`, `ActivityService`, and domain exceptions.
  - `src/main/resources/templates` — `index.html` (full landing page), `login.html`, `register.html`, `dashboard.html`, `fragments/layout.html`, `groups/{list,create,join,detail}.html`, `expenses/{form,select-group}.html`, and `settlements/form.html`.
  - `src/main/resources/static` — `favicon.svg`, `css/style.css` (`#123D30` forest / `#16805D` emerald / `#E7F2EC` mint / `#F8FAF9` off-white / `#17221E` charcoal design system), `js/app.js` (mobile drawer, copy-invite-code, custom split preview, `data-confirm` handlers).
  - `src/main/resources/application*.properties` & `db/migration/V1__init_schema.sql` — `dev` (H2) and `prod` (PostgreSQL + Flyway + `ddl-auto=validate` + secure cookies + suppressed error details).

## Current Progress
- Stage 1 complete: Spring Boot 3.4.3, Java 21, Maven Wrapper, persistent H2, landing page.
- Stage 2 complete: Spring Security session-based authentication, registration with validation & duplicate email handling, email normalization, BCrypt password hashing, protected `/dashboard`, POST `/logout`, H2 console disabled, emerald-green responsive UI.
- Stage 3 complete: Responsive fintech dashboard UI with reusable Thymeleaf sidebar/header fragments, mobile drawer, zero-balance summary cards, disabled coming-soon actions, and empty states.
- Stage 4 complete: Group Management (`ExpenseGroup`, `GroupMember`, `SecureRandom` invite codes, transactional create/join, membership authorization, INR `₹` balance display, group listing/create/join/detail UI, copy invite code).
- Stage 5 complete: Expense Management (`Expense`, `ExpenseSplit`, `BigDecimal` scale-2 equal splitting with deterministic remainder distribution, add/edit/delete with creator/owner authorization, group selection from dashboard).
- Stage 6 complete: Custom Expense Splitting (`SplitMethod.EQUAL` / `CUSTOM`, server-side precision/sum/non-negative/duplicate validation, live unallocated preview) and Financial Balance Engine (`BalanceService` computing member net balances and dashboard receivable/owed/total aggregations from persisted expenses and splits).
- Stage 7 complete: Smart Debt Simplification (`DebtSimplificationService` using two `PriorityQueue`s with deterministic `userId` tie-breaking, `BigDecimal` arithmetic, zero-sum validation, dynamic Suggested Settlements UI on group details).
- Stage 8 complete: Payment Settlement Management (`Settlement`, `PaymentMethod`, `SettlementService` with `PESSIMISTIC_WRITE` group-level locking, suggestion revalidation, duplicate submission token protection, `BalanceService` updated with `settlementsSent - settlementsReceived`, recorder-only undo, Record Payment & Settlement History UI).
- Stage 9 complete: Premium UI & UX Polishing (forest/emerald/mint/off-white/charcoal design system, SVG favicon & inline icons, redesigned landing page, real dashboard Recent Activity feed via `ActivityService`, removal of unfinished coming-soon sidebar links, accessible focus states & reduced-motion support).
- Stage 10 complete: Production Readiness & Security Hardening (`dev`/`prod` profiles, PostgreSQL + Flyway `V1__init_schema.sql`, `ddl-auto=validate` in `prod`, DB-backed settlement idempotency, strict CSP & security headers, `AuthRateLimitFilter`, `/health` endpoint, multi-stage non-root `Dockerfile`, `.dockerignore`, `.env.example`, `README.md`).
- Stage 11A complete: Pre-deployment audit (verified PostgreSQL Flyway schema parity, `server.forward-headers-strategy=native` for trusted proxy IP handling, Render + Neon PostgreSQL deployment docs).
- Final Deployment Compatibility complete: Migrated to supported Spring Boot `4.1.3` (modularized starters `webmvc`, `flyway`, `webmvc-test`, `security-test`), tuned Dockerfile JVM memory (`-Xms128m -Xmx256m -XX:MaxMetaspaceSize=128m`) for Render 512 MB RAM, configured Neon-friendly HikariCP pool (`maximum-pool-size=5`), and documented `sslmode=verify-full` TLS verification.
- Stage 12 complete: Secure Persistent Login (DB-backed 30-day `PersistentTokenBasedRememberMeServices` via `JpaPersistentTokenRepository` & `V2__persistent_logins.sql`, `HttpOnly`/`Secure`/`SameSite=Lax` cookies, token rotation, logout revocation, externalized `REMEMBER_ME_KEY`, and `"Keep me signed in for 30 days"` login option).
- Stage 13 complete: Group Management V2 (`V3__group_management_v2.sql`, owner-only soft group deletion when all balances are zero, member leave with `INACTIVE` status & safe invite-code rejoin, atomic ownership transfer, inactive-member financial integrity guards, and Group Settings UI).
- Stage 14 complete: Automatic Live Updates (`LiveSyncController` with SHA-256 `ETag` / `304 Not Modified` read-only fragment endpoints, vanilla JS polling every 5s on group details and 15s on dashboard/groups list, `visibilitychange` pause/resume, exponential backoff, graceful 401/403/404 handling, and form-safe partial DOM updates).
- Stage 15 complete: Google OAuth 2.0 / OpenID Connect Authentication (`V4__external_auth_identities.sql` with nullable `users.password_hash` and `external_identities`, optional `GoogleOAuthConfig` via `GOOGLE_CLIENT_ID`/`GOOGLE_CLIENT_SECRET`, `FairShareOidcUserService` requiring verified email and mapping by Google `sub`, no email auto-linking, password-verified account linking/unlinking in `/settings`, and 30-day persistent remember-me consent integration).
- Stage 016.1 complete: Reusable Transactional Email Infrastructure (`EmailService`, `EmailMessage`, `EmailSendResult`, `EmailProperties`, `EmailConfig`, `NoOpEmailService` when `EMAIL_ENABLED=false`, and `BrevoEmailService` using Spring `RestClient` against Brevo v3 `/v3/smtp/email` with bounded timeouts, no automatic retries, sanitized logging, and fail-fast startup validation).
- Stage 016.2 complete: Asynchronous Login Security Email Notifications (`LoginNotificationService` with dedicated bounded `loginNotificationExecutor`, immutable `LoginNotificationEvent` snapshots, `PasswordAuthenticationSuccessHandler` & `OAuth2AuthenticationSuccessHandler` triggers for explicit password/Google sign-ins only, HTML-escaped emerald email template + plain-text fallback, and non-blocking failure/saturation isolation).

## Development Rules
- Stick to the approved stack: Java 21, Spring Boot 4.1.x, Thymeleaf, HTML/CSS/JS, Spring Data JPA, H2, PostgreSQL, Jakarta Validation.
- Do not introduce MySQL, React, or Node.js.
- Keep dependencies minimal; avoid unnecessary files or premature abstractions.
- Implement features incrementally and verify with builds/tests and live HTTP checks.
