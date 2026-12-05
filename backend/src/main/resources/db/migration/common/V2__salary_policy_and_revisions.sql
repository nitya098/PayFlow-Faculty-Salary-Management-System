-- PayFlow V2: salary policy versions and salary revisions (DATABASE_DESIGN v3.3, section 4).
-- 2 tables. Common to MySQL 8 and H2 (MySQL mode).

CREATE TABLE salary_policy_versions (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    version_number        INT          NOT NULL,
    effective_from        DATE         NOT NULL,
    hra_pct               DECIMAL(5,2) NOT NULL,
    da_pct                DECIMAL(5,2) NOT NULL,
    other_allowance_pct   DECIMAL(5,2) NOT NULL,
    pf_pct                DECIMAL(5,2) NOT NULL,
    professional_tax_pct  DECIMAL(5,2) NOT NULL,
    remarks               VARCHAR(500) NULL,
    created_by_user_id    BIGINT       NULL,
    created_at            DATETIME(6)  NOT NULL,
    CONSTRAINT uk_salary_policy_versions_version_number UNIQUE (version_number),
    CONSTRAINT fk_salary_policy_versions_created_by FOREIGN KEY (created_by_user_id) REFERENCES users (id),
    CONSTRAINT ck_salary_policy_versions_hra_pct CHECK (hra_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_salary_policy_versions_da_pct CHECK (da_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_salary_policy_versions_other_allowance_pct CHECK (other_allowance_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_salary_policy_versions_pf_pct CHECK (pf_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_salary_policy_versions_professional_tax_pct CHECK (professional_tax_pct BETWEEN 0 AND 100)
);

CREATE INDEX ix_salary_policy_versions_effective_from ON salary_policy_versions (effective_from, version_number);

CREATE TABLE salary_revisions (
    id                         BIGINT AUTO_INCREMENT PRIMARY KEY,
    faculty_id                 BIGINT        NOT NULL,
    revision_type              VARCHAR(10)   NOT NULL,
    effective_from             DATE          NOT NULL,
    effective_month_key        INT           NULL,
    policy_version_id          BIGINT        NOT NULL,
    basic_pay                  DECIMAL(12,2) NOT NULL,
    hra_pct                    DECIMAL(5,2)  NOT NULL,
    da_pct                     DECIMAL(5,2)  NOT NULL,
    other_allowance_pct        DECIMAL(5,2)  NOT NULL,
    pf_pct                     DECIMAL(5,2)  NOT NULL,
    professional_tax_pct       DECIMAL(5,2)  NOT NULL,
    hra_amount                 DECIMAL(12,2) NOT NULL,
    da_amount                  DECIMAL(12,2) NOT NULL,
    other_allowance_amount     DECIMAL(12,2) NOT NULL,
    gross_amount               DECIMAL(12,2) NOT NULL,
    pf_amount                  DECIMAL(12,2) NOT NULL,
    professional_tax_amount    DECIMAL(12,2) NOT NULL,
    total_deductions           DECIMAL(12,2) NOT NULL,
    net_amount                 DECIMAL(12,2) NOT NULL,
    status                     VARCHAR(20)   NOT NULL,
    pending_marker             CHAR(1)       NULL,
    proposed_by_user_id        BIGINT        NOT NULL,
    proposed_at                DATETIME(6)   NOT NULL,
    decided_by_user_id         BIGINT        NULL,
    decided_at                 DATETIME(6)   NULL,
    rejection_reason           VARCHAR(1000) NULL,
    closure_reason             VARCHAR(1000) NULL,
    superseded_by_revision_id  BIGINT        NULL,
    version                    BIGINT        NOT NULL,
    CONSTRAINT uk_salary_revisions_pending_marker UNIQUE (faculty_id, pending_marker),
    CONSTRAINT uk_salary_revisions_month_key UNIQUE (faculty_id, effective_month_key),
    CONSTRAINT fk_salary_revisions_faculty FOREIGN KEY (faculty_id) REFERENCES faculty (id),
    CONSTRAINT fk_salary_revisions_policy_version FOREIGN KEY (policy_version_id) REFERENCES salary_policy_versions (id),
    CONSTRAINT fk_salary_revisions_proposed_by FOREIGN KEY (proposed_by_user_id) REFERENCES users (id),
    CONSTRAINT fk_salary_revisions_decided_by FOREIGN KEY (decided_by_user_id) REFERENCES users (id),
    CONSTRAINT fk_salary_revisions_superseded_by FOREIGN KEY (superseded_by_revision_id) REFERENCES salary_revisions (id),
    CONSTRAINT ck_salary_revisions_revision_type CHECK (revision_type IN ('INITIAL', 'REVISION')),
    CONSTRAINT ck_salary_revisions_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'WITHDRAWN', 'SUPERSEDED')),
    CONSTRAINT ck_salary_revisions_basic_pay CHECK (basic_pay > 0),
    CONSTRAINT ck_salary_revisions_net_amount CHECK (net_amount > 0),
    CONSTRAINT ck_salary_revisions_gross_sum CHECK (gross_amount = basic_pay + hra_amount + da_amount + other_allowance_amount),
    CONSTRAINT ck_salary_revisions_deductions_sum CHECK (total_deductions = pf_amount + professional_tax_amount),
    CONSTRAINT ck_salary_revisions_net_difference CHECK (net_amount = gross_amount - total_deductions),
    CONSTRAINT ck_salary_revisions_hra_pct CHECK (hra_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_salary_revisions_da_pct CHECK (da_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_salary_revisions_other_allowance_pct CHECK (other_allowance_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_salary_revisions_pf_pct CHECK (pf_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_salary_revisions_professional_tax_pct CHECK (professional_tax_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_salary_revisions_rejection_reason CHECK (status <> 'REJECTED' OR rejection_reason IS NOT NULL),
    CONSTRAINT ck_salary_revisions_closure_reason CHECK (status NOT IN ('WITHDRAWN', 'SUPERSEDED') OR closure_reason IS NOT NULL),
    CONSTRAINT ck_salary_revisions_pending_marker CHECK (
           (status = 'PENDING_APPROVAL' AND pending_marker IS NOT NULL AND pending_marker = 'Y')
        OR (status <> 'PENDING_APPROVAL' AND pending_marker IS NULL)),
    -- The month key is set exactly while the revision is live (pending or approved).
    CONSTRAINT ck_salary_revisions_month_key_status CHECK (
           (status IN ('PENDING_APPROVAL', 'APPROVED') AND effective_month_key IS NOT NULL)
        OR (status IN ('REJECTED', 'WITHDRAWN', 'SUPERSEDED') AND effective_month_key IS NULL))
);
