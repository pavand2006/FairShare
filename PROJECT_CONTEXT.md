# FairShare — Project Context

## Tech Stack
- **Language:** Java 21
- **Framework:** Spring Boot 3.4.3
- **Build Tool:** Maven Wrapper (`./mvnw`)
- **Frontend:** HTML, CSS, JavaScript, Thymeleaf
- **Persistence:** Spring Data JPA + H2 file-based database (`./data/fairshare`)
- **Validation:** Jakarta Validation (`spring-boot-starter-validation`)

## Architecture
- **Package root:** `com.fairshare`
- **Layered Spring MVC + Server-Side Rendering (Thymeleaf):**
  - `com.fairshare.controller` — Spring MVC controllers returning Thymeleaf views (`index.html`).
  - `src/main/resources/templates` — Thymeleaf HTML templates.
  - `src/main/resources/static` — Static CSS (`css/style.css`) and JavaScript (`js/app.js`).
  - `src/main/resources/application.properties` — App, JPA, and persistent H2 configuration.
  - Future packages (`model`, `repository`, `service`, `dto`) will be added as features are implemented.

## Current Progress
- Initialized Spring Boot 3.4.3 project with Java 21 and Maven Wrapper.
- Configured persistent file-based H2 database (`jdbc:h2:file:./data/fairshare`).
- Added `HomeController` serving `/` with `templates/index.html` ("FairShare — Split expenses, not friendships.").
- Configured `.gitignore` and `PROJECT_CONTEXT.md`.
- Verified build, startup, and `GET /` returning HTTP 200.

## Development Rules
- Stick to the approved stack: Java 21, Spring Boot 3.x, Thymeleaf, HTML/CSS/JS, Spring Data JPA, H2, Jakarta Validation.
- Do not introduce MySQL, React, or Node.js.
- Keep dependencies minimal; avoid unnecessary files or premature abstractions.
- Implement features incrementally and verify with builds/tests and live HTTP checks.
