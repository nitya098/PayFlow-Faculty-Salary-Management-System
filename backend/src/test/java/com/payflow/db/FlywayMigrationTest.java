package com.payflow.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The Flyway history after a full migration of the common folder: exactly six successful
 * migration rows, versions 1 to 6, and a second run applies nothing. Clean is disabled and never called.
 */
class FlywayMigrationTest {

    @Test
    void historyHasExactlySixSuccessfulMigrations() {
        DataSource dataSource = H2Schema.freshDatabase("history");
        Flyway flyway = H2Schema.flyway(dataSource, null);
        assertThat(flyway.getConfiguration().isCleanDisabled()).isTrue();

        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(6);

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        // Flyway's H2 support (H2Database) creates the history table with one marker row,
        // rank -1 and type TABLE. It is not a migration and does not exist on MySQL.
        assertThat(jdbc.queryForList("SELECT installed_rank, type FROM flyway_schema_history WHERE version IS NULL"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("installed_rank")).isEqualTo(-1);
                    assertThat(row.get("type")).isEqualTo("TABLE");
                });

        List<Map<String, Object>> history = jdbc.queryForList(
                "SELECT version, description, type, success FROM flyway_schema_history "
                        + "WHERE version IS NOT NULL ORDER BY installed_rank");
        assertThat(history).allSatisfy(row -> assertThat(row.get("type")).isEqualTo("SQL"));
        assertThat(history).extracting(row -> row.get("version"))
                .containsExactly("1", "2", "3", "4", "5", "6");
        assertThat(history).extracting(row -> row.get("description")).containsExactly(
                "identity and accounts", "salary policy and revisions", "lop", "payroll",
                "slips notifications audit", "seed policy and counter");
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isEqualTo(true));
    }

    @Test
    void secondMigrateAppliesNothingAndValidates() {
        DataSource dataSource = H2Schema.freshDatabase("rerun");
        Flyway flyway = H2Schema.flyway(dataSource, null);
        flyway.migrate();

        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(flyway.info().pending()).isEmpty();
    }
}
