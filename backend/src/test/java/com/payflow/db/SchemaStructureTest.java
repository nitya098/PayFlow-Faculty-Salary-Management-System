package com.payflow.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.core.io.ClassPathResource;

/**
 * Compares the H2 schema built by the common migrations with the expected schema in
 * {@code src/test/resources/db/expected-schema.txt}, written from DATABASE_DESIGN v3.3
 * and the approved M5 plan. Every table, column (order, type, nullability, default),
 * foreign key with its target, named UNIQUE constraint with its columns, named CHECK
 * and named index must match exactly, with nothing extra.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SchemaStructureTest {

    private DataSource dataSource;
    private Map<String, ExpectedTable> expected;

    @BeforeAll
    void migrateAndLoadExpectations() throws IOException {
        dataSource = H2Schema.freshDatabase("structure");
        H2Schema.flyway(dataSource, null).migrate();
        expected = loadExpected();
    }

    @Test
    void tablesMatchExactly() throws Exception {
        assertThat(H2Schema.tables(dataSource)).isEqualTo(expected.keySet());
    }

    @Test
    void columnsMatchExactly() throws Exception {
        for (var entry : expected.entrySet()) {
            assertThat(H2Schema.columns(dataSource, entry.getKey()))
                    .as("columns of %s", entry.getKey())
                    .containsExactlyEntriesOf(entry.getValue().columns);
        }
    }

    @Test
    void foreignKeysMatchExactly() throws Exception {
        for (var entry : expected.entrySet()) {
            assertThat(H2Schema.foreignKeys(dataSource, entry.getKey()))
                    .as("foreign keys of %s", entry.getKey())
                    .isEqualTo(entry.getValue().foreignKeys);
        }
    }

    @Test
    void uniqueConstraintsMatchExactly() throws Exception {
        for (var entry : expected.entrySet()) {
            assertThat(H2Schema.uniqueKeys(dataSource, entry.getKey()))
                    .as("unique constraints of %s", entry.getKey())
                    .isEqualTo(entry.getValue().uniqueKeys);
        }
    }

    @Test
    void checkConstraintsMatchExactly() throws Exception {
        for (var entry : expected.entrySet()) {
            assertThat(H2Schema.constraints(dataSource, entry.getKey(), "CHECK"))
                    .as("check constraints of %s", entry.getKey())
                    .isEqualTo(entry.getValue().checks);
        }
    }

    @Test
    void namedIndexesMatchExactly() throws Exception {
        for (var entry : expected.entrySet()) {
            assertThat(H2Schema.namedIndexes(dataSource, entry.getKey()))
                    .as("indexes of %s", entry.getKey())
                    .isEqualTo(entry.getValue().indexes);
        }
    }

    private static Map<String, ExpectedTable> loadExpected() throws IOException {
        String text;
        try (InputStream in = new ClassPathResource("db/expected-schema.txt").getInputStream()) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Map<String, ExpectedTable> tables = new TreeMap<>();
        ExpectedTable current = null;
        for (String raw : text.lines().toList()) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("== ")) {
                current = new ExpectedTable();
                tables.put(line.substring(3).strip(), current);
            } else if (line.startsWith("FK ")) {
                current.foreignKeys.add(line.substring(3));
            } else if (line.startsWith("UK ")) {
                current.uniqueKeys.add(line.substring(3));
            } else if (line.startsWith("CK ")) {
                current.checks.add(line.substring(3));
            } else if (line.startsWith("IX ")) {
                current.indexes.add(line.substring(3));
            } else {
                int space = line.indexOf(' ');
                current.columns.put(line.substring(0, space), line.substring(space + 1));
            }
        }
        return tables;
    }

    private static final class ExpectedTable {
        final Map<String, String> columns = new LinkedHashMap<>();
        final Set<String> foreignKeys = new TreeSet<>();
        final Set<String> uniqueKeys = new TreeSet<>();
        final Set<String> checks = new TreeSet<>();
        final Set<String> indexes = new TreeSet<>();
    }
}
