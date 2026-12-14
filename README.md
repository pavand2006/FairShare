# FairShare

Shared expense management web application built with Java 21, Spring Boot 3.4, Thymeleaf, Spring Security, Spring Data JPA, H2 (dev), and PostgreSQL + Flyway (prod).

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

## Production Configuration (PostgreSQL + Flyway)

Set the `prod` profile and provide database credentials via environment variables (see `.env.example`):

```bash
export SPRING_PROFILES_ACTIVE=prod
export PORT=8080
export SPRING_DATASOURCE_URL=jdbc:postgresql://<host>:5432/fairshare
export SPRING_DATASOURCE_USERNAME=<db_user>
export SPRING_DATASOURCE_PASSWORD=<db_password>
export SESSION_COOKIE_SECURE=true
```

In `prod` mode:
- Flyway automatically runs migrations from `src/main/resources/db/migration` (`V1__init_schema.sql`).
- Hibernate runs with `ddl-auto=validate` and `show-sql=false`.
- H2 console is disabled, error stack traces/messages are suppressed, and session cookies enforce `HttpOnly`, `Secure`, and `SameSite=Lax`.
- Health check is available at `GET /health`.

## Docker Startup

Build and run with Docker:

```bash
docker build -t fairshare:latest .
docker run -d --name fairshare \
  -p 8080:8080 \
  --env-file .env \
  fairshare:latest
```
