# FairShare V1.1 — Security Architecture

FairShare uses Spring Security 7.1.3 with stateful server-side sessions, CSRF protection, strict security headers, and layered defenses for authentication, OAuth, persistent login, and password recovery.

## Authentication Mechanisms

1. **Email & Password:**
   - Email addresses are normalized (trimmed and lowercased) before lookup and storage.
   - Passwords are validated for 8–72 characters and a maximum of **72 UTF-8 bytes** (matching BCrypt's input limit) in `UserService`, then hashed with `BCryptPasswordEncoder`.
2. **Google OAuth 2.0 / OpenID Connect:**
   - Conditionally enabled in `GoogleOAuthConfig` only when `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` are both non-empty.
   - `FairShareOidcUserService` requests `openid`, `profile`, and `email` scopes, requires `email_verified == true`, and maps accounts by `(AuthProvider.GOOGLE, sub)` in `external_identities`.
   - **No automatic email linking:** An existing password account is never automatically linked to Google by matching email alone. Users must sign in with their password and explicitly link Google from `/settings` after confirming their current password.
3. **Persistent Login (Remember-Me):**
   - Optional 30-day `remember-me` cookie (`HttpOnly`, `SameSite=Lax`, `Secure` in `prod`) backed by `persistent_logins` (`JpaPersistentTokenRepository`) and signed with externalized `REMEMBER_ME_KEY`.
   - Implements rotating series/token pairs; token mismatches trigger `CookieTheftException`, revoking the user's persistent tokens and redirecting gracefully to `/login?rememberMeInvalid` via `RememberMeTheftExceptionFilter`.

## Password Recovery & Session Revocation

- **Token Generation & Storage:** `PasswordResetService` generates 256-bit `SecureRandom` URL-safe tokens, stores only their **SHA-256 hash** in `password_reset_tokens`, sets a 15-minute TTL, and invalidates prior active tokens for the user.
- **Atomic Consumption & Lock Ordering:** Reset submission acquires a `PESSIMISTIC_WRITE` lock on the `users` row, validates the password before consuming the token, marks `used_at`, increments `users.session_version`, expires active `SessionRegistry` sessions, and deletes `persistent_logins` rows.
- **Stale Auth Rejection:** `SessionVersionValidationFilter` checks the authenticated principal's `sessionVersion` against the persisted `users.session_version` on requests, immediately invalidating stale sessions and remember-me cookies after a password reset.
- **Recovery Headers:** `RecoverySecurityHeadersFilter` applies `Cache-Control: no-store` and `Referrer-Policy: no-referrer` to `/forgot-password`, `/forgot-password/sent`, and `/reset-password` (including redirects and error responses) to prevent token leakage via browser cache or `Referer` headers.
- **Bounded Cleanup:** Scheduled job prunes expired/used/invalidated tokens in bounded batches (default batch size 500, retention 60 minutes, hourly interval).

## Rate Limiting & Abuse Controls

All rate limiters run in-memory per application instance with a strict **10,000-key ceiling** (`MAX_TRACKED_KEYS = 10_000`) and fail closed (no `map.clear()` bypass):
- **`AuthRateLimitFilter`:** Limits `POST /login`, `POST /register`, and `POST /oauth2/google` by client IP (default: 20 requests / 60s).
- **`PasswordResetRateLimiter`:** Limits forgot-password requests per IP (default: 10 / 15m), per hashed email account (default: 5 / 15m), and reset-password form submissions per IP (default: 10 / 15m).

## HTTP Security Headers & Transport

Configured in `SecurityConfig`:
- **CSRF:** Enabled for all state-changing `POST` requests.
- **Content Security Policy (`CSP`):** `default-src 'self'; style-src 'self'; script-src 'self'; img-src 'self' data:; font-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self'` plus `form-action 'self'` (or `form-action 'self' https://accounts.google.com` when Google OAuth is enabled).
- **Other Headers:** `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy: camera=(), microphone=(), geolocation=()`.
- **Session Fixation:** `migrateSession()` on authentication.
- **Production Hardening (`application-prod.properties`):** H2 console disabled, `server.error.include-*` suppressed, `APP_BASE_URL` and Brevo base URL restricted to HTTPS at startup, and `server.forward-headers-strategy=native` enabled for reverse-proxy `X-Forwarded-For` / `X-Forwarded-Proto` handling.

## Known Security Limitations & Verification Notes

- **Reverse-Proxy IP Verification:** `server.forward-headers-strategy=native` relies on Tomcat's default `internal-proxies` regex. Exact `request.getRemoteAddr()` and `request.isSecure()` behavior behind Render's proxy chain must be verified in the live Render environment.
- **In-Memory State:** Rate-limit counters, `SessionRegistry`, and queued async emails live in memory and reset on Render container sleep or restart.
- **No Formal Audit / Compliance Claim:** While targeted security reviews and regression tests have been written, FairShare has not undergone a third-party penetration test or formal regulatory compliance certification.
