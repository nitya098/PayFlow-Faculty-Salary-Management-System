-- backend/src/test/sql/mysql/m5_verifier_account.sql: verification only
--
-- Run as admin only after the first start has applied all 8 migrations: MySQL refuses a
-- table-level grant on a table that does not exist yet. Replace the placeholder with your own
-- strong password before running. Do not commit it.
-- The account lets MySqlVerificationIT reach the BEFORE DELETE triggers. It has no UPDATE and no DDL.
-- When verification passes, remove it: DROP USER 'payflow_verifier'@'localhost';

CREATE USER 'payflow_verifier'@'localhost' IDENTIFIED BY '<strong password 3>';
GRANT SELECT, INSERT ON payflow.* TO 'payflow_verifier'@'localhost';
GRANT DELETE ON payflow.audit_logs              TO 'payflow_verifier'@'localhost';
GRANT DELETE ON payflow.salary_slips            TO 'payflow_verifier'@'localhost';
GRANT DELETE ON payflow.payroll_attempt_periods TO 'payflow_verifier'@'localhost';
GRANT DELETE ON payflow.salary_policy_versions  TO 'payflow_verifier'@'localhost';
GRANT DELETE ON payflow.payroll_attempts        TO 'payflow_verifier'@'localhost';
GRANT DELETE ON payflow.notifications           TO 'payflow_verifier'@'localhost';
