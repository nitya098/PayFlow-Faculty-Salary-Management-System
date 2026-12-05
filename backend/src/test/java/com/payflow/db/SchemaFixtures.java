package com.payflow.db;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

/**
 * Valid rows for every table, each with an explicit value in every column, so a test can
 * change one value and see exactly one constraint react. Used inside rolled-back test
 * transactions only: by the H2 tests here and by the MySQL harness (com.payflow.mysql).
 */
public final class SchemaFixtures {

    public static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 10, 0);
    public static final LocalDate TODAY = LocalDate.of(2026, 12, 5);

    private static final AtomicInteger SEQUENCE = new AtomicInteger(1000);

    private final JdbcTemplate jdbc;

    public SchemaFixtures(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ generic helpers

    public static Map<String, Object> row(Object... keysAndValues) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            row.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return row;
    }

    /** A copy of {@code base} with the given columns replaced. */
    public static Map<String, Object> with(Map<String, Object> base, Object... keysAndValues) {
        Map<String, Object> copy = new LinkedHashMap<>(base);
        copy.putAll(row(keysAndValues));
        return copy;
    }

    public static int next() {
        return SEQUENCE.incrementAndGet();
    }

    public static BigDecimal money(String value) {
        return new BigDecimal(value);
    }

    /** INSERT with explicit columns; returns the generated id (or -1 for tables without one). */
    public long insert(String table, Map<String, Object> row) {
        String columns = String.join(", ", row.keySet());
        String marks = row.keySet().stream().map(k -> "?").collect(Collectors.joining(", "));
        String sql = "INSERT INTO " + table + " (" + columns + ") VALUES (" + marks + ")";
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(sql, new String[] {"id"});
            int index = 1;
            for (Object value : row.values()) {
                ps.setObject(index++, value);
            }
            return ps;
        }, keys);
        // H2 names the key "id"; MySQL Connector/J names it "GENERATED_KEY". There is one key at most.
        Map<String, Object> generated = keys.getKeys();
        return generated == null || generated.isEmpty() ? -1 : ((Number) generated.values().iterator().next()).longValue();
    }

    public long seedPolicyId() {
        return jdbc.queryForObject("SELECT id FROM salary_policy_versions WHERE version_number = 1", Long.class);
    }

    // ------------------------------------------------------------------ identity (V1)

    public Map<String, Object> userRow(String role) {
        int n = next();
        return row(
                "email", "User" + n + "@Example.com",
                "email_normalized", "user" + n + "@example.com",
                "password_hash", null,
                "role", role,
                "higher_admin_marker", "HIGHER_ADMIN".equals(role) ? "Y" : null,
                "first_name", "First" + n,
                "last_name", "Last" + n,
                "phone", "9876543210",
                "account_status", "CREATED",
                "session_version", 0,
                "activated_at", null,
                "last_login_at", null,
                "created_by_user_id", null,
                "created_at", NOW,
                "updated_at", NOW,
                "version", 0L);
    }

    public long user(String role) {
        return insert("users", userRow(role));
    }

    public Map<String, Object> facultyRow(long userId) {
        int n = next();
        return row(
                "user_id", userId,
                "employee_number", n,
                "employee_id", String.format("%03d", n),
                "date_of_birth", LocalDate.of(1985, 4, 10),
                "residential_address", "1 Test Road, Bengaluru",
                "designation", "ASSISTANT_PROFESSOR",
                "date_of_joining", LocalDate.of(2026, 1, 1),
                "employment_status", "ACTIVE",
                "initial_salary_approved", false,
                "version", 0L,
                "created_at", NOW,
                "updated_at", NOW);
    }

    public long faculty() {
        return insert("faculty", facultyRow(user("FACULTY")));
    }

    public Map<String, Object> periodRow(long facultyId, LocalDate start, LocalDate end) {
        return row(
                "faculty_id", facultyId,
                "start_date", start,
                "end_date", end,
                "started_by_change_id", null,
                "ended_by_change_id", null,
                "open_marker", end == null ? "Y" : null);
    }

    public Map<String, Object> statusChangeRow(long userId, long actorId, String state) {
        return row(
                "user_id", userId,
                "change_type", "DEACTIVATION",
                "reason_code", "RESIGNED",
                "effective_date", TODAY,
                "remarks", null,
                "state", state,
                "applied_at", "APPLIED".equals(state) ? NOW : null,
                "voided_at", "VOIDED".equals(state) ? NOW : null,
                "void_reason", "VOIDED".equals(state) ? "Employment history changed" : null,
                "basis_period_id", null,
                "actor_user_id", actorId,
                "created_at", NOW,
                "scheduled_marker", "SCHEDULED".equals(state) ? "Y" : null);
    }

    public Map<String, Object> tokenRow(long userId) {
        return row(
                "user_id", userId,
                "token_type", "ACTIVATION",
                "token_hash", String.format("%064d", next()),
                "expires_at", NOW.plusHours(48),
                "used_at", null,
                "revoked_at", null,
                "created_at", NOW);
    }

    public Map<String, Object> profileRequestRow(long targetUserId, String status) {
        return row(
                "target_user_id", targetUserId,
                "requested_by_user_id", targetUserId,
                "request_kind", "FACULTY_SELF",
                "approver_role", "ADMIN",
                "explanation", null,
                "status", status,
                "decided_by_user_id", null,
                "decided_at", "PENDING".equals(status) ? null : NOW,
                "rejection_reason", "REJECTED".equals(status) ? "Not supported by documents" : null,
                "pending_marker", "PENDING".equals(status) ? "Y" : null,
                "created_at", NOW,
                "version", 0L);
    }

    public Map<String, Object> profileItemRow(long requestId, String field) {
        return row("request_id", requestId, "field_name", field, "old_value", "Old", "new_value", "New");
    }

    // ------------------------------------------------------------------ salary (V2)

    /** A revision with consistent arithmetic: gross 13500.00, deductions 1300.00, net 12200.00. */
    public Map<String, Object> revisionRow(long facultyId, String status, Integer monthKey) {
        long admin = user("ADMIN");
        boolean closed = "WITHDRAWN".equals(status) || "SUPERSEDED".equals(status);
        return row(
                "faculty_id", facultyId,
                "revision_type", "INITIAL",
                "effective_from", LocalDate.of(2026, 1, 1),
                "effective_month_key", monthKey,
                "policy_version_id", seedPolicyId(),
                "basic_pay", money("10000.00"),
                "hra_pct", money("20.00"),
                "da_pct", money("10.00"),
                "other_allowance_pct", money("5.00"),
                "pf_pct", money("12.00"),
                "professional_tax_pct", money("1.00"),
                "hra_amount", money("2000.00"),
                "da_amount", money("1000.00"),
                "other_allowance_amount", money("500.00"),
                "gross_amount", money("13500.00"),
                "pf_amount", money("1200.00"),
                "professional_tax_amount", money("100.00"),
                "total_deductions", money("1300.00"),
                "net_amount", money("12200.00"),
                "status", status,
                "pending_marker", "PENDING_APPROVAL".equals(status) ? "Y" : null,
                "proposed_by_user_id", admin,
                "proposed_at", NOW,
                "decided_by_user_id", "PENDING_APPROVAL".equals(status) ? null : admin,
                "decided_at", "PENDING_APPROVAL".equals(status) ? null : NOW,
                "rejection_reason", "REJECTED".equals(status) ? "Basic pay too high" : null,
                "closure_reason", closed ? "Closed for a corrected proposal" : null,
                "superseded_by_revision_id", null,
                "version", 0L);
    }

    public long approvedRevision(long facultyId, int monthKey) {
        return insert("salary_revisions", revisionRow(facultyId, "APPROVED", monthKey));
    }

    // ------------------------------------------------------------------ LOP (V3)

    public Map<String, Object> lopRow(long facultyId, int year, int month) {
        return row(
                "faculty_id", facultyId,
                "salary_year", year,
                "salary_month", month,
                "unpaid_days", 0,
                "entered_by_user_id", user("ADMIN"),
                "entered_at", NOW,
                "updated_by_user_id", null,
                "updated_at", null,
                "version", 0L);
    }

    public long lop(long facultyId, int year, int month) {
        return insert("lop_records", lopRow(facultyId, year, month));
    }

    public Map<String, Object> lopRequestRow(long lopId, String status) {
        return row(
                "lop_record_id", lopId,
                "requested_by_user_id", user("FACULTY"),
                "current_unpaid_days", 2,
                "requested_unpaid_days", 1,
                "explanation", "One day was a holiday",
                "status", status,
                "decided_by_user_id", null,
                "decided_at", "PENDING".equals(status) ? null : NOW,
                "rejection_reason", "REJECTED".equals(status) ? "Attendance confirms 2 days" : null,
                "pending_marker", "PENDING".equals(status) ? "Y" : null,
                "created_at", NOW,
                "version", 0L);
    }

    // ------------------------------------------------------------------ payroll (V4)

    public Map<String, Object> batchRow(String type) {
        int n = next();
        return row(
                "batch_reference", "PB-2026-12-" + n,
                "batch_type", type,
                "salary_year", 2026,
                "salary_month", 12,
                "idempotency_key", String.format("00000000-0000-0000-0000-%012d", n),
                "processing_status", "PROCESSING",
                "selected_count", 1,
                "submitted_count", null,
                "excluded_count", null,
                "submitted_total_net", null,
                "processing_started_at", NOW,
                "processing_finished_at", null,
                "recovery_count", 0,
                "created_by_user_id", user("ADMIN"),
                "created_at", NOW);
    }

    public long batch() {
        return insert("payroll_batches", batchRow("INDIVIDUAL"));
    }

    public Map<String, Object> entitlementRow(long facultyId, int year, int month) {
        return row(
                "faculty_id", facultyId,
                "salary_year", year,
                "salary_month", month,
                "submission_basis", "CURRENT_MONTH",
                "deferral_id", null,
                "status", "PENDING_APPROVAL",
                "latest_attempt_number", 1,
                "approved_at", null,
                "created_at", NOW,
                "updated_at", NOW,
                "version", 0L);
    }

    public long entitlement(long facultyId, int year, int month) {
        return insert("payroll_entitlements", entitlementRow(facultyId, year, month));
    }

    public Map<String, Object> deferralRow(long facultyId, long revisionId, String status, Long entitlementId) {
        return row(
                "faculty_id", facultyId,
                "salary_year", 2026,
                "salary_month", 10,
                "block_reason", "PENDING_SAME_MONTH_REVISION",
                "salary_revision_id", revisionId,
                "revision_outcome", "APPROVED",
                "recorded_at", NOW,
                "status", status,
                "entitlement_id", entitlementId);
    }

    /** An attempt: gross 13500.00, deductions 1300.00, net 12200.00. */
    public Map<String, Object> attemptRow(long entitlementId, int number, long batchId, long lopId, String decision) {
        long admin = user("ADMIN");
        return row(
                "entitlement_id", entitlementId,
                "attempt_number", number,
                "batch_id", batchId,
                "lop_record_id", lopId,
                "days_in_month", 31,
                "eligible_days", 31,
                "unpaid_days", 0,
                "period_count", 1,
                "total_earnings", money("13500.00"),
                "total_pf", money("1200.00"),
                "total_professional_tax", money("100.00"),
                "total_lop", money("0.00"),
                "total_deductions", money("1300.00"),
                "net_amount", money("12200.00"),
                "correction_note", number > 1 ? "Corrected unpaid days" : null,
                "decision", decision,
                "pending_marker", "PENDING".equals(decision) ? "Y" : null,
                "submitted_by_user_id", admin,
                "submitted_at", NOW,
                "materialized_at", NOW,
                "decided_by_user_id", "PENDING".equals(decision) ? null : admin,
                "decided_at", "PENDING".equals(decision) ? null : NOW,
                "rejection_reason", "REJECTED".equals(decision) ? "Wrong unpaid days" : null);
    }

    /** A complete payroll context: faculty, approved revision, LOP record, batch and entitlement. */
    public PayrollContext payrollContext() {
        long facultyId = faculty();
        long revisionId = approvedRevision(facultyId, 202601);
        long lopId = lop(facultyId, 2026, 12);
        long batchId = batch();
        long entitlementId = entitlement(facultyId, 2026, 12);
        return new PayrollContext(facultyId, revisionId, lopId, batchId, entitlementId);
    }

    public record PayrollContext(long facultyId, long revisionId, long lopId, long batchId, long entitlementId) {
    }

    public Map<String, Object> periodAmountsRow(long attemptId, long revisionId) {
        return row(
                "attempt_id", attemptId,
                "period_number", 1,
                "salary_revision_id", revisionId,
                "period_start", LocalDate.of(2026, 12, 1),
                "period_end", LocalDate.of(2026, 12, 31),
                "eligible_days", 31,
                "unpaid_days_allocated", 0,
                "monthly_basic", money("10000.00"),
                "monthly_gross", money("13500.00"),
                "hra_pct", money("20.00"),
                "da_pct", money("10.00"),
                "other_allowance_pct", money("5.00"),
                "pf_pct", money("12.00"),
                "professional_tax_pct", money("1.00"),
                "basic_amount", money("10000.00"),
                "hra_amount", money("2000.00"),
                "da_amount", money("1000.00"),
                "other_allowance_amount", money("500.00"),
                "gross_amount", money("13500.00"),
                "pf_amount", money("1200.00"),
                "professional_tax_amount", money("100.00"),
                "lop_amount", money("0.00"));
    }

    /** A QUEUED single-period item with every frozen input set. */
    public Map<String, Object> queuedItemRow(PayrollContext ctx, long batchId, int expectedAttempt, String note) {
        return row(
                "batch_id", batchId,
                "faculty_id", ctx.facultyId(),
                "salary_year", 2026,
                "salary_month", 12,
                "item_status", "QUEUED",
                "reservation_marker", "Y",
                "attempt_id", null,
                "reason_code", null,
                "reason_message", null,
                "processed_at", null,
                "calculation_version", "CALC-1",
                "days_in_month", 31,
                "eligible_days", 31,
                "employment_fingerprint", "a".repeat(64),
                "lop_record_id", ctx.lopId(),
                "lop_record_version", 0L,
                "unpaid_days", 0,
                "period_count", 1,
                "p1_revision_id", ctx.revisionId(),
                "p2_revision_id", null,
                "p1_start", LocalDate.of(2026, 12, 1),
                "p1_end", LocalDate.of(2026, 12, 31),
                "p2_start", null,
                "p2_end", null,
                "p1_eligible_days", 31,
                "p2_eligible_days", null,
                "expected_entitlement_id", expectedAttempt > 1 ? ctx.entitlementId() : null,
                "expected_attempt_number", expectedAttempt,
                "deferral_id", null,
                "expected_gross", money("13500.00"),
                "expected_total_deductions", money("1300.00"),
                "expected_net", money("12200.00"),
                "correction_note", note);
    }

    /** An EXCLUDED item (excluded during submission, so no frozen inputs). */
    public Map<String, Object> excludedItemRow(long facultyId, long batchId) {
        return row(
                "batch_id", batchId,
                "faculty_id", facultyId,
                "salary_year", 2026,
                "salary_month", 12,
                "item_status", "EXCLUDED",
                "reservation_marker", null,
                "attempt_id", null,
                "reason_code", "NO_APPROVED_SALARY",
                "reason_message", "No approved salary structure",
                "processed_at", NOW,
                "calculation_version", null,
                "days_in_month", null,
                "eligible_days", null,
                "employment_fingerprint", null,
                "lop_record_id", null,
                "lop_record_version", null,
                "unpaid_days", null,
                "period_count", null,
                "p1_revision_id", null,
                "p2_revision_id", null,
                "p1_start", null,
                "p1_end", null,
                "p2_start", null,
                "p2_end", null,
                "p1_eligible_days", null,
                "p2_eligible_days", null,
                "expected_entitlement_id", null,
                "expected_attempt_number", null,
                "deferral_id", null,
                "expected_gross", null,
                "expected_total_deductions", null,
                "expected_net", null,
                "correction_note", null);
    }

    // ------------------------------------------------------------------ slips, notifications, audit (V5)

    public Map<String, Object> slipRow(long entitlementId, long attemptId) {
        return row(
                "entitlement_id", entitlementId,
                "attempt_id", attemptId,
                "slip_number", "PF-SLIP-" + next() + "-12-2026",
                "pdf_content", new byte[] {37, 80, 68, 70},
                "pdf_sha256", "b".repeat(64),
                "generated_at", NOW);
    }

    public Map<String, Object> notificationRow(long recipientId) {
        return row(
                "recipient_user_id", recipientId,
                "type", "PAYROLL_REJECTED",
                "title", "Payroll rejected",
                "message", "December payroll needs a correction",
                "link_path", null,
                "related_entity_type", null,
                "related_entity_id", null,
                "is_read", false,
                "read_at", null,
                "created_at", NOW);
    }

    public Map<String, Object> auditRow(Long actorUserId, String actorName, String actorRole, String action) {
        return row(
                "actor_user_id", actorUserId,
                "actor_name", actorName,
                "actor_role", actorRole,
                "action", action,
                "entity_type", null,
                "entity_id", null,
                "old_values", null,
                "new_values", null,
                "outcome", "SUCCESS",
                "created_at", NOW);
    }
}
