-- PayFlow V3: loss of pay (DATABASE_DESIGN v3.3, section 5).
-- 2 tables. Common to MySQL 8 and H2 (MySQL mode).

CREATE TABLE lop_records (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    faculty_id          BIGINT      NOT NULL,
    salary_year         SMALLINT    NOT NULL,
    salary_month        TINYINT     NOT NULL,
    unpaid_days         SMALLINT    NOT NULL,
    entered_by_user_id  BIGINT      NOT NULL,
    entered_at          DATETIME(6) NOT NULL,
    updated_by_user_id  BIGINT      NULL,
    updated_at          DATETIME(6) NULL,
    version             BIGINT      NOT NULL,
    CONSTRAINT uk_lop_records_faculty_month UNIQUE (faculty_id, salary_year, salary_month),
    CONSTRAINT fk_lop_records_faculty FOREIGN KEY (faculty_id) REFERENCES faculty (id),
    CONSTRAINT fk_lop_records_entered_by FOREIGN KEY (entered_by_user_id) REFERENCES users (id),
    CONSTRAINT fk_lop_records_updated_by FOREIGN KEY (updated_by_user_id) REFERENCES users (id),
    CONSTRAINT ck_lop_records_salary_year CHECK (salary_year BETWEEN 2000 AND 2100),
    CONSTRAINT ck_lop_records_salary_month CHECK (salary_month BETWEEN 1 AND 12),
    CONSTRAINT ck_lop_records_unpaid_days CHECK (unpaid_days BETWEEN 0 AND 31)
);

CREATE TABLE lop_correction_requests (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY,
    lop_record_id          BIGINT        NOT NULL,
    requested_by_user_id   BIGINT        NOT NULL,
    current_unpaid_days    SMALLINT      NOT NULL,
    requested_unpaid_days  SMALLINT      NOT NULL,
    explanation            VARCHAR(1000) NOT NULL,
    status                 VARCHAR(10)   NOT NULL,
    decided_by_user_id     BIGINT        NULL,
    decided_at             DATETIME(6)   NULL,
    rejection_reason       VARCHAR(1000) NULL,
    pending_marker         CHAR(1)       NULL,
    created_at             DATETIME(6)   NOT NULL,
    version                BIGINT        NOT NULL,
    CONSTRAINT uk_lop_correction_requests_pending_marker UNIQUE (lop_record_id, pending_marker),
    CONSTRAINT fk_lop_correction_requests_lop_record FOREIGN KEY (lop_record_id) REFERENCES lop_records (id),
    CONSTRAINT fk_lop_correction_requests_requested_by FOREIGN KEY (requested_by_user_id) REFERENCES users (id),
    CONSTRAINT fk_lop_correction_requests_decided_by FOREIGN KEY (decided_by_user_id) REFERENCES users (id),
    CONSTRAINT ck_lop_correction_requests_requested_days CHECK (requested_unpaid_days BETWEEN 0 AND 31),
    CONSTRAINT ck_lop_correction_requests_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_lop_correction_requests_rejection_reason CHECK (status <> 'REJECTED' OR rejection_reason IS NOT NULL),
    CONSTRAINT ck_lop_correction_requests_pending_marker CHECK (
           (status = 'PENDING' AND pending_marker IS NOT NULL AND pending_marker = 'Y')
        OR (status <> 'PENDING' AND pending_marker IS NULL))
);
