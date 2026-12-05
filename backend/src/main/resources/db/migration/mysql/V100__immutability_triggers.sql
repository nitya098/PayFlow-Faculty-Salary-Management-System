-- PayFlow V100: immutability triggers. MySQL only (db/migration/mysql); H2 never runs it.
--
-- Ten BEFORE triggers make the record tables append-only at the database level:
--   * audit_logs, salary_slips, payroll_attempt_periods and salary_policy_versions:
--     every UPDATE and every DELETE is refused.
--   * payroll_attempts: DELETE is refused, and an UPDATE is refused if any of the 19
--     protected columns changes. Only the one-time decision columns (decision,
--     decided_by_user_id, decided_at, rejection_reason and pending_marker) may change.
--
-- Each trigger raises SQLSTATE '45000' (MySQL error 1644) with a message naming its table.
-- No trigger has a DEFINER clause, so the definer is payflow_migrator, the account that
-- runs this migration. That account needs only the TRIGGER privilege on payflow.*.
-- If the server has binary logging on and log_bin_trust_function_creators off, MySQL
-- refuses CREATE TRIGGER (error 1419); the manual pre-flight checks this beforehand.

-- audit_logs
CREATE TRIGGER trg_audit_logs_bu BEFORE UPDATE ON audit_logs FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_logs rows are immutable: UPDATE is not allowed';

CREATE TRIGGER trg_audit_logs_bd BEFORE DELETE ON audit_logs FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_logs rows are immutable: DELETE is not allowed';

-- salary_slips
CREATE TRIGGER trg_salary_slips_bu BEFORE UPDATE ON salary_slips FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'salary_slips rows are immutable: UPDATE is not allowed';

CREATE TRIGGER trg_salary_slips_bd BEFORE DELETE ON salary_slips FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'salary_slips rows are immutable: DELETE is not allowed';

-- payroll_attempt_periods
CREATE TRIGGER trg_payroll_attempt_periods_bu BEFORE UPDATE ON payroll_attempt_periods FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'payroll_attempt_periods rows are immutable: UPDATE is not allowed';

CREATE TRIGGER trg_payroll_attempt_periods_bd BEFORE DELETE ON payroll_attempt_periods FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'payroll_attempt_periods rows are immutable: DELETE is not allowed';

-- salary_policy_versions
CREATE TRIGGER trg_salary_policy_versions_bu BEFORE UPDATE ON salary_policy_versions FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'salary_policy_versions rows are immutable: UPDATE is not allowed';

CREATE TRIGGER trg_salary_policy_versions_bd BEFORE DELETE ON salary_policy_versions FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'salary_policy_versions rows are immutable: DELETE is not allowed';

-- payroll_attempts: the 19 protected columns never change. <=> is NULL-safe equality.
CREATE TRIGGER trg_payroll_attempts_bu BEFORE UPDATE ON payroll_attempts FOR EACH ROW
BEGIN
    IF NOT (NEW.id <=> OLD.id)
        OR NOT (NEW.entitlement_id <=> OLD.entitlement_id)
        OR NOT (NEW.attempt_number <=> OLD.attempt_number)
        OR NOT (NEW.batch_id <=> OLD.batch_id)
        OR NOT (NEW.lop_record_id <=> OLD.lop_record_id)
        OR NOT (NEW.days_in_month <=> OLD.days_in_month)
        OR NOT (NEW.eligible_days <=> OLD.eligible_days)
        OR NOT (NEW.unpaid_days <=> OLD.unpaid_days)
        OR NOT (NEW.period_count <=> OLD.period_count)
        OR NOT (NEW.total_earnings <=> OLD.total_earnings)
        OR NOT (NEW.total_pf <=> OLD.total_pf)
        OR NOT (NEW.total_professional_tax <=> OLD.total_professional_tax)
        OR NOT (NEW.total_lop <=> OLD.total_lop)
        OR NOT (NEW.total_deductions <=> OLD.total_deductions)
        OR NOT (NEW.net_amount <=> OLD.net_amount)
        OR NOT (NEW.correction_note <=> OLD.correction_note)
        OR NOT (NEW.submitted_by_user_id <=> OLD.submitted_by_user_id)
        OR NOT (NEW.submitted_at <=> OLD.submitted_at)
        OR NOT (NEW.materialized_at <=> OLD.materialized_at)
    THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'payroll_attempts: only the decision columns may change';
    END IF;
END;

CREATE TRIGGER trg_payroll_attempts_bd BEFORE DELETE ON payroll_attempts FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'payroll_attempts rows are immutable: DELETE is not allowed';
