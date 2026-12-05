package com.payflow.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.Location;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

/**
 * Proves that automated tests run on the test profile only, against in-memory H2,
 * and that Flyway never looks at the MySQL-only migration folder there.
 */
@SpringBootTest
@ActiveProfiles("test")
class DatabaseProfileTest {

    @Autowired
    private Environment environment;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    @Test
    void activeProfileIsExactlyTest() {
        assertThat(environment.getActiveProfiles()).containsExactly("test");
    }

    @Test
    void databaseIsInMemoryH2() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            assertThat(metaData.getDatabaseProductName()).isEqualTo("H2");
            assertThat(metaData.getURL()).startsWith("jdbc:h2:mem:");
        }
    }

    @Test
    void flywayUsesOnlyTheCommonMigrations() {
        assertThat(flyway.getConfiguration().getLocations())
                .extracting(Location::getDescriptor)
                .containsExactly("classpath:db/migration/common");
        assertThat(flyway.getConfiguration().isCleanDisabled()).isTrue();
    }
}
