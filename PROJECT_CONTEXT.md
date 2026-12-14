# FairShare — Project Context

## Tech Stack
- **Language:** Java 21
- **Framework:** Spring Boot 3.4.3
- **Build Tool:** Maven Wrapper (`./mvnw`)
- **Frontend:** HTML, CSS, JavaScript, Thymeleaf
- **Persistence:** Spring Data JPA + H2 file-based database (`./data/fairshare`)
- **Security:** Spring Security 6 (session-based auth, BCrypt, CSRF enabled, H2 console disabled)
- **Validation:** Jakarta Validation (`spring-boot-starter-validation`)

## Architecture
- **Package root:** `com.fairshare`
- **Layered Spring MVC + Server-Side Rendering (Thymeleaf):**
  - `com.fairshare.config` — `SecurityConfig` (session auth, BCrypt `PasswordEncoder`, CSRF enabled, protected `/dashboard`).
  - `com.fairshare.controller` — `HomeController` (`/`), `AuthController` (`/login`, `/register`), `DashboardController` (`/dashboard`).
  - `com.fairshare.dto` — `RegistrationRequest` with Jakarta Validation constraints.
  - `com.fairshare.model` — `User` entity (`users` table: `id`, `name`, `email`, `passwordHash`, `createdAt`).
  - `com.fairshare.repository` — `UserRepository` (`findByEmail`, `existsByEmail`).
  - `com.fairshare.security` — `FairShareUserDetails`.
  - `com.fairshare.service` — `UserService` (email normalization, BCrypt hashing, `UserDetailsService`) and `DuplicateEmailException`.
  - `src/main/resources/templates` — `index.html`, `login.html`, `register.html`, `dashboard.html`, and `fragments/layout.html` (reusable sidebar & header).
  - `src/main/resources/static` — `css/style.css` (emerald-green, off-white, and charcoal fintech theme), `js/app.js` (mobile navigation drawer).
  - `src/main/resources/application.properties` — App, JPA, persistent H2 config, H2 console disabled.

## Current Progress
- Stage 1 complete: Spring Boot 3.4.3, Java 21, Maven Wrapper, persistent H2, landing page.
- Stage 2 complete: Spring Security session-based authentication, registration with validation & duplicate email handling, email normalization, BCrypt password hashing, protected `/dashboard`, POST `/logout`, H2 console disabled, emerald-green responsive UI.
- Stage 3 complete: Responsive fintech dashboard UI with reusable Thymeleaf sidebar/header fragments, mobile drawer, zero-balance summary cards (`$0.00`), disabled coming-soon actions (`Create Group`, `Add Expense`), and empty states for Groups and Recent Activity.

## Development Rules
- Stick to the approved stack: Java 21, Spring Boot 3.x, Thymeleaf, HTML/CSS/JS, Spring Data JPA, H2, Jakarta Validation.
- Do not introduce MySQL, React, or Node.js.
- Keep dependencies minimal; avoid unnecessary files or premature abstractions.
- Implement features incrementally and verify with builds/tests and live HTTP checks.
