-- Stage 017.2.1: Persisted credential/session version to reject stale auth after password reset

ALTER TABLE users
    ADD COLUMN session_version BIGINT NOT NULL DEFAULT 0;
