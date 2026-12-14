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
  - `com.fairshare.config` — `SecurityConfig` (session auth, BCrypt `PasswordEncoder`, CSRF enabled, protected `/dashboard` and `/groups/**`).
  - `com.fairshare.controller` — `HomeController` (`/`), `AuthController` (`/login`, `/register`), `DashboardController` (`/dashboard`), `GroupController` (`/groups`, `/groups/new`, `/groups/join`, `/groups/{id}`).
  - `com.fairshare.dto` — `RegistrationRequest`, `CreateGroupRequest`, `JoinGroupRequest`, `GroupSummaryView`, `GroupMemberView`, `GroupDetailView`.
  - `com.fairshare.model` — `User` (`users`), `ExpenseGroup` (`expense_groups`), `GroupMember` (`group_members`), `GroupCategory`, `GroupRole`.
  - `com.fairshare.repository` — `UserRepository`, `ExpenseGroupRepository`, `GroupMemberRepository`.
  - `com.fairshare.security` — `FairShareUserDetails`.
  - `com.fairshare.service` — `UserService`, `GroupService`, and domain exceptions (`DuplicateEmailException`, `InvalidInviteCodeException`, `AlreadyGroupMemberException`, `GroupAccessDeniedException`, `GroupNotFoundException`).
  - `src/main/resources/templates` — `index.html`, `login.html`, `register.html`, `dashboard.html`, `fragments/layout.html`, and `groups/{list,create,join,detail}.html`.
  - `src/main/resources/static` — `css/style.css` (emerald-green, off-white, and charcoal fintech theme), `js/app.js` (mobile drawer & copy-invite-code).
  - `src/main/resources/application.properties` — App, JPA, persistent H2 config, H2 console disabled.

## Current Progress
- Stage 1 complete: Spring Boot 3.4.3, Java 21, Maven Wrapper, persistent H2, landing page.
- Stage 2 complete: Spring Security session-based authentication, registration with validation & duplicate email handling, email normalization, BCrypt password hashing, protected `/dashboard`, POST `/logout`, H2 console disabled, emerald-green responsive UI.
- Stage 3 complete: Responsive fintech dashboard UI with reusable Thymeleaf sidebar/header fragments, mobile drawer, zero-balance summary cards, disabled coming-soon actions, and empty states.
- Stage 4 complete: Group Management (`ExpenseGroup`, `GroupMember`, `SecureRandom` invite codes, transactional create/join, membership authorization, INR `₹` balance display, group listing/create/join/detail UI, copy invite code).

## Development Rules
- Stick to the approved stack: Java 21, Spring Boot 3.x, Thymeleaf, HTML/CSS/JS, Spring Data JPA, H2, Jakarta Validation.
- Do not introduce MySQL, React, or Node.js.
- Keep dependencies minimal; avoid unnecessary files or premature abstractions.
- Implement features incrementally and verify with builds/tests and live HTTP checks.
