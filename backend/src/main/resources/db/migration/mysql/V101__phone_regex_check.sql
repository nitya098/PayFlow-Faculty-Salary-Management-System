-- PayFlow V101: Indian mobile number format for users.phone. MySQL only (db/migration/mysql).
-- Database Design v3.3 keeps this REGEXP rule MySQL-only; the H2 test schema does not have it.
-- The rule: exactly 10 digits, the first one 6 to 9.

ALTER TABLE users ADD CONSTRAINT ck_users_phone_format CHECK (phone REGEXP '^[6-9][0-9]{9}$');
