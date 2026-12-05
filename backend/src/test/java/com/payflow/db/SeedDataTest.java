package com.payflow.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** V6 seeds exactly one salary policy version and the Employee ID counter row. */
@SpringBootTest
@ActiveProfiles("test")
class SeedDataTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void initialSalaryPolicyIsSeeded() {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM salary_policy_versions");
        assertThat(rows).hasSize(1);
        Map<String, Object> policy = rows.get(0);
        assertThat(policy.get("version_number")).isEqualTo(1);
        assertThat(((Date) policy.get("effective_from")).toLocalDate()).isEqualTo(LocalDate.of(2000, 1, 1));
        assertThat((BigDecimal) policy.get("hra_pct")).isEqualByComparingTo("20.00");
        assertThat((BigDecimal) policy.get("da_pct")).isEqualByComparingTo("10.00");
        assertThat((BigDecimal) policy.get("other_allowance_pct")).isEqualByComparingTo("5.00");
        assertThat((BigDecimal) policy.get("pf_pct")).isEqualByComparingTo("12.00");
        assertThat((BigDecimal) policy.get("professional_tax_pct")).isEqualByComparingTo("1.00");
        assertThat(policy.get("remarks")).isEqualTo("Initial policy (seed)");
        assertThat(policy.get("created_by_user_id")).isNull();
        assertThat(((java.sql.Timestamp) policy.get("created_at")).toLocalDateTime())
                .isEqualTo(LocalDateTime.of(2026, 12, 5, 0, 0));
    }

    @Test
    void employeeIdCounterStartsAtOne() {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, next_value FROM employee_id_counter");
        assertThat(rows).hasSize(1);
        assertThat(((Number) rows.get(0).get("id")).intValue()).isEqualTo(1);
        assertThat(rows.get(0).get("next_value")).isEqualTo(1);
    }

    @Test
    void noOtherTableHasRows() {
        for (String table : List.of("users", "faculty", "salary_revisions", "lop_records", "payroll_batches",
                "payroll_entitlements", "payroll_attempts", "salary_slips", "notifications", "audit_logs")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class))
                    .as("rows in %s", table).isZero();
        }
    }
}
