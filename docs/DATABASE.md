# FairShare V1.1 — Database Schema & Migrations

FairShare uses Spring Data JPA (`spring.jpa.open-in-view=false`) with:
- **Development (`dev` profile):** File-based H2 (`./data/fairshare`) with `spring.jpa.hibernate.ddl-auto=update` and Flyway disabled (`H2SchemaCompatibilityInitializer` handles compatibility for pre-existing local H2 files).
- **Production (`prod` profile):** PostgreSQL (Neon) with `spring.jpa.hibernate.ddl-auto=validate` and Flyway enabled (`classpath:db/migration`).

## Entity-Relationship Diagram

```mermaid
erDiagram
    users ||--o{ expense_groups : "creates (created_by)"
    users ||--o{ expense_groups : "soft-deletes (deleted_by)"
    users ||--o{ group_members : "joins"
    expense_groups ||--o{ group_members : "has"
    expense_groups ||--o{ expenses : "contains"
    users ||--o{ expenses : "pays (paid_by)"
    users ||--o{ expenses : "creates (created_by)"
    expenses ||--o{ expense_splits : "splits into"
    users ||--o{ expense_splits : "owes"
    expense_groups ||--o{ settlements : "records"
    users ||--o{ settlements : "sends (from_user_id)"
    users ||--o{ settlements : "receives (to_user_id)"
    users ||--o{ settlements : "logs (created_by)"
    users ||--o{ external_identities : "links"
    users ||--o{ password_reset_tokens : "requests"

    users {
        BIGINT id PK
        VARCHAR name
        VARCHAR email UK
        VARCHAR password_hash "nullable for OAuth-only users"
        BIGINT session_version "default 0"
        TIMESTAMPTZ created_at
    }

    expense_groups {
        BIGINT id PK
        VARCHAR name
        VARCHAR description
        VARCHAR category
        VARCHAR invite_code UK
        BIGINT created_by FK
        BOOLEAN deleted "default false"
        TIMESTAMPTZ deleted_at
        BIGINT deleted_by FK
        TIMESTAMPTZ created_at
    }

    group_members {
        BIGINT id PK
        BIGINT group_id FK
        BIGINT user_id FK
        VARCHAR role "OWNER | MEMBER"
        VARCHAR status "ACTIVE | INACTIVE"
        TIMESTAMPTZ joined_at
        TIMESTAMPTZ left_at
    }

    expenses {
        BIGINT id PK
        BIGINT group_id FK
        VARCHAR description
        NUMERIC amount "NUMERIC(12,2)"
        VARCHAR category
        VARCHAR split_method "EQUAL | CUSTOM"
        BIGINT paid_by FK
        BIGINT created_by FK
        DATE expense_date
        TIMESTAMPTZ created_at
        TIMESTAMPTZ updated_at
    }

    expense_splits {
        BIGINT id PK
        BIGINT expense_id FK
        BIGINT user_id FK
        NUMERIC share_amount "NUMERIC(12,2)"
    }

    settlements {
        BIGINT id PK
        BIGINT group_id FK
        BIGINT from_user_id FK
        BIGINT to_user_id FK
        NUMERIC amount "NUMERIC(12,2)"
        VARCHAR payment_method
        DATE payment_date
        VARCHAR note
        VARCHAR idempotency_key
        BIGINT created_by FK
        TIMESTAMPTZ created_at
    }

    persistent_logins {
        VARCHAR series PK
        VARCHAR username
        VARCHAR token
        TIMESTAMPTZ last_used
    }

    external_identities {
        BIGINT id PK
        BIGINT user_id FK
        VARCHAR provider "GOOGLE"
        VARCHAR provider_subject
        VARCHAR provider_email
        TIMESTAMPTZ created_at
    }

    password_reset_tokens {
        BIGINT id PK
        BIGINT user_id FK
        VARCHAR token_hash UK
        TIMESTAMPTZ created_at
        TIMESTAMPTZ expires_at
        TIMESTAMPTZ used_at
        TIMESTAMPTZ invalidated_at
    }
```

## Flyway Migration History (`src/main/resources/db/migration`)

| Migration | Purpose |
|---|---|
| `V1__init_schema.sql` | Core tables: `users`, `expense_groups`, `group_members`, `expenses`, `expense_splits`, `settlements`, foreign keys, unique constraints (`uk_users_email`, `uk_expense_groups_invite_code`, `uk_group_member`, `uk_expense_split_user`, `uk_settlement_idempotency`), and query indexes |
| `V2__persistent_logins.sql` | Creates `persistent_logins` table and `idx_persistent_logins_username` for Spring Security 30-day rotating remember-me tokens |
| `V3__group_management_v2.sql` | Adds soft-delete columns (`deleted`, `deleted_at`, `deleted_by`) to `expense_groups` and membership lifecycle columns (`status`, `left_at`) to `group_members` |
| `V4__external_auth_identities.sql` | Makes `users.password_hash` nullable for Google-only users and creates `external_identities` with unique constraints on `(provider, provider_subject)` and `(user_id, provider)` |
| `V5__password_reset_tokens.sql` | Creates `password_reset_tokens` storing 64-char SHA-256 token hashes (`uk_password_reset_tokens_hash`), expiry, usage, and invalidation timestamps |
| `V6__user_session_version.sql` | Adds `users.session_version` (`BIGINT NOT NULL DEFAULT 0`) to invalidate stale sessions and remember-me auth after password resets |

## Concurrency & Financial Integrity Design

- **Monetary Precision:** All monetary amounts use `NUMERIC(12, 2)` mapped to `BigDecimal` (never floating-point `double`/`float`).
- **Group-Level Pessimistic Locking:** `ExpenseGroupRepository` provides `SELECT ... FOR UPDATE` (`PESSIMISTIC_WRITE`) locking for group mutations, membership changes, ownership transfers, group soft deletion, and settlement creation.
- **Financial Record Preservation:** Leaving a group marks `group_members.status = 'INACTIVE'` rather than deleting historical expenses or splits, and deleting a group marks `expense_groups.deleted = true` only when all member balances equal `₹0.00`.
- **Settlement Idempotency:** Unique constraint `uk_settlement_idempotency (group_id, from_user_id, idempotency_key)` prevents duplicate settlement creation on double-submissions or retries.
- **PostgreSQL Transaction Recovery:** First-time Google OAuth registration isolates conflict-recovery reads in separate transactions so a `DataIntegrityViolationException` does not leave a PostgreSQL transaction in an aborted state.
