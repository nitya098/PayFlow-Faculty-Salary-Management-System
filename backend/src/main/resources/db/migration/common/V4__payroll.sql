-- PayFlow V4: payroll (DATABASE_DESIGN v3.3, sections 6.1 to 6.6).
-- 6 tables. Common to MySQL 8 and H2 (MySQL mode).
-- Cycle 2 (entitlements <-> deferrals) is closed with ALTER TABLE. payroll_batch_items
-- is created last because it references every other payroll table.

CREATE TABLE payroll_batches (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    batch_reference         VARCHAR(30)   NOT NULL,
    batch_type              VARCHAR(20)   NOT NULL,
    salary_year             SMALLINT      NOT NULL,
    salary_month            TINYINT       NOT NULL,
    idempotency_key         CHAR(36)      NOT NULL,
    processing_status       VARCHAR(25)   NOT NULL,
    selected_count          INT           NOT NULL,
    submitted_count         INT           NULL,
    excluded_count          INT           NULL,
    submitted_total_net     DECIMAL(14,2) NULL,
    processing_started_at   DATETIME(6)   NOT NULL,
    processing_finished_at  DATETIME(6)   NULL,
    recovery_count          INT           NOT NULL DEFAULT 0,
    created_by_user_id      BIGINT        NOT NULL,
    created_at              DATETIME(6)   NOT NULL,
    CONSTRAINT uk_payroll_batches_batch_reference UNIQUE (batch_reference),
    CONSTRAINT uk_payroll_batches_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_payroll_batches_created_by FOREIGN KEY (created_by_user_id) REFERENCES users (id),
    CONSTRAINT ck_payroll_batches_batch_type CHECK (batch_type IN ('INDIVIDUAL', 'BULK', 'RESUBMISSION', 'DEFERRED_MONTH')),
    CONSTRAINT ck_payroll_batches_processing_status CHECK (processing_status IN ('PROCESSING', 'COMPLETED', 'PARTIALLY_COMPLETED')),
    CONSTRAINT ck_payroll_batches_salary_month CHECK (salary_month BETWEEN 1 AND 12),
    -- The finish time and the counts are set exactly when processing is over.
    CONSTRAINT ck_payroll_batches_finished_fields CHECK (
           (processing_status = 'PROCESSING'
                AND processing_finished_at IS NULL AND submitted_count IS NULL
                AND excluded_count IS NULL AND submitted_total_net IS NULL)
        OR (processing_status <> 'PROCESSING'
                AND processing_finished_at IS NOT NULL AND submitted_count IS NOT NULL
                AND excluded_count IS NOT NULL AND submitted_total_net IS NOT NULL))
);

CREATE TABLE payroll_entitlements (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY,
    faculty_id             BIGINT      NOT NULL,
    salary_year            SMALLINT    NOT NULL,
    salary_month           TINYINT     NOT NULL,
    submission_basis       VARCHAR(20) NOT NULL,
    deferral_id            BIGINT      NULL,
    status                 VARCHAR(20) NOT NULL,
    latest_attempt_number  INT         NOT NULL,
    approved_at            DATETIME(6) NULL,
    created_at             DATETIME(6) NOT NULL,
    updated_at             DATETIME(6) NOT NULL,
    version                BIGINT      NOT NULL,
    -- The duplicate-payment guard: one entitlement per faculty per month.
    CONSTRAINT uk_payroll_entitlements_faculty_month UNIQUE (faculty_id, salary_year, salary_month),
    CONSTRAINT uk_payroll_entitlements_deferral UNIQUE (deferral_id),
    CONSTRAINT fk_payroll_entitlements_faculty FOREIGN KEY (faculty_id) REFERENCES faculty (id),
    CONSTRAINT ck_payroll_entitlements_salary_month CHECK (salary_month BETWEEN 1 AND 12),
    CONSTRAINT ck_payroll_entitlements_submission_basis CHECK (submission_basis IN ('CURRENT_MONTH', 'DEFERRED_MONTH')),
    CONSTRAINT ck_payroll_entitlements_status CHECK (status IN ('PENDING_APPROVAL', 'REJECTED', 'SUCCESSFUL')),
    CONSTRAINT ck_payroll_entitlements_deferral CHECK (
           (submission_basis = 'DEFERRED_MONTH' AND deferral_id IS NOT NULL)
        OR (submission_basis <> 'DEFERRED_MONTH' AND deferral_id IS NULL))
);

CREATE INDEX ix_payroll_entitlements_month_status ON payroll_entitlements (salary_year, salary_month, status);

CREATE TABLE payroll_deferrals (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    faculty_id          BIGINT      NOT NULL,
    salary_year         SMALLINT    NOT NULL,
    salary_month        TINYINT     NOT NULL,
    block_reason        VARCHAR(40) NOT NULL,
    salary_revision_id  BIGINT      NOT NULL,
    revision_outcome    VARCHAR(20) NOT NULL,
    recorded_at         DATETIME(6) NOT NULL,
    status              VARCHAR(10) NOT NULL,
    entitlement_id      BIGINT      NULL,
    CONSTRAINT uk_payroll_deferrals_faculty_month UNIQUE (faculty_id, salary_year, salary_month),
    CONSTRAINT uk_payroll_deferrals_entitlement UNIQUE (entitlement_id),
    CONSTRAINT fk_payroll_deferrals_faculty FOREIGN KEY (faculty_id) REFERENCES faculty (id),
    CONSTRAINT fk_payroll_deferrals_salary_revision FOREIGN KEY (salary_revision_id) REFERENCES salary_revisions (id),
    CONSTRAINT fk_payroll_deferrals_entitlement FOREIGN KEY (entitlement_id) REFERENCES payroll_entitlements (id),
    CONSTRAINT ck_payroll_deferrals_block_reason CHECK (block_reason IN ('PENDING_SAME_MONTH_REVISION')),
    CONSTRAINT ck_payroll_deferrals_revision_outcome CHECK (revision_outcome IN ('APPROVED', 'REJECTED', 'WITHDRAWN')),
    CONSTRAINT ck_payroll_deferrals_status CHECK (status IN ('OPEN', 'USED')),
    CONSTRAINT ck_payroll_deferrals_salary_month CHECK (salary_month BETWEEN 1 AND 12),
    -- Decision 8b: an OPEN deferral has no entitlement, a USED one has exactly its entitlement.
    CONSTRAINT ck_payroll_deferrals_entitlement CHECK (
           (status = 'OPEN' AND entitlement_id IS NULL)
        OR (status = 'USED' AND entitlement_id IS NOT NULL))
);

-- Close cycle 2.
ALTER TABLE payroll_entitlements
    ADD CONSTRAINT fk_payroll_entitlements_deferral
    FOREIGN KEY (deferral_id) REFERENCES payroll_deferrals (id);

CREATE TABLE payroll_attempts (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    entitlement_id          BIGINT        NOT NULL,
    attempt_number          INT           NOT NULL,
    batch_id                BIGINT        NOT NULL,
    lop_record_id           BIGINT        NOT NULL,
    days_in_month           TINYINT       NOT NULL,
    eligible_days           TINYINT       NOT NULL,
    unpaid_days             SMALLINT      NOT NULL,
    period_count            TINYINT       NOT NULL,
    total_earnings          DECIMAL(12,2) NOT NULL,
    total_pf                DECIMAL(12,2) NOT NULL,
    total_professional_tax  DECIMAL(12,2) NOT NULL,
    total_lop               DECIMAL(12,2) NOT NULL,
    total_deductions        DECIMAL(12,2) NOT NULL,
    net_amount              DECIMAL(12,2) NOT NULL,
    correction_note         VARCHAR(1000) NULL,
    decision                VARCHAR(10)   NOT NULL,
    pending_marker          CHAR(1)       NULL,
    submitted_by_user_id    BIGINT        NOT NULL,
    submitted_at            DATETIME(6)   NOT NULL,
    materialized_at         DATETIME(6)   NOT NULL,
    decided_by_user_id      BIGINT        NULL,
    decided_at              DATETIME(6)   NULL,
    rejection_reason        VARCHAR(1000) NULL,
    CONSTRAINT uk_payroll_attempts_entitlement_attempt UNIQUE (entitlement_id, attempt_number),
    CONSTRAINT uk_payroll_attempts_pending_marker UNIQUE (entitlement_id, pending_marker),
    CONSTRAINT fk_payroll_attempts_entitlement FOREIGN KEY (entitlement_id) REFERENCES payroll_entitlements (id),
    CONSTRAINT fk_payroll_attempts_batch FOREIGN KEY (batch_id) REFERENCES payroll_batches (id),
    CONSTRAINT fk_payroll_attempts_lop_record FOREIGN KEY (lop_record_id) REFERENCES lop_records (id),
    CONSTRAINT fk_payroll_attempts_submitted_by FOREIGN KEY (submitted_by_user_id) REFERENCES users (id),
    CONSTRAINT fk_payroll_attempts_decided_by FOREIGN KEY (decided_by_user_id) REFERENCES users (id),
    CONSTRAINT ck_payroll_attempts_period_count CHECK (period_count IN (1, 2)),
    CONSTRAINT ck_payroll_attempts_net_amount CHECK (net_amount > 0),
    CONSTRAINT ck_payroll_attempts_unpaid_days CHECK (unpaid_days <= eligible_days),
    CONSTRAINT ck_payroll_attempts_days_in_month CHECK (days_in_month BETWEEN 28 AND 31),
    CONSTRAINT ck_payroll_attempts_decision CHECK (decision IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_payroll_attempts_rejection_reason CHECK (decision <> 'REJECTED' OR rejection_reason IS NOT NULL),
    -- Decision 8c: a resubmission (attempt 2 or later) always carries its correction note.
    CONSTRAINT ck_payroll_attempts_correction_note CHECK (attempt_number = 1 OR correction_note IS NOT NULL),
    CONSTRAINT ck_payroll_attempts_pending_marker CHECK (
           (decision = 'PENDING' AND pending_marker IS NOT NULL AND pending_marker = 'Y')
        OR (decision <> 'PENDING' AND pending_marker IS NULL))
);

CREATE TABLE payroll_attempt_periods (
    id                       BIGINT AUTO_INCREMENT PRIMARY KEY,
    attempt_id               BIGINT        NOT NULL,
    period_number            TINYINT       NOT NULL,
    salary_revision_id       BIGINT        NOT NULL,
    period_start             DATE          NOT NULL,
    period_end               DATE          NOT NULL,
    eligible_days            TINYINT       NOT NULL,
    unpaid_days_allocated    SMALLINT      NOT NULL,
    monthly_basic            DECIMAL(12,2) NOT NULL,
    monthly_gross            DECIMAL(12,2) NOT NULL,
    hra_pct                  DECIMAL(5,2)  NOT NULL,
    da_pct                   DECIMAL(5,2)  NOT NULL,
    other_allowance_pct      DECIMAL(5,2)  NOT NULL,
    pf_pct                   DECIMAL(5,2)  NOT NULL,
    professional_tax_pct     DECIMAL(5,2)  NOT NULL,
    basic_amount             DECIMAL(12,2) NOT NULL,
    hra_amount               DECIMAL(12,2) NOT NULL,
    da_amount                DECIMAL(12,2) NOT NULL,
    other_allowance_amount   DECIMAL(12,2) NOT NULL,
    gross_amount             DECIMAL(12,2) NOT NULL,
    pf_amount                DECIMAL(12,2) NOT NULL,
    professional_tax_amount  DECIMAL(12,2) NOT NULL,
    lop_amount               DECIMAL(12,2) NOT NULL,
    CONSTRAINT uk_payroll_attempt_periods_attempt_period UNIQUE (attempt_id, period_number),
    CONSTRAINT fk_payroll_attempt_periods_attempt FOREIGN KEY (attempt_id) REFERENCES payroll_attempts (id),
    CONSTRAINT fk_payroll_attempt_periods_salary_revision FOREIGN KEY (salary_revision_id) REFERENCES salary_revisions (id),
    CONSTRAINT ck_payroll_attempt_periods_period_number CHECK (period_number IN (1, 2)),
    CONSTRAINT ck_payroll_attempt_periods_hra_pct CHECK (hra_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_payroll_attempt_periods_da_pct CHECK (da_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_payroll_attempt_periods_other_allowance_pct CHECK (other_allowance_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_payroll_attempt_periods_pf_pct CHECK (pf_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_payroll_attempt_periods_professional_tax_pct CHECK (professional_tax_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_payroll_attempt_periods_gross_sum CHECK (gross_amount = basic_amount + hra_amount + da_amount + other_allowance_amount)
);

CREATE TABLE payroll_batch_items (
    id                         BIGINT AUTO_INCREMENT PRIMARY KEY,
    batch_id                   BIGINT        NOT NULL,
    faculty_id                 BIGINT        NOT NULL,
    salary_year                SMALLINT      NOT NULL,
    salary_month               TINYINT       NOT NULL,
    item_status                VARCHAR(15)   NOT NULL,
    reservation_marker         CHAR(1)       NULL,
    attempt_id                 BIGINT        NULL,
    reason_code                VARCHAR(40)   NULL,
    reason_message             VARCHAR(500)  NULL,
    processed_at               DATETIME(6)   NULL,
    calculation_version        VARCHAR(20)   NULL,
    days_in_month              TINYINT       NULL,
    eligible_days              TINYINT       NULL,
    employment_fingerprint     CHAR(64)      NULL,
    lop_record_id              BIGINT        NULL,
    lop_record_version         BIGINT        NULL,
    unpaid_days                SMALLINT      NULL,
    period_count               TINYINT       NULL,
    p1_revision_id             BIGINT        NULL,
    p2_revision_id             BIGINT        NULL,
    p1_start                   DATE          NULL,
    p1_end                     DATE          NULL,
    p2_start                   DATE          NULL,
    p2_end                     DATE          NULL,
    p1_eligible_days           TINYINT       NULL,
    p2_eligible_days           TINYINT       NULL,
    expected_entitlement_id    BIGINT        NULL,
    expected_attempt_number    INT           NULL,
    deferral_id                BIGINT        NULL,
    expected_gross             DECIMAL(12,2) NULL,
    expected_total_deductions  DECIMAL(12,2) NULL,
    expected_net               DECIMAL(12,2) NULL,
    correction_note            VARCHAR(1000) NULL,
    CONSTRAINT uk_payroll_batch_items_batch_faculty UNIQUE (batch_id, faculty_id),
    -- Marker 7: a faculty-month can be queued in only one batch at a time.
    CONSTRAINT uk_payroll_batch_items_reservation UNIQUE (faculty_id, salary_year, salary_month, reservation_marker),
    CONSTRAINT uk_payroll_batch_items_attempt UNIQUE (attempt_id),
    CONSTRAINT fk_payroll_batch_items_batch FOREIGN KEY (batch_id) REFERENCES payroll_batches (id),
    CONSTRAINT fk_payroll_batch_items_faculty FOREIGN KEY (faculty_id) REFERENCES faculty (id),
    CONSTRAINT fk_payroll_batch_items_attempt FOREIGN KEY (attempt_id) REFERENCES payroll_attempts (id),
    CONSTRAINT fk_payroll_batch_items_lop_record FOREIGN KEY (lop_record_id) REFERENCES lop_records (id),
    CONSTRAINT fk_payroll_batch_items_p1_revision FOREIGN KEY (p1_revision_id) REFERENCES salary_revisions (id),
    CONSTRAINT fk_payroll_batch_items_p2_revision FOREIGN KEY (p2_revision_id) REFERENCES salary_revisions (id),
    CONSTRAINT fk_payroll_batch_items_deferral FOREIGN KEY (deferral_id) REFERENCES payroll_deferrals (id),
    CONSTRAINT fk_payroll_batch_items_expected_entitlement FOREIGN KEY (expected_entitlement_id) REFERENCES payroll_entitlements (id),
    CONSTRAINT ck_payroll_batch_items_item_status CHECK (item_status IN ('QUEUED', 'SUBMITTED', 'EXCLUDED')),
    CONSTRAINT ck_payroll_batch_items_reason_code CHECK (reason_code IN ('NET_NOT_POSITIVE', 'PENDING_LOP_CORRECTION',
        'PENDING_SAME_MONTH_REVISION', 'ALREADY_SUBMITTED', 'NOT_ELIGIBLE_INACTIVE', 'NO_APPROVED_SALARY',
        'UNPAID_DAYS_EXCEED_ELIGIBLE_DAYS', 'NOT_ELIGIBLE_FOR_DEFERRED_MONTH', 'SUBMISSION_VERIFICATION_FAILED')),
    CONSTRAINT ck_payroll_batch_items_salary_month CHECK (salary_month BETWEEN 1 AND 12),
    CONSTRAINT ck_payroll_batch_items_expected_net CHECK (expected_net > 0),
    -- Marker 7 tie: the reservation is 'Y' exactly while the item is QUEUED (a NULL
    -- marker on a QUEUED row would otherwise pass the QUEUED CHECK as UNKNOWN).
    CONSTRAINT ck_payroll_batch_items_reservation_marker CHECK (
           (item_status = 'QUEUED' AND reservation_marker IS NOT NULL AND reservation_marker = 'Y')
        OR (item_status <> 'QUEUED' AND reservation_marker IS NULL)),
    -- The complete QUEUED consistency CHECK (DATABASE_DESIGN v3.3 section 6.2, decision 9A).
    CONSTRAINT ck_payroll_batch_items_queued CHECK (item_status <> 'QUEUED' OR (
          reservation_marker = 'Y'
      AND attempt_id IS NULL
      AND reason_code IS NULL
      AND calculation_version IS NOT NULL
      AND days_in_month IS NOT NULL
      AND eligible_days IS NOT NULL
      AND employment_fingerprint IS NOT NULL
      AND lop_record_id IS NOT NULL
      AND lop_record_version IS NOT NULL
      AND unpaid_days IS NOT NULL
      AND period_count IS NOT NULL
      AND p1_revision_id IS NOT NULL
      AND p1_start IS NOT NULL
      AND p1_end IS NOT NULL
      AND p1_eligible_days IS NOT NULL
      AND expected_attempt_number IS NOT NULL
      AND expected_gross IS NOT NULL
      AND expected_total_deductions IS NOT NULL
      AND expected_net IS NOT NULL
      AND (
            (expected_attempt_number = 1 AND correction_note IS NULL)
         OR (expected_attempt_number > 1 AND correction_note IS NOT NULL)
      )
    )),
    -- QUEUED p2 consistency: two periods have all four p2 values, one period has none.
    CONSTRAINT ck_payroll_batch_items_p2 CHECK (item_status <> 'QUEUED' OR (
           (period_count = 2 AND p2_revision_id IS NOT NULL AND p2_start IS NOT NULL
                AND p2_end IS NOT NULL AND p2_eligible_days IS NOT NULL)
        OR (period_count = 1 AND p2_revision_id IS NULL AND p2_start IS NULL
                AND p2_end IS NULL AND p2_eligible_days IS NULL))),
    CONSTRAINT ck_payroll_batch_items_submitted CHECK (
        item_status <> 'SUBMITTED' OR (attempt_id IS NOT NULL AND reservation_marker IS NULL)),
    CONSTRAINT ck_payroll_batch_items_excluded CHECK (
        item_status <> 'EXCLUDED' OR (reason_code IS NOT NULL AND reservation_marker IS NULL))
);
