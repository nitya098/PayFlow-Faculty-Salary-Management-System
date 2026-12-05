package com.payflow.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Migrates a fresh, uniquely named H2 database to each version in turn and checks that
 * exactly the tables of the migrations up to that version exist, no more and no fewer
 * (8, 10, 12, 18, 21, 21), and that the seed rows appear only with V6.
 */
class MigrationStepTest {

    /** Tables created by each common migration. */
    private static final Map<Integer, List<String>> TABLES_BY_VERSION = Map.of(
            1, List.of("users", "faculty", "employee_id_counter", "employment_periods",
                    "account_status_changes", "account_tokens", "profile_change_requests",
                    "profile_change_items"),
            2, List.of("salary_policy_versions", "salary_revisions"),
            3, List.of("lop_records", "lop_correction_requests"),
            4, List.of("payroll_batches", "payroll_entitlements", "payroll_deferrals",
                    "payroll_attempts", "payroll_attempt_periods", "payroll_batch_items"),
            5, List.of("salary_slips", "notifications", "audit_logs"));

    static Stream<Arguments> steps() {
        return Stream.of(
                Arguments.of(1, 8),
                Arguments.of(2, 10),
                Arguments.of(3, 12),
                Arguments.of(4, 18),
                Arguments.of(5, 21),
                Arguments.of(6, 21));
    }

    @ParameterizedTest(name = "after V{0}: {1} tables")
    @MethodSource("steps")
    void eachStepCreatesExactlyItsTables(int version, int expectedCount) throws Exception {
        DataSource dataSource = H2Schema.freshDatabase("step" + version);
        var result = H2Schema.flyway(dataSource, String.valueOf(version)).migrate();

        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).isEqualTo(version);

        Set<String> expected = new TreeSet<>();
        for (int v = 1; v <= version; v++) {
            expected.addAll(TABLES_BY_VERSION.getOrDefault(v, List.of()));
        }
        assertThat(expected).hasSize(expectedCount);
        assertThat(H2Schema.tables(dataSource)).isEqualTo(expected);

        // V6 adds no table, only the two seed rows.
        if (version >= 2) {
            assertThat(count(dataSource, "salary_policy_versions")).isEqualTo(version >= 6 ? 1 : 0);
        }
        assertThat(count(dataSource, "employee_id_counter")).isEqualTo(version >= 6 ? 1 : 0);
    }

    private static int count(DataSource dataSource, String table) {
        return new JdbcTemplate(dataSource).queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
