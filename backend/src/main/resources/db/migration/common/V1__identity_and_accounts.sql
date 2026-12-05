-- PayFlow V1: identity and accounts (DATABASE_DESIGN v3.3, sections 2 and 3).
-- 8 tables. Common to MySQL 8 and H2 (MySQL mode): no ENGINE or CHARSET options.
-- The users.phone REGEXP check is MySQL-only (V101).
--
-- Marker tie CHECKs are written "marker IS NOT NULL AND marker = 'Y'", so a NULL marker
-- can never satisfy the 'Y' branch through SQL's UNKNOWN result.

CREATE TABLE users (
    id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
    email                VARCHAR(254) NOT NULL,
    email_normalized     VARCHAR(254) NOT NULL,
    password_hash        VARCHAR(100) NULL,
    role                 VARCHAR(20)  NOT NULL,
    higher_admin_marker  CHAR(1)      NULL,
    first_name           VARCHAR(60)  NOT NULL,
    last_name            VARCHAR(60)  NOT NULL,
    phone                CHAR(10)     NOT NULL,
    account_status       VARCHAR(20)  NOT NULL,
    session_version      INT          NOT NULL DEFAULT 0,
    activated_at         DATETIME(6)  NULL,
    last_login_at        DATETIME(6)  NULL,
    created_by_user_id   BIGINT       NULL,
    created_at           DATETIME(6)  NOT NULL,
    updated_at           DATETIME(6)  NOT NULL,
    version              BIGINT       NOT NULL,
    CONSTRAINT uk_users_email_normalized UNIQUE (email_normalized),
    CONSTRAINT uk_users_higher_admin_marker UNIQUE (higher_admin_marker),
    CONSTRAINT fk_users_created_by_user FOREIGN KEY (created_by_user_id) REFERENCES users (id),
    CONSTRAINT ck_users_role CHECK (role IN ('FACULTY', 'ADMIN', 'HIGHER_ADMIN')),
    CONSTRAINT ck_users_account_status CHECK (account_status IN ('CREATED', 'INVITED', 'ACTIVE', 'DEACTIVATED')),
    CONSTRAINT ck_users_higher_admin_marker CHECK (
           (role = 'HIGHER_ADMIN' AND higher_admin_marker IS NOT NULL AND higher_admin_marker = 'Y')
        OR (role <> 'HIGHER_ADMIN' AND higher_admin_marker IS NULL))
);

CREATE INDEX ix_users_last_name_first_name ON users (last_name, first_name);

CREATE TABLE faculty (
    id                       BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id                  BIGINT       NOT NULL,
    employee_number          INT          NOT NULL,
    employee_id              VARCHAR(10)  NOT NULL,
    date_of_birth            DATE         NOT NULL,
    residential_address      VARCHAR(500) NOT NULL,
    designation              VARCHAR(30)  NOT NULL,
    date_of_joining          DATE         NOT NULL,
    employment_status        VARCHAR(10)  NOT NULL,
    initial_salary_approved  BOOLEAN      NOT NULL DEFAULT FALSE,
    version                  BIGINT       NOT NULL,
    created_at               DATETIME(6)  NOT NULL,
    updated_at               DATETIME(6)  NOT NULL,
    CONSTRAINT uk_faculty_user UNIQUE (user_id),
    CONSTRAINT uk_faculty_employee_number UNIQUE (employee_number),
    CONSTRAINT uk_faculty_employee_id UNIQUE (employee_id),
    CONSTRAINT fk_faculty_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT ck_faculty_designation CHECK (designation IN ('HOD', 'ASSOCIATE_PROFESSOR', 'ASSISTANT_PROFESSOR', 'LAB_ASSISTANT')),
    CONSTRAINT ck_faculty_employment_status CHECK (employment_status IN ('ACTIVE', 'INACTIVE'))
);

CREATE INDEX ix_faculty_date_of_birth ON faculty (date_of_birth);

CREATE TABLE employee_id_counter (
    id          TINYINT PRIMARY KEY,
    next_value  INT     NOT NULL,
    CONSTRAINT ck_employee_id_counter_single_row CHECK (id = 1)
);

CREATE TABLE employment_periods (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    faculty_id            BIGINT  NOT NULL,
    start_date            DATE    NOT NULL,
    end_date              DATE    NULL,
    started_by_change_id  BIGINT  NULL,
    ended_by_change_id    BIGINT  NULL,
    open_marker           CHAR(1) NULL,
    CONSTRAINT uk_employment_periods_started_by_change UNIQUE (started_by_change_id),
    CONSTRAINT uk_employment_periods_ended_by_change UNIQUE (ended_by_change_id),
    CONSTRAINT uk_employment_periods_open_marker UNIQUE (faculty_id, open_marker),
    CONSTRAINT uk_employment_periods_faculty_start UNIQUE (faculty_id, start_date),
    CONSTRAINT fk_employment_periods_faculty FOREIGN KEY (faculty_id) REFERENCES faculty (id),
    CONSTRAINT ck_employment_periods_dates CHECK (end_date IS NULL OR end_date >= start_date),
    CONSTRAINT ck_employment_periods_open_marker CHECK (
           (end_date IS NULL AND open_marker IS NOT NULL AND open_marker = 'Y')
        OR (end_date IS NOT NULL AND open_marker IS NULL))
);

CREATE TABLE account_status_changes (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id           BIGINT       NOT NULL,
    change_type       VARCHAR(15)  NOT NULL,
    reason_code       VARCHAR(20)  NULL,
    effective_date    DATE         NOT NULL,
    remarks           VARCHAR(500) NULL,
    state             VARCHAR(10)  NOT NULL,
    applied_at        DATETIME(6)  NULL,
    voided_at         DATETIME(6)  NULL,
    void_reason       VARCHAR(500) NULL,
    basis_period_id   BIGINT       NULL,
    actor_user_id     BIGINT       NOT NULL,
    created_at        DATETIME(6)  NOT NULL,
    scheduled_marker  CHAR(1)      NULL,
    CONSTRAINT uk_account_status_changes_scheduled_marker UNIQUE (user_id, scheduled_marker),
    CONSTRAINT fk_account_status_changes_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_account_status_changes_actor FOREIGN KEY (actor_user_id) REFERENCES users (id),
    CONSTRAINT fk_account_status_changes_basis_period FOREIGN KEY (basis_period_id) REFERENCES employment_periods (id),
    CONSTRAINT ck_account_status_changes_change_type CHECK (change_type IN ('DEACTIVATION', 'REACTIVATION')),
    CONSTRAINT ck_account_status_changes_reason_code CHECK (reason_code IN ('RESIGNED', 'RETIRED', 'CONTRACT_ENDED', 'TERMINATED', 'TRANSFERRED', 'OTHER')),
    CONSTRAINT ck_account_status_changes_state CHECK (state IN ('SCHEDULED', 'APPLIED', 'VOIDED')),
    CONSTRAINT ck_account_status_changes_void_reason CHECK (state <> 'VOIDED' OR void_reason IS NOT NULL),
    -- Decision 8a: a deactivation always has a reason.
    CONSTRAINT ck_account_status_changes_deactivation_reason CHECK (change_type <> 'DEACTIVATION' OR reason_code IS NOT NULL),
    CONSTRAINT ck_account_status_changes_scheduled_marker CHECK (
           (state = 'SCHEDULED' AND scheduled_marker IS NOT NULL AND scheduled_marker = 'Y')
        OR (state <> 'SCHEDULED' AND scheduled_marker IS NULL))
);

-- Close cycle 1: employment periods point at the status changes that started and ended them.
ALTER TABLE employment_periods
    ADD CONSTRAINT fk_employment_periods_started_by_change
    FOREIGN KEY (started_by_change_id) REFERENCES account_status_changes (id);

ALTER TABLE employment_periods
    ADD CONSTRAINT fk_employment_periods_ended_by_change
    FOREIGN KEY (ended_by_change_id) REFERENCES account_status_changes (id);

CREATE TABLE account_tokens (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT      NOT NULL,
    token_type  VARCHAR(20) NOT NULL,
    token_hash  CHAR(64)    NOT NULL,
    expires_at  DATETIME(6) NOT NULL,
    used_at     DATETIME(6) NULL,
    revoked_at  DATETIME(6) NULL,
    created_at  DATETIME(6) NOT NULL,
    CONSTRAINT uk_account_tokens_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_account_tokens_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT ck_account_tokens_token_type CHECK (token_type IN ('ACTIVATION', 'PASSWORD_RESET'))
);

CREATE TABLE profile_change_requests (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    target_user_id        BIGINT        NOT NULL,
    requested_by_user_id  BIGINT        NOT NULL,
    request_kind          VARCHAR(30)   NOT NULL,
    approver_role         VARCHAR(20)   NOT NULL,
    explanation           VARCHAR(1000) NULL,
    status                VARCHAR(10)   NOT NULL,
    decided_by_user_id    BIGINT        NULL,
    decided_at            DATETIME(6)   NULL,
    rejection_reason      VARCHAR(1000) NULL,
    pending_marker        CHAR(1)       NULL,
    created_at            DATETIME(6)   NOT NULL,
    version               BIGINT        NOT NULL,
    CONSTRAINT uk_profile_change_requests_pending_marker UNIQUE (target_user_id, pending_marker),
    CONSTRAINT fk_profile_change_requests_target_user FOREIGN KEY (target_user_id) REFERENCES users (id),
    CONSTRAINT fk_profile_change_requests_requested_by FOREIGN KEY (requested_by_user_id) REFERENCES users (id),
    CONSTRAINT fk_profile_change_requests_decided_by FOREIGN KEY (decided_by_user_id) REFERENCES users (id),
    CONSTRAINT ck_profile_change_requests_request_kind CHECK (request_kind IN ('FACULTY_SELF', 'ADMIN_CORRECTS_FACULTY', 'ADMIN_SELF')),
    CONSTRAINT ck_profile_change_requests_approver_role CHECK (approver_role IN ('ADMIN', 'HIGHER_ADMIN')),
    CONSTRAINT ck_profile_change_requests_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_profile_change_requests_rejection_reason CHECK (status <> 'REJECTED' OR rejection_reason IS NOT NULL),
    CONSTRAINT ck_profile_change_requests_pending_marker CHECK (
           (status = 'PENDING' AND pending_marker IS NOT NULL AND pending_marker = 'Y')
        OR (status <> 'PENDING' AND pending_marker IS NULL))
);

CREATE TABLE profile_change_items (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id  BIGINT       NOT NULL,
    field_name  VARCHAR(30)  NOT NULL,
    old_value   VARCHAR(500) NOT NULL,
    new_value   VARCHAR(500) NOT NULL,
    CONSTRAINT uk_profile_change_items_request_field UNIQUE (request_id, field_name),
    CONSTRAINT fk_profile_change_items_request FOREIGN KEY (request_id) REFERENCES profile_change_requests (id),
    CONSTRAINT ck_profile_change_items_field_name CHECK (field_name IN ('FIRST_NAME', 'LAST_NAME', 'EMAIL', 'PHONE', 'DATE_OF_BIRTH', 'RESIDENTIAL_ADDRESS', 'DESIGNATION', 'DATE_OF_JOINING'))
);
