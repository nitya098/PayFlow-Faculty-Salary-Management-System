-- PayFlow V5: salary slips, notifications and audit logs (DATABASE_DESIGN v3.3, 6.7, 7 and 8).
-- 3 tables. Common to MySQL 8 and H2 (MySQL mode).

CREATE TABLE salary_slips (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    entitlement_id  BIGINT      NOT NULL,
    attempt_id      BIGINT      NOT NULL,
    slip_number     VARCHAR(40) NOT NULL,
    pdf_content     MEDIUMBLOB  NOT NULL,
    pdf_sha256      CHAR(64)    NOT NULL,
    generated_at    DATETIME(6) NOT NULL,
    CONSTRAINT uk_salary_slips_entitlement UNIQUE (entitlement_id),
    CONSTRAINT uk_salary_slips_attempt UNIQUE (attempt_id),
    CONSTRAINT uk_salary_slips_slip_number UNIQUE (slip_number),
    CONSTRAINT fk_salary_slips_entitlement FOREIGN KEY (entitlement_id) REFERENCES payroll_entitlements (id),
    CONSTRAINT fk_salary_slips_attempt FOREIGN KEY (attempt_id) REFERENCES payroll_attempts (id)
);

CREATE TABLE notifications (
    id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
    recipient_user_id    BIGINT       NOT NULL,
    type                 VARCHAR(40)  NOT NULL,
    title                VARCHAR(150) NOT NULL,
    message              VARCHAR(500) NOT NULL,
    link_path            VARCHAR(255) NULL,
    related_entity_type  VARCHAR(40)  NULL,
    related_entity_id    BIGINT       NULL,
    is_read              BOOLEAN      NOT NULL DEFAULT FALSE,
    read_at              DATETIME(6)  NULL,
    created_at           DATETIME(6)  NOT NULL,
    CONSTRAINT fk_notifications_recipient FOREIGN KEY (recipient_user_id) REFERENCES users (id)
);

CREATE INDEX ix_notifications_recipient_read_created ON notifications (recipient_user_id, is_read, created_at);

CREATE TABLE audit_logs (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor_user_id  BIGINT       NULL,
    actor_name     VARCHAR(130) NOT NULL,
    actor_role     VARCHAR(20)  NULL,
    action         VARCHAR(60)  NOT NULL,
    entity_type    VARCHAR(40)  NULL,
    entity_id      BIGINT       NULL,
    old_values     TEXT         NULL,
    new_values     TEXT         NULL,
    outcome        VARCHAR(10)  NOT NULL,
    created_at     DATETIME(6)  NOT NULL,
    CONSTRAINT fk_audit_logs_actor FOREIGN KEY (actor_user_id) REFERENCES users (id),
    CONSTRAINT ck_audit_logs_actor_role_value CHECK (actor_role IN ('FACULTY', 'ADMIN', 'HIGHER_ADMIN', 'SYSTEM')),
    CONSTRAINT ck_audit_logs_outcome CHECK (outcome IN ('SUCCESS', 'FAILURE', 'DENIED')),
    -- Decision 10A: a row that names a user always has a role. A NULL role is only for an
    -- unauthenticated actor (actor_user_id NULL, actor_name 'ANONYMOUS').
    CONSTRAINT ck_audit_logs_actor_role CHECK (actor_role IS NOT NULL OR actor_user_id IS NULL)
);

CREATE INDEX ix_audit_logs_created_at ON audit_logs (created_at);
CREATE INDEX ix_audit_logs_entity ON audit_logs (entity_type, entity_id);
CREATE INDEX ix_audit_logs_actor_user ON audit_logs (actor_user_id);
