-- backend/src/test/sql/mysql/m5_accounts.sql: run once as admin, before the first start
--
-- Creates the payflow database and its two accounts (Database Design v3.3, M5 plan 3.4 section 4).
-- Replace both placeholders with your own strong passwords before running. Do not commit them.
-- Before running this, do the read-only pre-flight in the README: if @@log_bin is 1 and
-- @@log_bin_trust_function_creators is 0, stop. V100 would be refused with error 1419.

CREATE DATABASE payflow CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

-- Flyway only (spring.flyway.user). No DELETE and no DROP: clean and repair can't run.
CREATE USER 'payflow_migrator'@'localhost' IDENTIFIED BY '<strong password 1>';
GRANT SELECT, INSERT, UPDATE, CREATE, ALTER, INDEX, REFERENCES, TRIGGER
  ON payflow.* TO 'payflow_migrator'@'localhost';

-- The application's connection pool. No DELETE and no DDL.
CREATE USER 'payflow_app'@'localhost' IDENTIFIED BY '<strong password 2>';
GRANT SELECT, INSERT, UPDATE ON payflow.* TO 'payflow_app'@'localhost';
