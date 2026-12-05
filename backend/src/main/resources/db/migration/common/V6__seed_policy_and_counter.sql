-- PayFlow V6: seed data. Common to MySQL 8 and H2 (MySQL mode).
--
-- Salary policy version 1 applies from 2000-01-01, so a policy always exists. The
-- "today or later" rule applies only to policies the Higher Admin creates in the app.
-- created_at is a fixed UTC literal, so this file's checksum and result are identical on
-- MySQL and H2 (CURRENT_TIMESTAMP would follow the session time zone).

INSERT INTO salary_policy_versions
    (version_number, effective_from, hra_pct, da_pct, other_allowance_pct, pf_pct,
     professional_tax_pct, remarks, created_by_user_id, created_at)
VALUES
    (1, '2000-01-01', 20.00, 10.00, 5.00, 12.00,
     1.00, 'Initial policy (seed)', NULL, '2026-12-05 00:00:00.000000');

-- The single Employee ID counter row. The first Faculty member receives 001.
INSERT INTO employee_id_counter (id, next_value) VALUES (1, 1);
