package com.payflow.mysql;

import static com.payflow.db.SchemaFixtures.NOW;
import static com.payflow.db.SchemaFixtures.row;
import static com.payflow.db.SchemaFixtures.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.payflow.db.SchemaFixtures;
import com.payflow.db.SchemaFixtures.PayrollContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Milestone 5 verification against a real MySQL 8 database (plan revision 3.4, section 8.2).
 *
 * <p>Never part of an ordinary build: the *IT name is outside Surefire's default includes,
 * and the class is disabled unless PAYFLOW_MYSQL_VERIFY=true. Plain JUnit and JDBC, no Spring
 * context. Two connections, both to PAYFLOW_DB_URL:
 * <ul>
 *   <li>app: PAYFLOW_DB_USERNAME / PAYFLOW_DB_PASSWORD (SELECT, INSERT, UPDATE);</li>
 *   <li>verifier: PAYFLOW_VERIFY_USERNAME / PAYFLOW_VERIFY_PASSWORD (SELECT, INSERT, and DELETE
 *       on six tables), which exists only so the BEFORE DELETE triggers can be reached.</li>
 * </ul>
 *
 * <p>Each check is its own test, runs in its own transaction and always rolls back. An expected
 * failure asserts both the MySQL error code and the SQLSTATE: 1142/42000 is a privilege refusal
 * (no trigger reached), 1644/45000 a V100 trigger, 3819/HY000 a CHECK, 1062/23000 a unique key
 * and 1406/22001 a value too long for its column.
 */
@EnabledIfEnvironmentVariable(named = "PAYFLOW_MYSQL_VERIFY", matches = "true")
class MySqlVerificationIT {

    private static final List<String> TABLES = List.of(
            "users", "faculty", "employee_id_counter", "employment_periods", "account_status_changes",
            "account_tokens", "profile_change_requests", "profile_change_items", "salary_policy_versions",
            "salary_revisions", "lop_records", "lop_correction_requests", "payroll_batches",
            "payroll_entitlements", "payroll_deferrals", "payroll_attempts", "payroll_attempt_periods",
            "payroll_batch_items", "salary_slips", "notifications", "audit_logs");

    /** The 19 protected payroll_attempts columns, each with an expression that changes it. */
    private static final Map<String, String> PROTECTED_CHANGES = new LinkedHashMap<>();

    static {
        PROTECTED_CHANGES.put("id", "id + 1000000");
        PROTECTED_CHANGES.put("entitlement_id", "entitlement_id + 1");
        PROTECTED_CHANGES.put("attempt_number", "attempt_number + 1");
        PROTECTED_CHANGES.put("batch_id", "batch_id + 1");
        PROTECTED_CHANGES.put("lop_record_id", "lop_record_id + 1");
        PROTECTED_CHANGES.put("days_in_month", "days_in_month - 1");
        PROTECTED_CHANGES.put("eligible_days", "eligible_days - 1");
        PROTECTED_CHANGES.put("unpaid_days", "unpaid_days + 1");
        PROTECTED_CHANGES.put("period_count", "period_count + 1");
        PROTECTED_CHANGES.put("total_earnings", "total_earnings + 1");
        PROTECTED_CHANGES.put("total_pf", "total_pf + 1");
        PROTECTED_CHANGES.put("total_professional_tax", "total_professional_tax + 1");
        PROTECTED_CHANGES.put("total_lop", "total_lop + 1");
        PROTECTED_CHANGES.put("total_deductions", "total_deductions + 1");
        PROTECTED_CHANGES.put("net_amount", "net_amount + 1");
        PROTECTED_CHANGES.put("correction_note", "'Changed note'");
        PROTECTED_CHANGES.put("submitted_by_user_id", "submitted_by_user_id + 1");
        PROTECTED_CHANGES.put("submitted_at", "submitted_at + INTERVAL 1 SECOND");
        PROTECTED_CHANGES.put("materialized_at", "materialized_at + INTERVAL 1 SECOND");
    }

    // ================================================================ 1-7: schema, grants, visibility

    @Test
    void check01FlywayHistoryHasExactlyEightMigrationsByTheMigrator() throws Exception {
        asVerifier((c, fx) -> {
            List<String> versions = new ArrayList<>();
            try (Statement s = c.createStatement();
                    ResultSet rs = s.executeQuery("SELECT version, success, installed_by, type "
                            + "FROM flyway_schema_history ORDER BY installed_rank")) {
                while (rs.next()) {
                    versions.add(rs.getString("version"));
                    assertThat(rs.getBoolean("success")).as("success of %s", rs.getString("version")).isTrue();
                    assertThat(rs.getString("installed_by")).isEqualTo("payflow_migrator");
                    assertThat(rs.getString("type")).isEqualTo("SQL");
                }
            }
            assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "100", "101");
        });
    }

    @Test
    void check02ExactlyTheTwentyOneTablesPlusHistory() throws Exception {
        asVerifier((c, fx) -> {
            Set<String> expected = new TreeSet<>(TABLES);
            expected.add("flyway_schema_history");
            assertThat(new TreeSet<>(strings(c, "SELECT TABLE_NAME FROM information_schema.TABLES "
                    + "WHERE TABLE_SCHEMA = 'payflow' AND TABLE_TYPE = 'BASE TABLE'"))).isEqualTo(expected);
        });
    }

    @Test
    void check03VerifierHasNoUpdate() throws Exception {
        asVerifier((c, fx) -> {
            long id = fx.insert("notifications", fx.notificationRow(fx.user("FACULTY")));
            assertError(fails(c, "UPDATE notifications SET is_read = TRUE WHERE id = ?", id), 1142, "42000");
        });
    }

    @Test
    void check04PhoneCheckIsPresent() throws Exception {
        asVerifier((c, fx) -> {
            assertThat(strings(c, "SELECT TABLE_NAME FROM information_schema.TABLE_CONSTRAINTS "
                    + "WHERE CONSTRAINT_SCHEMA = 'payflow' AND CONSTRAINT_NAME = 'ck_users_phone_format' "
                    + "AND CONSTRAINT_TYPE = 'CHECK'")).containsExactly("users");
            List<String> clause = strings(c, "SELECT CHECK_CLAUSE FROM information_schema.CHECK_CONSTRAINTS "
                    + "WHERE CONSTRAINT_SCHEMA = 'payflow' AND CONSTRAINT_NAME = 'ck_users_phone_format'");
            assertThat(clause).singleElement().satisfies(text -> assertThat(text)
                    .containsIgnoringCase("regexp").contains("^[6-9][0-9]{9}$"));
        });
    }

    @Test
    void check05AppGrantsAreExactlySelectInsertUpdate() throws Exception {
        asApp((c, fx) -> assertThat(new TreeSet<>(strings(c, "SHOW GRANTS FOR CURRENT_USER"))).isEqualTo(new TreeSet<>(List.of(
                "GRANT USAGE ON *.* TO `payflow_app`@`localhost`",
                "GRANT SELECT, INSERT, UPDATE ON `payflow`.* TO `payflow_app`@`localhost`"))));
    }

    @Test
    void check06VerifierGrantsAreExactlyTheEightLines() throws Exception {
        asVerifier((c, fx) -> assertThat(new TreeSet<>(strings(c, "SHOW GRANTS FOR CURRENT_USER"))).isEqualTo(new TreeSet<>(List.of(
                "GRANT USAGE ON *.* TO `payflow_verifier`@`localhost`",
                "GRANT SELECT, INSERT ON `payflow`.* TO `payflow_verifier`@`localhost`",
                "GRANT DELETE ON `payflow`.`audit_logs` TO `payflow_verifier`@`localhost`",
                "GRANT DELETE ON `payflow`.`notifications` TO `payflow_verifier`@`localhost`",
                "GRANT DELETE ON `payflow`.`payroll_attempt_periods` TO `payflow_verifier`@`localhost`",
                "GRANT DELETE ON `payflow`.`payroll_attempts` TO `payflow_verifier`@`localhost`",
                "GRANT DELETE ON `payflow`.`salary_policy_versions` TO `payflow_verifier`@`localhost`",
                "GRANT DELETE ON `payflow`.`salary_slips` TO `payflow_verifier`@`localhost`"))));
    }

    @Test
    void check07AppSeesOnlyPayflow() throws Exception {
        asApp((c, fx) -> assertThat(new TreeSet<>(strings(c, "SHOW DATABASES")))
                .isEqualTo(new TreeSet<>(List.of("information_schema", "performance_schema", "payflow"))));
    }

    // ================================================================ 8-10: privilege boundaries

    @Test
    void check08AppCannotDelete() throws Exception {
        asApp((c, fx) -> {
            for (String table : List.of("audit_logs", "notifications", "payroll_attempts")) {
                assertError(fails(c, "DELETE FROM " + table + " WHERE id = 0"), 1142, "42000");
            }
        });
    }

    @Test
    void check09AppCannotCreateTables() throws Exception {
        asApp((c, fx) -> assertError(fails(c, "CREATE TABLE payflow.m5_probe (id INT)"), 1142, "42000"));
    }

    @Test
    void check10VerifierDeletesOnlyOnItsSixTables() throws Exception {
        asVerifier((c, fx) -> {
            long user = fx.user("FACULTY");
            long notification = fx.insert("notifications", fx.notificationRow(user));
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM notifications WHERE id = ?")) {
                ps.setLong(1, notification);
                assertThat(ps.executeUpdate()).isEqualTo(1);
            }
            assertError(fails(c, "DELETE FROM users WHERE id = ?", user), 1142, "42000");
        });
    }

    // ================================================================ 11-15: BEFORE DELETE triggers

    @Test
    void check11AuditLogDeleteIsBlockedByTrigger() throws Exception {
        asVerifier((c, fx) -> deleteBlocked(c, "audit_logs",
                fx.insert("audit_logs", fx.auditRow(null, "SYSTEM", "SYSTEM", "SCHEDULED_CHANGE_APPLIED"))));
    }

    @Test
    void check12SalarySlipDeleteIsBlockedByTrigger() throws Exception {
        asVerifier((c, fx) -> {
            PayrollContext ctx = fx.payrollContext();
            long attempt = fx.insert("payroll_attempts",
                    fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "APPROVED"));
            deleteBlocked(c, "salary_slips", fx.insert("salary_slips", fx.slipRow(ctx.entitlementId(), attempt)));
        });
    }

    @Test
    void check13AttemptPeriodDeleteIsBlockedByTrigger() throws Exception {
        asVerifier((c, fx) -> {
            PayrollContext ctx = fx.payrollContext();
            long attempt = fx.insert("payroll_attempts",
                    fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "APPROVED"));
            deleteBlocked(c, "payroll_attempt_periods",
                    fx.insert("payroll_attempt_periods", fx.periodAmountsRow(attempt, ctx.revisionId())));
        });
    }

    @Test
    void check14PolicyDeleteIsBlockedByTrigger() throws Exception {
        asVerifier((c, fx) -> {
            long v2 = fx.insert("salary_policy_versions", row(
                    "version_number", 2,
                    "effective_from", LocalDate.of(2027, 1, 1),
                    "hra_pct", SchemaFixtures.money("21.00"),
                    "da_pct", SchemaFixtures.money("10.00"),
                    "other_allowance_pct", SchemaFixtures.money("5.00"),
                    "pf_pct", SchemaFixtures.money("12.00"),
                    "professional_tax_pct", SchemaFixtures.money("1.00"),
                    "remarks", "Verification fixture",
                    "created_by_user_id", null,
                    "created_at", NOW));
            deleteBlocked(c, "salary_policy_versions", v2);
            deleteBlocked(c, "salary_policy_versions", fx.seedPolicyId());
        });
    }

    @Test
    void check15AttemptDeleteIsBlockedByTrigger() throws Exception {
        asVerifier((c, fx) -> {
            PayrollContext ctx = fx.payrollContext();
            deleteBlocked(c, "payroll_attempts", fx.insert("payroll_attempts",
                    fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "PENDING")));
        });
    }

    // ================================================================ 16-19: BEFORE UPDATE triggers

    @Test
    void check16RecordTablesRefuseUpdates() throws Exception {
        asApp((c, fx) -> {
            PayrollContext ctx = fx.payrollContext();
            long attempt = fx.insert("payroll_attempts",
                    fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "APPROVED"));
            long audit = fx.insert("audit_logs", fx.auditRow(null, "SYSTEM", "SYSTEM", "SCHEDULED_CHANGE_APPLIED"));
            long slip = fx.insert("salary_slips", fx.slipRow(ctx.entitlementId(), attempt));
            long period = fx.insert("payroll_attempt_periods", fx.periodAmountsRow(attempt, ctx.revisionId()));

            updateBlocked(c, "audit_logs", "UPDATE audit_logs SET actor_name = 'Changed' WHERE id = ?", audit);
            updateBlocked(c, "salary_slips", "UPDATE salary_slips SET slip_number = 'PF-SLIP-CHANGED' WHERE id = ?", slip);
            updateBlocked(c, "payroll_attempt_periods",
                    "UPDATE payroll_attempt_periods SET eligible_days = eligible_days - 1 WHERE id = ?", period);
            updateBlocked(c, "salary_policy_versions",
                    "UPDATE salary_policy_versions SET remarks = 'Changed' WHERE id = ?", fx.seedPolicyId());

            assertThat(strings(c, "SELECT actor_name FROM audit_logs WHERE id = " + audit)).containsExactly("SYSTEM");
            assertThat(strings(c, "SELECT remarks FROM salary_policy_versions WHERE version_number = 1"))
                    .containsExactly("Initial policy (seed)");
        });
    }

    @Test
    void check17EachProtectedAttemptColumnRefusesChange() throws Exception {
        asApp((c, fx) -> {
            PayrollContext ctx = fx.payrollContext();
            long attempt = fx.insert("payroll_attempts",
                    fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "PENDING"));
            String before = rowText(c, attempt);
            assertThat(PROTECTED_CHANGES).hasSize(19);
            for (Map.Entry<String, String> change : PROTECTED_CHANGES.entrySet()) {
                SQLException e = fails(c, "UPDATE payroll_attempts SET " + change.getKey() + " = " + change.getValue()
                        + " WHERE id = ?", attempt);
                assertError(e, 1644, "45000");
                assertThat(e.getMessage()).as(change.getKey()).contains("payroll_attempts");
            }
            assertThat(rowText(c, attempt)).isEqualTo(before);
        });
    }

    @Test
    void check18PendingAttemptCanBeApprovedOnce() throws Exception {
        asApp((c, fx) -> {
            PayrollContext ctx = fx.payrollContext();
            long attempt = fx.insert("payroll_attempts",
                    fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "PENDING"));
            long approver = fx.user("ADMIN");
            try (PreparedStatement ps = c.prepareStatement("UPDATE payroll_attempts SET decision = 'APPROVED', "
                    + "decided_by_user_id = ?, decided_at = ?, pending_marker = NULL WHERE id = ? AND decision = 'PENDING'")) {
                ps.setLong(1, approver);
                ps.setObject(2, NOW);
                ps.setLong(3, attempt);
                assertThat(ps.executeUpdate()).isEqualTo(1);
            }
            Map<String, Object> stored = new JdbcTemplate(new SingleConnectionDataSource(c, true))
                    .queryForMap("SELECT * FROM payroll_attempts WHERE id = ?", attempt);
            assertThat(stored.get("decision")).isEqualTo("APPROVED");
            assertThat(((Number) stored.get("decided_by_user_id")).longValue()).isEqualTo(approver);
            Object decidedAt = stored.get("decided_at");
            assertThat(decidedAt instanceof Timestamp t ? t.toLocalDateTime() : decidedAt).isEqualTo(NOW);
            assertThat(stored.get("pending_marker")).isNull();
        });
    }

    @Test
    void check19PendingAttemptCanBeRejectedWithReason() throws Exception {
        asApp((c, fx) -> {
            PayrollContext ctx = fx.payrollContext();
            long attempt = fx.insert("payroll_attempts",
                    fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "PENDING"));
            long approver = fx.user("ADMIN");
            try (PreparedStatement ps = c.prepareStatement("UPDATE payroll_attempts SET decision = 'REJECTED', "
                    + "decided_by_user_id = ?, decided_at = ?, rejection_reason = ?, pending_marker = NULL "
                    + "WHERE id = ? AND decision = 'PENDING'")) {
                ps.setLong(1, approver);
                ps.setObject(2, NOW);
                ps.setString(3, "Wrong unpaid days");
                ps.setLong(4, attempt);
                assertThat(ps.executeUpdate()).isEqualTo(1);
            }
            assertThat(strings(c, "SELECT CONCAT(decision, '|', rejection_reason) FROM payroll_attempts WHERE id = " + attempt))
                    .containsExactly("REJECTED|Wrong unpaid days");
        });
    }

    // ================================================================ 20-24: constraints on MySQL

    @Test
    void check20ValidPhoneIsAccepted() throws Exception {
        asApp((c, fx) -> assertThat(fx.insert("users", with(fx.userRow("FACULTY"), "phone", "9876543210"))).isPositive());
    }

    @Test
    void check21InvalidPhonesAreRejected() throws Exception {
        asApp((c, fx) -> {
            for (String phone : List.of("5123456789", "0987654321", "98765abcde")) {
                checkViolated(insertFails(c, "users", with(fx.userRow("FACULTY"), "phone", phone)), "ck_users_phone_format");
            }
        });
    }

    @Test
    void check22EveryMarkerAllowsManyNullsAndOneY() throws Exception {
        asApp((c, fx) -> {
            // 1: users.higher_admin_marker
            fx.user("ADMIN");
            fx.user("FACULTY");
            fx.user("HIGHER_ADMIN");
            duplicate(insertFails(c, "users", fx.userRow("HIGHER_ADMIN")), "uk_users_higher_admin_marker");

            // 2: employment_periods.open_marker
            long f = fx.faculty();
            fx.insert("employment_periods", fx.periodRow(f, LocalDate.of(2020, 1, 1), LocalDate.of(2020, 6, 30)));
            fx.insert("employment_periods", fx.periodRow(f, LocalDate.of(2021, 1, 1), LocalDate.of(2021, 6, 30)));
            fx.insert("employment_periods", fx.periodRow(f, LocalDate.of(2022, 1, 1), null));
            duplicate(insertFails(c, "employment_periods", fx.periodRow(f, LocalDate.of(2023, 1, 1), null)),
                    "uk_employment_periods_open_marker");

            // 3: account_status_changes.scheduled_marker
            long u = fx.user("FACULTY");
            long actor = fx.user("ADMIN");
            fx.insert("account_status_changes", fx.statusChangeRow(u, actor, "APPLIED"));
            fx.insert("account_status_changes", fx.statusChangeRow(u, actor, "APPLIED"));
            fx.insert("account_status_changes", fx.statusChangeRow(u, actor, "SCHEDULED"));
            duplicate(insertFails(c, "account_status_changes", fx.statusChangeRow(u, actor, "SCHEDULED")),
                    "uk_account_status_changes_scheduled_marker");

            // 4: profile_change_requests.pending_marker
            long target = fx.user("FACULTY");
            fx.insert("profile_change_requests", fx.profileRequestRow(target, "APPROVED"));
            fx.insert("profile_change_requests", fx.profileRequestRow(target, "REJECTED"));
            fx.insert("profile_change_requests", fx.profileRequestRow(target, "PENDING"));
            duplicate(insertFails(c, "profile_change_requests", fx.profileRequestRow(target, "PENDING")),
                    "uk_profile_change_requests_pending_marker");

            // 5: salary_revisions.pending_marker
            long rf = fx.faculty();
            fx.insert("salary_revisions", fx.revisionRow(rf, "REJECTED", null));
            fx.insert("salary_revisions", fx.revisionRow(rf, "WITHDRAWN", null));
            fx.insert("salary_revisions", fx.revisionRow(rf, "PENDING_APPROVAL", 202601));
            duplicate(insertFails(c, "salary_revisions", fx.revisionRow(rf, "PENDING_APPROVAL", 202602)),
                    "uk_salary_revisions_pending_marker");

            // 6: lop_correction_requests.pending_marker
            long lop = fx.lop(fx.faculty(), 2026, 11);
            fx.insert("lop_correction_requests", fx.lopRequestRow(lop, "APPROVED"));
            fx.insert("lop_correction_requests", fx.lopRequestRow(lop, "REJECTED"));
            fx.insert("lop_correction_requests", fx.lopRequestRow(lop, "PENDING"));
            duplicate(insertFails(c, "lop_correction_requests", fx.lopRequestRow(lop, "PENDING")),
                    "uk_lop_correction_requests_pending_marker");

            // 7: payroll_batch_items.reservation_marker
            PayrollContext items = fx.payrollContext();
            fx.insert("payroll_batch_items", fx.excludedItemRow(items.facultyId(), fx.batch()));
            fx.insert("payroll_batch_items", fx.excludedItemRow(items.facultyId(), fx.batch()));
            fx.insert("payroll_batch_items", fx.queuedItemRow(items, fx.batch(), 1, null));
            duplicate(insertFails(c, "payroll_batch_items", fx.queuedItemRow(items, fx.batch(), 1, null)),
                    "uk_payroll_batch_items_reservation");

            // 8: payroll_attempts.pending_marker
            PayrollContext ctx = fx.payrollContext();
            fx.insert("payroll_attempts", fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "REJECTED"));
            fx.insert("payroll_attempts", fx.attemptRow(ctx.entitlementId(), 2, ctx.batchId(), ctx.lopId(), "REJECTED"));
            fx.insert("payroll_attempts", fx.attemptRow(ctx.entitlementId(), 3, ctx.batchId(), ctx.lopId(), "PENDING"));
            duplicate(insertFails(c, "payroll_attempts",
                    fx.attemptRow(ctx.entitlementId(), 4, ctx.batchId(), ctx.lopId(), "PENDING")),
                    "uk_payroll_attempts_pending_marker");
        });
    }

    @Test
    void check23OneEntitlementPerFacultyMonth() throws Exception {
        asApp((c, fx) -> {
            long f = fx.faculty();
            fx.entitlement(f, 2026, 12);
            duplicate(insertFails(c, "payroll_entitlements", fx.entitlementRow(f, 2026, 12)),
                    "uk_payroll_entitlements_faculty_month");
        });
    }

    @Test
    void check24ApprovedSingleRowChecks() throws Exception {
        asApp((c, fx) -> {
            // 8a: a deactivation needs a reason
            long u = fx.user("FACULTY");
            long actor = fx.user("ADMIN");
            checkViolated(insertFails(c, "account_status_changes",
                    with(fx.statusChangeRow(u, actor, "APPLIED"), "reason_code", null)),
                    "ck_account_status_changes_deactivation_reason");

            // 8b: an OPEN deferral has no entitlement
            PayrollContext d = fx.payrollContext();
            checkViolated(insertFails(c, "payroll_deferrals",
                    fx.deferralRow(d.facultyId(), d.revisionId(), "OPEN", d.entitlementId())),
                    "ck_payroll_deferrals_entitlement");

            // 8c: a resubmitted attempt needs a correction note
            checkViolated(insertFails(c, "payroll_attempts", with(
                    fx.attemptRow(d.entitlementId(), 2, d.batchId(), d.lopId(), "REJECTED"), "correction_note", null)),
                    "ck_payroll_attempts_correction_note");

            // 9A: QUEUED note rule, both ways
            PayrollContext q = fx.payrollContext();
            checkViolated(insertFails(c, "payroll_batch_items", fx.queuedItemRow(q, q.batchId(), 1, "Unexpected note")),
                    "ck_payroll_batch_items_queued");
            checkViolated(insertFails(c, "payroll_batch_items", fx.queuedItemRow(q, q.batchId(), 2, null)),
                    "ck_payroll_batch_items_queued");

            // 10A: a known user needs a role
            checkViolated(insertFails(c, "audit_logs", fx.auditRow(fx.user("ADMIN"), "First Last", null, "LOGIN_FAILED")),
                    "ck_audit_logs_actor_role");

            // A 1,001-character note is refused by the column (strict mode)
            PayrollContext longNote = fx.payrollContext();
            SQLException tooLong = insertFails(c, "payroll_batch_items",
                    fx.queuedItemRow(longNote, longNote.batchId(), 2, "n".repeat(1001)));
            assertError(tooLong, 1406, "22001");
            assertThat(tooLong.getMessage()).contains("correction_note");

            // The four positive inserts
            PayrollContext first = fx.payrollContext();
            assertThat(fx.insert("payroll_batch_items", fx.queuedItemRow(first, first.batchId(), 1, null))).isPositive();
            PayrollContext second = fx.payrollContext();
            assertThat(fx.insert("payroll_batch_items",
                    fx.queuedItemRow(second, second.batchId(), 2, "Corrected unpaid days from 2 to 1"))).isPositive();
            assertThat(fx.insert("audit_logs", with(fx.auditRow(null, "ANONYMOUS", null, "LOGIN_FAILED"),
                    "outcome", "FAILURE", "new_values", "{\"email\":\"stranger@example.com\"}"))).isPositive();
            long known = fx.user("FACULTY");
            assertThat(fx.insert("audit_logs", with(fx.auditRow(known, "First Last", "FACULTY", "LOGIN_FAILED"),
                    "outcome", "FAILURE"))).isPositive();
        });
    }

    // ================================================================ helpers

    @FunctionalInterface
    private interface Check {
        void run(Connection connection, SchemaFixtures fixtures) throws Exception;
    }

    private static void asApp(Check check) throws Exception {
        run(env("PAYFLOW_DB_USERNAME"), env("PAYFLOW_DB_PASSWORD"), check);
    }

    private static void asVerifier(Check check) throws Exception {
        run(env("PAYFLOW_VERIFY_USERNAME"), env("PAYFLOW_VERIFY_PASSWORD"), check);
    }

    /** One transaction per check, always rolled back. */
    private static void run(String user, String password, Check check) throws Exception {
        try (Connection c = DriverManager.getConnection(env("PAYFLOW_DB_URL"), user, password)) {
            c.setAutoCommit(false);
            try {
                check.run(c, new SchemaFixtures(new JdbcTemplate(new SingleConnectionDataSource(c, true))));
            } finally {
                c.rollback();
            }
        }
    }

    private static String env(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is not set in this window; load .env as the README describes");
        }
        return value;
    }

    private static List<String> strings(Connection c, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }

    /** Runs a statement that must fail and returns its exception. */
    private static SQLException fails(Connection c, String sql, Object... params) {
        return assertThrows(SQLException.class, () -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                for (int i = 0; i < params.length; i++) {
                    ps.setObject(i + 1, params[i]);
                }
                ps.execute();
            }
        }, sql);
    }

    private static SQLException insertFails(Connection c, String table, Map<String, Object> row) {
        String marks = row.keySet().stream().map(k -> "?").collect(Collectors.joining(", "));
        return fails(c, "INSERT INTO " + table + " (" + String.join(", ", row.keySet()) + ") VALUES (" + marks + ")",
                row.values().toArray());
    }

    private static void assertError(SQLException e, int code, String sqlState) {
        assertThat(e.getErrorCode()).as("error code; message: %s", e.getMessage()).isEqualTo(code);
        assertThat(e.getSQLState()).as("SQLSTATE; message: %s", e.getMessage()).isEqualTo(sqlState);
    }

    private static void checkViolated(SQLException e, String constraint) {
        assertError(e, 3819, "HY000");
        assertThat(e.getMessage()).contains("'" + constraint + "'");
    }

    private static void duplicate(SQLException e, String key) {
        assertError(e, 1062, "23000");
        assertThat(e.getMessage()).contains(key);
    }

    private static long count(Connection c, String table, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM " + table + " WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** A trigger refusal: 1644/45000, the message names the table, and the row survives. */
    private static void deleteBlocked(Connection c, String table, long id) throws SQLException {
        assertThat(count(c, table, id)).isEqualTo(1);
        SQLException e = fails(c, "DELETE FROM " + table + " WHERE id = ?", id);
        assertError(e, 1644, "45000");
        assertThat(e.getMessage()).contains(table);
        assertThat(count(c, table, id)).as("row still present").isEqualTo(1);
    }

    private static void updateBlocked(Connection c, String table, String sql, long id) {
        SQLException e = fails(c, sql, id);
        assertError(e, 1644, "45000");
        assertThat(e.getMessage()).contains(table);
    }

    private static String rowText(Connection c, long attemptId) throws SQLException {
        return new JdbcTemplate(new SingleConnectionDataSource(c, true))
                .queryForMap("SELECT * FROM payroll_attempts WHERE id = ?", attemptId).toString();
    }
}
