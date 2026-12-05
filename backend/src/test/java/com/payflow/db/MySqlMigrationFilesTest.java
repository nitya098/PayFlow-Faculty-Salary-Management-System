package com.payflow.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.core.internal.parser.ParsingContext;
import org.flywaydb.core.internal.resource.classpath.ClassPathResource;
import org.flywaydb.core.internal.sqlscript.SqlStatementIterator;
import org.flywaydb.database.mysql.MySQLParser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * The MySQL-only migrations V100 and V101. H2 cannot run them, so they are split with Flyway's
 * own MySQL parser (the one used on MySQL) and checked statement by statement. The test profile
 * must skip them. Their behaviour on MySQL is proved by MySqlVerificationIT.
 */
@SpringBootTest
@ActiveProfiles("test")
class MySqlMigrationFilesTest {

    private static final List<String> SIMPLE_TABLES =
            List.of("audit_logs", "salary_slips", "payroll_attempt_periods", "salary_policy_versions");

    private static final List<String> PROTECTED_COLUMNS = List.of(
            "id", "entitlement_id", "attempt_number", "batch_id", "lop_record_id",
            "days_in_month", "eligible_days", "unpaid_days", "period_count",
            "total_earnings", "total_pf", "total_professional_tax", "total_lop", "total_deductions", "net_amount",
            "correction_note", "submitted_by_user_id", "submitted_at", "materialized_at");

    private static final Pattern TRIGGER = Pattern.compile(
            "^CREATE TRIGGER (\\w+) BEFORE (UPDATE|DELETE) ON (\\w+) FOR EACH ROW\\s", Pattern.CASE_INSENSITIVE);

    @Autowired
    private Flyway flyway;

    @Test
    void v100HasExactlyTheTenTriggers() {
        List<String> statements = parse("V100__immutability_triggers.sql");
        assertThat(statements).hasSize(10);

        List<String> names = new ArrayList<>();
        for (String sql : statements) {
            Matcher m = TRIGGER.matcher(sql);
            assertThat(m.find()).as(sql).isTrue();
            String name = m.group(1);
            String table = m.group(3);
            String suffix = m.group(2).equalsIgnoreCase("UPDATE") ? "_bu" : "_bd";
            assertThat(name).isEqualTo("trg_" + table + suffix);
            names.add(name);

            assertThat(sql.toUpperCase()).doesNotContain("DEFINER");
            assertThat(sql).contains("SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '" + table);
            if (!name.equals("trg_payroll_attempts_bu")) {
                // Unconditional: the whole body is the SIGNAL.
                assertThat(sql.substring(m.end()).trim()).startsWith("SIGNAL SQLSTATE '45000'");
            }
        }

        List<String> expected = new ArrayList<>();
        for (String table : List.of("audit_logs", "salary_slips", "payroll_attempt_periods",
                "salary_policy_versions", "payroll_attempts")) {
            expected.add("trg_" + table + "_bu");
            expected.add("trg_" + table + "_bd");
        }
        assertThat(names).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(SIMPLE_TABLES).allSatisfy(t -> assertThat(names).contains("trg_" + t + "_bu"));
    }

    @Test
    void payrollAttemptUpdateTriggerGuardsExactlyTheNineteenColumns() {
        String sql = parse("V100__immutability_triggers.sql").stream()
                .filter(s -> s.contains("trg_payroll_attempts_bu")).findFirst().orElseThrow();

        Matcher guard = Pattern.compile("NOT \\(NEW\\.(\\w+) <=> OLD\\.(\\w+)\\)").matcher(sql);
        List<String> guarded = new ArrayList<>();
        while (guard.find()) {
            assertThat(guard.group(1)).isEqualTo(guard.group(2));
            guarded.add(guard.group(1));
        }
        assertThat(guarded).containsExactlyElementsOf(PROTECTED_COLUMNS);
        for (String decisionColumn : Arrays.asList("decision", "decided_by_user_id", "decided_at",
                "rejection_reason", "pending_marker")) {
            assertThat(sql).doesNotContain("NEW." + decisionColumn + " ");
        }
    }

    @Test
    void v101AddsOnlyThePhoneCheck() {
        assertThat(parse("V101__phone_regex_check.sql")).containsExactly(
                "ALTER TABLE users ADD CONSTRAINT ck_users_phone_format CHECK (phone REGEXP '^[6-9][0-9]{9}$')");
    }

    @Test
    void testProfileSkipsTheMySqlFolder() {
        assertThat(Arrays.stream(flyway.getConfiguration().getLocations()).map(Object::toString))
                .noneMatch(location -> location.contains("mysql"));
        assertThat(Arrays.stream(flyway.info().all()).map(MigrationInfo::getVersion).map(Object::toString))
                .containsExactly("1", "2", "3", "4", "5", "6");
    }

    private static List<String> parse(String file) {
        MySQLParser parser = new MySQLParser(new FluentConfiguration(), new ParsingContext());
        ClassPathResource resource = new ClassPathResource(null, "db/migration/mysql/" + file,
                MySqlMigrationFilesTest.class.getClassLoader(), StandardCharsets.UTF_8);
        List<String> statements = new ArrayList<>();
        try (SqlStatementIterator it = parser.parse(resource)) {
            // Flyway keeps the comment lines that precede a statement; drop them.
            it.forEachRemaining(statement -> statements.add(statement.getSql().lines()
                    .filter(line -> !line.trim().startsWith("--"))
                    .collect(Collectors.joining("\n")).trim()));
        }
        return statements;
    }
}
