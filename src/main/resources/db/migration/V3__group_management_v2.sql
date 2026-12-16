-- Stage 13: Group Management V2 (soft delete, inactive memberships, ownership transfer)

ALTER TABLE expense_groups
    ADD COLUMN deleted BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN deleted_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN deleted_by BIGINT;

ALTER TABLE expense_groups
    ADD CONSTRAINT fk_expense_groups_deleted_by FOREIGN KEY (deleted_by) REFERENCES users(id);

CREATE INDEX idx_expense_groups_deleted ON expense_groups (deleted);

ALTER TABLE group_members
    ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN left_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX idx_group_members_user_status ON group_members (user_id, status);
