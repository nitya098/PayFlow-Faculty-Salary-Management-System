package com.payflow.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Test helper: fresh in-memory H2 databases (MySQL mode, same URL options as the test
 * profile) and read-only queries on H2's information_schema.
 */
final class H2Schema {

    static final String HISTORY_TABLE = "flyway_schema_history";

    private H2Schema() {
    }

    /** A new, empty, uniquely named in-memory H2 database. */
    static DataSource freshDatabase(String label) {
        String name = label + "_" + UUID.randomUUID().toString().replace("-", "");
        return new DriverManagerDataSource(
                "jdbc:h2:mem:" + name + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
    }

    /** Flyway over the common migrations only, exactly as the test profile runs it. Clean is disabled. */
    static Flyway flyway(DataSource dataSource, String target) {
        var configuration = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration/common")
                .cleanDisabled(true);
        if (target != null) {
            configuration.target(target);
        }
        return configuration.load();
    }

    /** Business tables in the public schema (the Flyway history table excluded). */
    static Set<String> tables(DataSource dataSource) throws SQLException {
        Set<String> tables = new TreeSet<>();
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(
                        "SELECT table_name FROM information_schema.tables "
                                + "WHERE table_schema = 'public' AND table_type = 'BASE TABLE'");
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
        }
        tables.remove(HISTORY_TABLE);
        return tables;
    }

    /**
     * Each column of a table, in order, as "name TYPE NULL" or "name TYPE NOT NULL",
     * plus " DEFAULT x" when a default exists. Types are written the way the
     * migrations declare them (VARCHAR(254), DECIMAL(12,2), DATETIME(6), TEXT, ...).
     */
    static Map<String, String> columns(DataSource dataSource, String table) throws SQLException {
        Map<String, String> columns = new LinkedHashMap<>();
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(
                        "SELECT column_name, data_type, character_maximum_length, numeric_precision, "
                                + "numeric_scale, datetime_precision, is_nullable, column_default "
                                + "FROM information_schema.columns "
                                + "WHERE table_schema = 'public' AND table_name = ? ORDER BY ordinal_position")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String type = declaredType(rs.getString(2), rs.getLong(3), rs.getInt(4), rs.getInt(5), rs.getInt(6));
                    String nullability = "YES".equals(rs.getString(7)) ? "NULL" : "NOT NULL";
                    String defaultValue = rs.getString(8);
                    columns.put(rs.getString(1), type + " " + nullability
                            + (defaultValue == null ? "" : " DEFAULT " + defaultValue));
                }
            }
        }
        return columns;
    }

    private static String declaredType(String dataType, long length, int precision, int scale, int datetimePrecision) {
        // DATABASE_TO_LOWER also lower-cases information_schema values, so compare in upper case.
        return switch (dataType.toUpperCase(java.util.Locale.ROOT)) {
            // H2's MySQL mode stores TEXT as VARCHAR of H2's maximum length (1,000,000,000).
            case "CHARACTER VARYING" -> length == 1_000_000_000L ? "TEXT" : "VARCHAR(" + length + ")";
            case "CHARACTER" -> "CHAR(" + length + ")";
            case "NUMERIC", "DECIMAL" -> "DECIMAL(" + precision + "," + scale + ")";
            case "TIMESTAMP" -> "DATETIME(" + datetimePrecision + ")";
            case "INTEGER" -> "INT";
            case "CHARACTER LARGE OBJECT" -> "TEXT";
            case "BINARY LARGE OBJECT" -> "BLOB";
            default -> dataType.toUpperCase(java.util.Locale.ROOT);
        };
    }

    /** Names of all constraints of one type (FOREIGN KEY, UNIQUE, CHECK, PRIMARY KEY) on a table. */
    static Set<String> constraints(DataSource dataSource, String table, String type) throws SQLException {
        Set<String> names = new TreeSet<>();
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(
                        "SELECT constraint_name FROM information_schema.table_constraints "
                                + "WHERE table_schema = 'public' AND table_name = ? AND constraint_type = ?")) {
            ps.setString(1, table);
            ps.setString(2, type);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    names.add(rs.getString(1));
                }
            }
        }
        return names;
    }

    /** Each foreign key of a table as "name(column) -> referenced_table(referenced_column)". */
    static Set<String> foreignKeys(DataSource dataSource, String table) throws SQLException {
        Set<String> keys = new TreeSet<>();
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(
                        "SELECT kcu.constraint_name, kcu.column_name, ref.table_name, ref.column_name "
                                + "FROM information_schema.key_column_usage kcu "
                                + "JOIN information_schema.referential_constraints rc "
                                + "  ON rc.constraint_schema = kcu.constraint_schema AND rc.constraint_name = kcu.constraint_name "
                                + "JOIN information_schema.key_column_usage ref "
                                + "  ON ref.constraint_schema = rc.unique_constraint_schema "
                                + " AND ref.constraint_name = rc.unique_constraint_name "
                                + " AND ref.ordinal_position = kcu.position_in_unique_constraint "
                                + "WHERE kcu.table_schema = 'public' AND kcu.table_name = ?")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    keys.add(rs.getString(1) + "(" + rs.getString(2) + ") -> " + rs.getString(3) + "(" + rs.getString(4) + ")");
                }
            }
        }
        return keys;
    }

    /** Each named UNIQUE constraint of a table as "name(col1, col2, ...)". */
    static Set<String> uniqueKeys(DataSource dataSource, String table) throws SQLException {
        Map<String, StringBuilder> keys = new LinkedHashMap<>();
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(
                        "SELECT tc.constraint_name, kcu.column_name "
                                + "FROM information_schema.table_constraints tc "
                                + "JOIN information_schema.key_column_usage kcu "
                                + "  ON kcu.constraint_schema = tc.constraint_schema AND kcu.constraint_name = tc.constraint_name "
                                + "WHERE tc.table_schema = 'public' AND tc.table_name = ? AND tc.constraint_type = 'UNIQUE' "
                                + "ORDER BY tc.constraint_name, kcu.ordinal_position")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    keys.computeIfAbsent(rs.getString(1), k -> new StringBuilder())
                            .append(keys.get(rs.getString(1)).isEmpty() ? "" : ", ")
                            .append(rs.getString(2));
                }
            }
        }
        Set<String> result = new TreeSet<>();
        keys.forEach((name, cols) -> result.add(name + "(" + cols + ")"));
        return result;
    }

    /** Names of the non-unique indexes created explicitly with CREATE INDEX (ix_ prefix). */
    static Set<String> namedIndexes(DataSource dataSource, String table) throws SQLException {
        Set<String> names = new TreeSet<>();
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(
                        "SELECT index_name FROM information_schema.indexes "
                                + "WHERE table_schema = 'public' AND table_name = ? AND index_name LIKE 'ix_%'")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    names.add(rs.getString(1));
                }
            }
        }
        return names;
    }
}
