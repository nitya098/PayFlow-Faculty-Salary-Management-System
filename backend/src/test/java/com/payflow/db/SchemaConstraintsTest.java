package com.payflow.db;

import static com.payflow.db.SchemaFixtures.NOW;
import static com.payflow.db.SchemaFixtures.money;
import static com.payflow.db.SchemaFixtures.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.db.SchemaFixtures.PayrollContext;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every database constraint of the common migrations, exercised on H2 with explicit values
 * in every insert. Each test runs in a transaction that is rolled back. A rejected insert
 * must name the expected constraint, so a test can't pass because of a different rule.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SchemaConstraintsTest {

    @Autowired
    private JdbcTemplate jdbc;

    private SchemaFixtures fx;

    @BeforeEach
    void setUp() {
        fx = new SchemaFixtures(jdbc);
    }

    private long insert(String table, Map<String, Object> row) {
        return fx.insert(table, row);
    }

    private void accepted(String table, Map<String, Object> row) {
        assertThatCode(() -> insert(table, row)).doesNotThrowAnyException();
    }

    /** The insert must fail on a database constraint whose name is one of {@code constraints}. */
    private void rejected(String table, Map<String, Object> row, String... constraints) {
        assertThatThrownBy(() -> insert(table, row))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(e -> assertThat(Arrays.stream(constraints).anyMatch(c -> e.getMessage().contains(c)))
                        .as("message names one of %s: %s", Arrays.toString(constraints), e.getMessage())
                        .isTrue());
    }

    // =========================================================== the eight marker columns

    @Nested
    class Markers {

        @Test
        void marker1AtMostOneHigherAdmin() {
            fx.user("ADMIN");
            fx.user("FACULTY"); // two NULL markers are fine
            fx.user("HIGHER_ADMIN");
            rejected("users", fx.userRow("HIGHER_ADMIN"), "uk_users_higher_admin_marker");
        }

        @Test
        void marker1TieWithRole() {
            rejected("users", with(fx.userRow("HIGHER_ADMIN"), "higher_admin_marker", null), "ck_users_higher_admin_marker");
            rejected("users", with(fx.userRow("ADMIN"), "higher_admin_marker", "Y"), "ck_users_higher_admin_marker");
            rejected("users", with(fx.userRow("HIGHER_ADMIN"), "higher_admin_marker", "N"), "ck_users_higher_admin_marker");
        }

        @Test
        void marker2AtMostOneOpenPeriod() {
            long f = fx.faculty();
            insert("employment_periods", fx.periodRow(f, LocalDate.of(2020, 1, 1), LocalDate.of(2020, 6, 30)));
            insert("employment_periods", fx.periodRow(f, LocalDate.of(2021, 1, 1), LocalDate.of(2021, 6, 30)));
            insert("employment_periods", fx.periodRow(f, LocalDate.of(2022, 1, 1), null));
            rejected("employment_periods", fx.periodRow(f, LocalDate.of(2023, 1, 1), null), "uk_employment_periods_open_marker");
        }

        @Test
        void marker2TieWithEndDate() {
            long f = fx.faculty();
            rejected("employment_periods", with(fx.periodRow(f, LocalDate.of(2022, 1, 1), null), "open_marker", null),
                    "ck_employment_periods_open_marker");
            rejected("employment_periods",
                    with(fx.periodRow(f, LocalDate.of(2022, 1, 1), LocalDate.of(2022, 2, 1)), "open_marker", "Y"),
                    "ck_employment_periods_open_marker");
        }

        @Test
        void marker3AtMostOneScheduledChange() {
            long u = fx.user("FACULTY");
            long actor = fx.user("ADMIN");
            insert("account_status_changes", fx.statusChangeRow(u, actor, "APPLIED"));
            insert("account_status_changes", fx.statusChangeRow(u, actor, "APPLIED"));
            insert("account_status_changes", fx.statusChangeRow(u, actor, "SCHEDULED"));
            rejected("account_status_changes", fx.statusChangeRow(u, actor, "SCHEDULED"),
                    "uk_account_status_changes_scheduled_marker");
        }

        @Test
        void marker3TieWithState() {
            long u = fx.user("FACULTY");
            long actor = fx.user("ADMIN");
            rejected("account_status_changes", with(fx.statusChangeRow(u, actor, "SCHEDULED"), "scheduled_marker", null),
                    "ck_account_status_changes_scheduled_marker");
            rejected("account_status_changes", with(fx.statusChangeRow(u, actor, "APPLIED"), "scheduled_marker", "Y"),
                    "ck_account_status_changes_scheduled_marker");
        }

        @Test
        void marker4AtMostOnePendingProfileRequest() {
            long u = fx.user("FACULTY");
            insert("profile_change_requests", fx.profileRequestRow(u, "APPROVED"));
            insert("profile_change_requests", fx.profileRequestRow(u, "REJECTED"));
            insert("profile_change_requests", fx.profileRequestRow(u, "PENDING"));
            rejected("profile_change_requests", fx.profileRequestRow(u, "PENDING"), "uk_profile_change_requests_pending_marker");
        }

        @Test
        void marker4TieWithStatus() {
            long u = fx.user("FACULTY");
            rejected("profile_change_requests", with(fx.profileRequestRow(u, "PENDING"), "pending_marker", null),
                    "ck_profile_change_requests_pending_marker");
            rejected("profile_change_requests", with(fx.profileRequestRow(u, "APPROVED"), "pending_marker", "Y"),
                    "ck_profile_change_requests_pending_marker");
        }

        @Test
        void marker5AtMostOnePendingRevision() {
            long f = fx.faculty();
            insert("salary_revisions", fx.revisionRow(f, "REJECTED", null));
            insert("salary_revisions", fx.revisionRow(f, "WITHDRAWN", null));
            insert("salary_revisions", fx.revisionRow(f, "PENDING_APPROVAL", 202601));
            rejected("salary_revisions", fx.revisionRow(f, "PENDING_APPROVAL", 202602), "uk_salary_revisions_pending_marker");
        }

        @Test
        void marker5TieWithStatus() {
            long f = fx.faculty();
            rejected("salary_revisions", with(fx.revisionRow(f, "PENDING_APPROVAL", 202601), "pending_marker", null),
                    "ck_salary_revisions_pending_marker");
            rejected("salary_revisions", with(fx.revisionRow(f, "APPROVED", 202601), "pending_marker", "Y"),
                    "ck_salary_revisions_pending_marker");
        }

        @Test
        void marker6AtMostOnePendingLopRequest() {
            long lop = fx.lop(fx.faculty(), 2026, 11);
            insert("lop_correction_requests", fx.lopRequestRow(lop, "APPROVED"));
            insert("lop_correction_requests", fx.lopRequestRow(lop, "REJECTED"));
            insert("lop_correction_requests", fx.lopRequestRow(lop, "PENDING"));
            rejected("lop_correction_requests", fx.lopRequestRow(lop, "PENDING"), "uk_lop_correction_requests_pending_marker");
        }

        @Test
        void marker6TieWithStatus() {
            long lop = fx.lop(fx.faculty(), 2026, 11);
            rejected("lop_correction_requests", with(fx.lopRequestRow(lop, "PENDING"), "pending_marker", null),
                    "ck_lop_correction_requests_pending_marker");
            rejected("lop_correction_requests", with(fx.lopRequestRow(lop, "APPROVED"), "pending_marker", "Y"),
                    "ck_lop_correction_requests_pending_marker");
        }

        @Test
        void marker7OneReservationPerFacultyMonth() {
            PayrollContext ctx = fx.payrollContext();
            insert("payroll_batch_items", fx.excludedItemRow(ctx.facultyId(), fx.batch()));
            insert("payroll_batch_items", fx.excludedItemRow(ctx.facultyId(), fx.batch()));
            insert("payroll_batch_items", fx.queuedItemRow(ctx, fx.batch(), 1, null));
            rejected("payroll_batch_items", fx.queuedItemRow(ctx, fx.batch(), 1, null), "uk_payroll_batch_items_reservation");
        }

        @Test
        void marker7TieWithItemStatus() {
            PayrollContext ctx = fx.payrollContext();
            rejected("payroll_batch_items", with(fx.queuedItemRow(ctx, ctx.batchId(), 1, null), "reservation_marker", null),
                    "ck_payroll_batch_items_reservation_marker");
            rejected("payroll_batch_items", with(fx.excludedItemRow(ctx.facultyId(), ctx.batchId()), "reservation_marker", "Y"),
                    "ck_payroll_batch_items_reservation_marker", "ck_payroll_batch_items_excluded");
        }

        @Test
        void marker8AtMostOnePendingAttempt() {
            PayrollContext ctx = fx.payrollContext();
            insert("payroll_attempts", fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "REJECTED"));
            insert("payroll_attempts", fx.attemptRow(ctx.entitlementId(), 2, ctx.batchId(), ctx.lopId(), "REJECTED"));
            insert("payroll_attempts", fx.attemptRow(ctx.entitlementId(), 3, ctx.batchId(), ctx.lopId(), "PENDING"));
            rejected("payroll_attempts", fx.attemptRow(ctx.entitlementId(), 4, ctx.batchId(), ctx.lopId(), "PENDING"),
                    "uk_payroll_attempts_pending_marker");
        }

        @Test
        void marker8TieWithDecision() {
            PayrollContext ctx = fx.payrollContext();
            rejected("payroll_attempts",
                    with(fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "PENDING"), "pending_marker", null),
                    "ck_payroll_attempts_pending_marker");
            rejected("payroll_attempts",
                    with(fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "APPROVED"), "pending_marker", "Y"),
                    "ck_payroll_attempts_pending_marker");
        }
    }

    // =========================================================== uniqueness

    @Nested
    class Uniqueness {

        @Test
        void emailIsUniqueCaseInsensitively() {
            Map<String, Object> first = fx.userRow("ADMIN");
            insert("users", first);
            rejected("users", with(fx.userRow("ADMIN"), "email", "OTHER@example.com",
                    "email_normalized", first.get("email_normalized")), "uk_users_email_normalized");
        }

        @Test
        void oneLiveSalaryStartPerFacultyMonth() {
            long f = fx.faculty();
            insert("salary_revisions", fx.revisionRow(f, "REJECTED", null));
            insert("salary_revisions", fx.revisionRow(f, "SUPERSEDED", null)); // released months
            insert("salary_revisions", fx.revisionRow(f, "APPROVED", 202601));
            rejected("salary_revisions", fx.revisionRow(f, "APPROVED", 202601), "uk_salary_revisions_month_key");
        }

        @Test
        void oneEntitlementPerFacultyMonth() {
            long f = fx.faculty();
            fx.entitlement(f, 2026, 12);
            accepted("payroll_entitlements", fx.entitlementRow(f, 2026, 11));
            rejected("payroll_entitlements", fx.entitlementRow(f, 2026, 12), "uk_payroll_entitlements_faculty_month");
        }

        @Test
        void idempotencyKeyAndBatchReferenceAreUnique() {
            Map<String, Object> first = fx.batchRow("BULK");
            insert("payroll_batches", first);
            rejected("payroll_batches", with(fx.batchRow("BULK"), "idempotency_key", first.get("idempotency_key")),
                    "uk_payroll_batches_idempotency_key");
            rejected("payroll_batches", with(fx.batchRow("BULK"), "batch_reference", first.get("batch_reference")),
                    "uk_payroll_batches_batch_reference");
        }

        @Test
        void otherBusinessKeysAreUnique() {
            long f = fx.faculty();
            fx.lop(f, 2026, 5);
            rejected("lop_records", fx.lopRow(f, 2026, 5), "uk_lop_records_faculty_month");

            long request = insert("profile_change_requests", fx.profileRequestRow(fx.user("FACULTY"), "APPROVED"));
            insert("profile_change_items", fx.profileItemRow(request, "PHONE"));
            rejected("profile_change_items", fx.profileItemRow(request, "PHONE"), "uk_profile_change_items_request_field");

            Map<String, Object> token = fx.tokenRow(fx.user("ADMIN"));
            insert("account_tokens", token);
            rejected("account_tokens", with(fx.tokenRow(fx.user("ADMIN")), "token_hash", token.get("token_hash")),
                    "uk_account_tokens_token_hash");
        }

        @Test
        void oneSlipPerEntitlementAndAttempt() {
            PayrollContext ctx = fx.payrollContext();
            long attempt = insert("payroll_attempts",
                    fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "APPROVED"));
            insert("salary_slips", fx.slipRow(ctx.entitlementId(), attempt));
            rejected("salary_slips", fx.slipRow(ctx.entitlementId(), attempt), "uk_salary_slips_entitlement",
                    "uk_salary_slips_attempt");
        }
    }

    // =========================================================== CHECK IN lists

    @Test
    void everyCheckInListRejectsAnUnknownValue() {
        long u = fx.user("FACULTY");
        long actor = fx.user("ADMIN");
        PayrollContext ctx = fx.payrollContext();
        long request = insert("profile_change_requests", fx.profileRequestRow(fx.user("FACULTY"), "APPROVED"));
        long lop = fx.lop(fx.faculty(), 2026, 3);

        rejected("users", with(fx.userRow("ADMIN"), "role", "BOSS"), "ck_users_role");
        rejected("users", with(fx.userRow("ADMIN"), "account_status", "LOCKED"), "ck_users_account_status");
        rejected("faculty", with(fx.facultyRow(fx.user("FACULTY")), "designation", "DEAN"), "ck_faculty_designation");
        rejected("faculty", with(fx.facultyRow(fx.user("FACULTY")), "employment_status", "RETIRED"),
                "ck_faculty_employment_status");
        rejected("account_tokens", with(fx.tokenRow(u), "token_type", "LOGIN"), "ck_account_tokens_token_type");
        rejected("account_status_changes", with(fx.statusChangeRow(u, actor, "APPLIED"), "change_type", "SUSPENSION"),
                "ck_account_status_changes_change_type");
        rejected("account_status_changes", with(fx.statusChangeRow(u, actor, "APPLIED"), "reason_code", "BORED"),
                "ck_account_status_changes_reason_code");
        rejected("account_status_changes", with(fx.statusChangeRow(u, actor, "APPLIED"), "state", "DONE"),
                "ck_account_status_changes_state");
        rejected("profile_change_requests", with(fx.profileRequestRow(u, "APPROVED"), "request_kind", "HA_SELF"),
                "ck_profile_change_requests_request_kind");
        rejected("profile_change_requests", with(fx.profileRequestRow(u, "APPROVED"), "approver_role", "FACULTY"),
                "ck_profile_change_requests_approver_role");
        rejected("profile_change_requests", with(fx.profileRequestRow(u, "APPROVED"), "status", "CANCELLED"),
                "ck_profile_change_requests_status");
        rejected("profile_change_items", fx.profileItemRow(request, "SALARY"), "ck_profile_change_items_field_name");
        rejected("salary_revisions", with(fx.revisionRow(ctx.facultyId(), "APPROVED", 202605), "revision_type", "BONUS"),
                "ck_salary_revisions_revision_type");
        rejected("salary_revisions", with(fx.revisionRow(ctx.facultyId(), "APPROVED", 202605), "status", "DRAFT"),
                "ck_salary_revisions_status", "ck_salary_revisions_month_key_status");
        rejected("lop_correction_requests", with(fx.lopRequestRow(lop, "APPROVED"), "status", "CANCELLED"),
                "ck_lop_correction_requests_status");
        rejected("payroll_batches", with(fx.batchRow("BULK"), "batch_type", "MANUAL"), "ck_payroll_batches_batch_type");
        rejected("payroll_batches", with(fx.batchRow("BULK"), "processing_status", "FAILED"),
                "ck_payroll_batches_processing_status", "ck_payroll_batches_finished_fields");
        rejected("payroll_entitlements", with(fx.entitlementRow(ctx.facultyId(), 2025, 1), "submission_basis", "ARREARS"),
                "ck_payroll_entitlements_submission_basis");
        rejected("payroll_entitlements", with(fx.entitlementRow(ctx.facultyId(), 2025, 2), "status", "PAID"),
                "ck_payroll_entitlements_status");
        rejected("payroll_deferrals",
                with(fx.deferralRow(ctx.facultyId(), ctx.revisionId(), "OPEN", null), "block_reason", "OTHER"),
                "ck_payroll_deferrals_block_reason");
        rejected("payroll_deferrals",
                with(fx.deferralRow(ctx.facultyId(), ctx.revisionId(), "OPEN", null), "revision_outcome", "SUPERSEDED"),
                "ck_payroll_deferrals_revision_outcome");
        rejected("payroll_deferrals",
                with(fx.deferralRow(ctx.facultyId(), ctx.revisionId(), "OPEN", null), "status", "EXPIRED"),
                "ck_payroll_deferrals_status", "ck_payroll_deferrals_entitlement");
        rejected("payroll_attempts",
                with(fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "APPROVED"), "decision", "ON_HOLD"),
                "ck_payroll_attempts_decision");
        rejected("payroll_attempts",
                with(fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "APPROVED"), "period_count", 3),
                "ck_payroll_attempts_period_count");
        rejected("payroll_batch_items", with(fx.excludedItemRow(ctx.facultyId(), ctx.batchId()), "item_status", "PAUSED"),
                "ck_payroll_batch_items_item_status");
        rejected("payroll_batch_items", with(fx.excludedItemRow(ctx.facultyId(), ctx.batchId()), "reason_code", "BUDGET"),
                "ck_payroll_batch_items_reason_code");
        rejected("audit_logs", fx.auditRow(actor, "Admin", "AUDITOR", "LOGIN"), "ck_audit_logs_actor_role_value");
        rejected("audit_logs", with(fx.auditRow(actor, "Admin", "ADMIN", "LOGIN"), "outcome", "MAYBE"),
                "ck_audit_logs_outcome");
    }

    // =========================================================== numeric ranges and arithmetic

    @Test
    void salaryRevisionArithmeticAndAmounts() {
        long f = fx.faculty();
        Map<String, Object> ok = fx.revisionRow(f, "APPROVED", 202601);
        rejected("salary_revisions", with(ok, "gross_amount", money("13499.00"), "net_amount", money("12199.00")),
                "ck_salary_revisions_gross_sum");
        rejected("salary_revisions", with(ok, "total_deductions", money("1301.00"), "net_amount", money("12199.00")),
                "ck_salary_revisions_deductions_sum");
        rejected("salary_revisions", with(ok, "net_amount", money("12199.00")), "ck_salary_revisions_net_difference");
        rejected("salary_revisions", with(ok, "basic_pay", money("0.00"), "gross_amount", money("3500.00"),
                "net_amount", money("2200.00")), "ck_salary_revisions_basic_pay");
        rejected("salary_revisions", with(ok, "pf_amount", money("13400.00"), "total_deductions", money("13500.00"),
                "net_amount", money("0.00")), "ck_salary_revisions_net_amount");
        rejected("salary_revisions", with(ok, "hra_pct", money("100.01")), "ck_salary_revisions_hra_pct");
        rejected("salary_revisions", with(ok, "professional_tax_pct", money("-0.01")),
                "ck_salary_revisions_professional_tax_pct");
        accepted("salary_revisions", ok);
    }

    @Test
    void percentageRangesOnPolicyAndPeriods() {
        Map<String, Object> policy = SchemaFixtures.row(
                "version_number", 2, "effective_from", LocalDate.of(2027, 1, 1),
                "hra_pct", money("20.00"), "da_pct", money("10.00"), "other_allowance_pct", money("5.00"),
                "pf_pct", money("12.00"), "professional_tax_pct", money("1.00"),
                "remarks", null, "created_by_user_id", null, "created_at", NOW);
        rejected("salary_policy_versions", with(policy, "da_pct", money("100.50")), "ck_salary_policy_versions_da_pct");
        rejected("salary_policy_versions", with(policy, "pf_pct", money("-1.00")), "ck_salary_policy_versions_pf_pct");
        rejected("salary_policy_versions", with(policy, "version_number", 1), "uk_salary_policy_versions_version_number");
        accepted("salary_policy_versions", policy);
    }

    @Test
    void attemptAndPeriodAmounts() {
        PayrollContext ctx = fx.payrollContext();
        Map<String, Object> attempt = fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "APPROVED");
        rejected("payroll_attempts", with(attempt, "net_amount", money("0.00")), "ck_payroll_attempts_net_amount");
        rejected("payroll_attempts", with(attempt, "unpaid_days", 32), "ck_payroll_attempts_unpaid_days");
        rejected("payroll_attempts", with(attempt, "days_in_month", 27, "eligible_days", 20),
                "ck_payroll_attempts_days_in_month");
        long attemptId = insert("payroll_attempts", attempt);

        Map<String, Object> period = fx.periodAmountsRow(attemptId, ctx.revisionId());
        rejected("payroll_attempt_periods", with(period, "gross_amount", money("13500.01")),
                "ck_payroll_attempt_periods_gross_sum");
        rejected("payroll_attempt_periods", with(period, "period_number", 3), "ck_payroll_attempt_periods_period_number");
        rejected("payroll_attempt_periods", with(period, "hra_pct", money("101.00")), "ck_payroll_attempt_periods_hra_pct");
        insert("payroll_attempt_periods", period);
        rejected("payroll_attempt_periods", period, "uk_payroll_attempt_periods_attempt_period");
        accepted("payroll_attempt_periods", with(period, "period_number", 2));
    }

    @Test
    void monthYearAndDayRanges() {
        long f = fx.faculty();
        rejected("lop_records", fx.lopRow(f, 1999, 5), "ck_lop_records_salary_year");
        rejected("lop_records", fx.lopRow(f, 2026, 13), "ck_lop_records_salary_month");
        rejected("lop_records", with(fx.lopRow(f, 2026, 1), "unpaid_days", 32), "ck_lop_records_unpaid_days");
        rejected("lop_correction_requests", with(fx.lopRequestRow(fx.lop(f, 2026, 2), "APPROVED"),
                "requested_unpaid_days", 32), "ck_lop_correction_requests_requested_days");
        rejected("payroll_batches", with(fx.batchRow("BULK"), "salary_month", 0), "ck_payroll_batches_salary_month");
        rejected("payroll_entitlements", fx.entitlementRow(f, 2026, 13), "ck_payroll_entitlements_salary_month");
        PayrollContext ctx = fx.payrollContext();
        rejected("payroll_deferrals", with(fx.deferralRow(f, ctx.revisionId(), "OPEN", null), "salary_month", 13),
                "ck_payroll_deferrals_salary_month");
        rejected("payroll_batch_items", with(fx.excludedItemRow(f, ctx.batchId()), "salary_month", 13),
                "ck_payroll_batch_items_salary_month");
        rejected("payroll_batch_items", with(fx.excludedItemRow(f, ctx.batchId()), "expected_net", money("0.00")),
                "ck_payroll_batch_items_expected_net");
    }

    @Test
    void employeeIdCounterHasASingleRow() {
        rejected("employee_id_counter", SchemaFixtures.row("id", 2, "next_value", 1), "ck_employee_id_counter_single_row");
    }

    @Test
    void employmentPeriodDates() {
        long f = fx.faculty();
        rejected("employment_periods", fx.periodRow(f, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 4, 30)),
                "ck_employment_periods_dates");
        accepted("employment_periods", fx.periodRow(f, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 1)));
        rejected("employment_periods", fx.periodRow(f, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 1)),
                "uk_employment_periods_faculty_start");
    }

    @Test
    void effectiveMonthKeyFollowsStatus() {
        long f = fx.faculty();
        rejected("salary_revisions", fx.revisionRow(f, "PENDING_APPROVAL", null), "ck_salary_revisions_month_key_status");
        rejected("salary_revisions", fx.revisionRow(f, "APPROVED", null), "ck_salary_revisions_month_key_status");
        rejected("salary_revisions", fx.revisionRow(f, "REJECTED", 202601), "ck_salary_revisions_month_key_status");
        rejected("salary_revisions", fx.revisionRow(f, "WITHDRAWN", 202601), "ck_salary_revisions_month_key_status");
        rejected("salary_revisions", fx.revisionRow(f, "SUPERSEDED", 202601), "ck_salary_revisions_month_key_status");
    }

    @Test
    void reasonsRequiredByStatus() {
        long u = fx.user("FACULTY");
        long actor = fx.user("ADMIN");
        PayrollContext ctx = fx.payrollContext();
        rejected("account_status_changes", with(fx.statusChangeRow(u, actor, "VOIDED"), "void_reason", null),
                "ck_account_status_changes_void_reason");
        rejected("profile_change_requests", with(fx.profileRequestRow(u, "REJECTED"), "rejection_reason", null),
                "ck_profile_change_requests_rejection_reason");
        rejected("salary_revisions", with(fx.revisionRow(ctx.facultyId(), "REJECTED", null), "rejection_reason", null),
                "ck_salary_revisions_rejection_reason");
        rejected("salary_revisions", with(fx.revisionRow(ctx.facultyId(), "WITHDRAWN", null), "closure_reason", null),
                "ck_salary_revisions_closure_reason");
        rejected("salary_revisions", with(fx.revisionRow(ctx.facultyId(), "SUPERSEDED", null), "closure_reason", null),
                "ck_salary_revisions_closure_reason");
        rejected("lop_correction_requests", with(fx.lopRequestRow(ctx.lopId(), "REJECTED"), "rejection_reason", null),
                "ck_lop_correction_requests_rejection_reason");
        rejected("payroll_attempts", with(fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "REJECTED"),
                "rejection_reason", null), "ck_payroll_attempts_rejection_reason");
    }

    @Test
    void batchFinishedFieldsFollowProcessingStatus() {
        Map<String, Object> processing = fx.batchRow("BULK");
        rejected("payroll_batches", with(processing, "processing_status", "COMPLETED"), "ck_payroll_batches_finished_fields");
        rejected("payroll_batches", with(fx.batchRow("BULK"), "processing_finished_at", NOW),
                "ck_payroll_batches_finished_fields");
        accepted("payroll_batches", with(fx.batchRow("BULK"), "processing_status", "PARTIALLY_COMPLETED",
                "submitted_count", 0, "excluded_count", 1, "submitted_total_net", money("0.00"),
                "processing_finished_at", NOW));
    }

    @Test
    void batchItemStateConsistency() {
        PayrollContext ctx = fx.payrollContext();
        long attempt = insert("payroll_attempts",
                fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "PENDING"));
        Map<String, Object> excluded = fx.excludedItemRow(ctx.facultyId(), ctx.batchId());

        // SUBMITTED needs its attempt; EXCLUDED needs its reason.
        rejected("payroll_batch_items", with(excluded, "item_status", "SUBMITTED", "reason_code", null),
                "ck_payroll_batch_items_submitted");
        rejected("payroll_batch_items", with(excluded, "reason_code", null), "ck_payroll_batch_items_excluded");

        // QUEUED needs every frozen input, and no attempt or reason yet.
        Map<String, Object> queued = fx.queuedItemRow(ctx, ctx.batchId(), 1, null);
        for (String frozen : new String[] {"calculation_version", "days_in_month", "eligible_days",
                "employment_fingerprint", "lop_record_id", "lop_record_version", "unpaid_days", "period_count",
                "p1_revision_id", "p1_start", "p1_end", "p1_eligible_days", "expected_attempt_number",
                "expected_gross", "expected_total_deductions", "expected_net"}) {
            rejected("payroll_batch_items", with(queued, frozen, null), "ck_payroll_batch_items_queued");
        }
        rejected("payroll_batch_items", with(queued, "attempt_id", attempt), "ck_payroll_batch_items_queued");
        rejected("payroll_batch_items", with(queued, "reason_code", "ALREADY_SUBMITTED"), "ck_payroll_batch_items_queued");

        // QUEUED p2 consistency, both directions.
        rejected("payroll_batch_items", with(queued, "period_count", 2), "ck_payroll_batch_items_p2");
        rejected("payroll_batch_items", with(queued, "p2_eligible_days", 5), "ck_payroll_batch_items_p2");
        accepted("payroll_batch_items", with(queued, "period_count", 2, "p1_end", LocalDate.of(2026, 12, 15),
                "p1_eligible_days", 15, "p2_revision_id", ctx.revisionId(), "p2_start", LocalDate.of(2026, 12, 16),
                "p2_end", LocalDate.of(2026, 12, 31), "p2_eligible_days", 16));

        // A SUBMITTED item with its attempt is accepted.
        accepted("payroll_batch_items", with(excluded, "batch_id", fx.batch(), "item_status", "SUBMITTED",
                "reason_code", null, "reason_message", null, "attempt_id", attempt));
    }

    @Test
    void entitlementDeferralMatchesBasis() {
        PayrollContext ctx = fx.payrollContext();
        long deferral = insert("payroll_deferrals", fx.deferralRow(ctx.facultyId(), ctx.revisionId(), "OPEN", null));
        rejected("payroll_entitlements", with(fx.entitlementRow(ctx.facultyId(), 2026, 10),
                "submission_basis", "DEFERRED_MONTH"), "ck_payroll_entitlements_deferral");
        rejected("payroll_entitlements", with(fx.entitlementRow(ctx.facultyId(), 2026, 10), "deferral_id", deferral),
                "ck_payroll_entitlements_deferral");
        accepted("payroll_entitlements", with(fx.entitlementRow(ctx.facultyId(), 2026, 10),
                "submission_basis", "DEFERRED_MONTH", "deferral_id", deferral));
    }

    // =========================================================== the approved single-row CHECKs (8a, 8b, 8c)

    @Test
    void decision8aDeactivationRequiresReason() {
        long u = fx.user("FACULTY");
        long actor = fx.user("ADMIN");
        rejected("account_status_changes", with(fx.statusChangeRow(u, actor, "APPLIED"), "reason_code", null),
                "ck_account_status_changes_deactivation_reason");
        accepted("account_status_changes", with(fx.statusChangeRow(u, actor, "APPLIED"),
                "change_type", "REACTIVATION", "reason_code", null));
    }

    @Test
    void decision8bDeferralEntitlementFollowsStatus() {
        PayrollContext ctx = fx.payrollContext();
        rejected("payroll_deferrals", fx.deferralRow(ctx.facultyId(), ctx.revisionId(), "OPEN", ctx.entitlementId()),
                "ck_payroll_deferrals_entitlement");
        rejected("payroll_deferrals", fx.deferralRow(ctx.facultyId(), ctx.revisionId(), "USED", null),
                "ck_payroll_deferrals_entitlement");
        accepted("payroll_deferrals", fx.deferralRow(ctx.facultyId(), ctx.revisionId(), "USED", ctx.entitlementId()));
    }

    @Test
    void decision8cResubmittedAttemptRequiresNote() {
        PayrollContext ctx = fx.payrollContext();
        rejected("payroll_attempts", with(fx.attemptRow(ctx.entitlementId(), 2, ctx.batchId(), ctx.lopId(), "REJECTED"),
                "correction_note", null), "ck_payroll_attempts_correction_note");
        accepted("payroll_attempts", fx.attemptRow(ctx.entitlementId(), 1, ctx.batchId(), ctx.lopId(), "REJECTED"));
        accepted("payroll_attempts", fx.attemptRow(ctx.entitlementId(), 2, ctx.batchId(), ctx.lopId(), "PENDING"));
    }

    // =========================================================== decision 9A: QUEUED correction note (plan 5.6 rows 1-4)

    @Nested
    class Decision9A {

        @Test
        void row1FirstSubmissionWithoutNoteIsAccepted() {
            PayrollContext ctx = fx.payrollContext();
            accepted("payroll_batch_items", fx.queuedItemRow(ctx, ctx.batchId(), 1, null));
        }

        @Test
        void row2FirstSubmissionWithNoteIsRejected() {
            PayrollContext ctx = fx.payrollContext();
            rejected("payroll_batch_items", fx.queuedItemRow(ctx, ctx.batchId(), 1, "Unexpected note"),
                    "ck_payroll_batch_items_queued");
        }

        @Test
        void row3ResubmissionWithNoteIsAccepted() {
            PayrollContext ctx = fx.payrollContext();
            accepted("payroll_batch_items", fx.queuedItemRow(ctx, ctx.batchId(), 2, "Corrected unpaid days from 2 to 1"));
        }

        @Test
        void row4ResubmissionWithoutNoteIsRejected() {
            PayrollContext ctx = fx.payrollContext();
            rejected("payroll_batch_items", fx.queuedItemRow(ctx, ctx.batchId(), 2, null), "ck_payroll_batch_items_queued");
        }

        @Test
        void attemptNumberBelowOneIsRejected() {
            PayrollContext ctx = fx.payrollContext();
            rejected("payroll_batch_items", fx.queuedItemRow(ctx, ctx.batchId(), 0, null), "ck_payroll_batch_items_queued");
        }

        @Test
        void noteLongerThan1000CharactersIsRefusedByTheColumn() {
            PayrollContext ctx = fx.payrollContext();
            accepted("payroll_batch_items", fx.queuedItemRow(ctx, ctx.batchId(), 2, "n".repeat(1000)));
            PayrollContext other = fx.payrollContext();
            assertThatThrownBy(() -> insert("payroll_batch_items", fx.queuedItemRow(other, other.batchId(), 2, "n".repeat(1001))))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("correction_note");
        }
    }

    // =========================================================== decision 10A: audit actors

    @Nested
    class Decision10A {

        @Test
        void anonymousFailedLoginIsAccepted() {
            long id = insert("audit_logs", with(fx.auditRow(null, "ANONYMOUS", null, "LOGIN_FAILED"),
                    "outcome", "FAILURE", "new_values", "{\"email\":\"stranger@example.com\"}"));
            Map<String, Object> stored = jdbc.queryForMap("SELECT * FROM audit_logs WHERE id = ?", id);
            assertThat(stored.get("actor_user_id")).isNull();
            assertThat(stored.get("actor_role")).isNull();
            assertThat(stored.get("actor_name")).isEqualTo("ANONYMOUS");
            assertThat(stored.get("new_values")).isEqualTo("{\"email\":\"stranger@example.com\"}");
        }

        @Test
        void knownUserFailedLoginIsAccepted() {
            long user = fx.user("FACULTY");
            accepted("audit_logs", with(fx.auditRow(user, "First Last", "FACULTY", "LOGIN_FAILED"), "outcome", "FAILURE"));
        }

        @Test
        void userWithoutRoleIsRejected() {
            long user = fx.user("ADMIN");
            rejected("audit_logs", fx.auditRow(user, "First Last", null, "LOGIN_FAILED"), "ck_audit_logs_actor_role");
        }

        @Test
        void roleListIsUnchangedAndSystemRowsStillWork() {
            rejected("audit_logs", fx.auditRow(null, "ANONYMOUS", "ANONYMOUS", "LOGIN_FAILED"),
                    "ck_audit_logs_actor_role_value");
            accepted("audit_logs", fx.auditRow(null, "SYSTEM", "SYSTEM", "SCHEDULED_CHANGE_APPLIED"));
        }
    }
}
