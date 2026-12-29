package dev.swirlit.indezy.config;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;

/** What the schema runners and HA lock helpers ask the database before using PostgreSQL-specific statements. */
public final class PostgresCatalog {

    private PostgresCatalog() {
    }

    /** Whether the database is PostgreSQL (the tests run on H2). */
    public static boolean isPostgres(JdbcTemplate jdbcTemplate) {
        String product = jdbcTemplate.execute((Connection connection) -> connection.getMetaData().getDatabaseProductName());
        return "PostgreSQL".equalsIgnoreCase(product);
    }

    /** Whether Hibernate already created the table. */
    public static boolean tableExists(JdbcTemplate jdbcTemplate, String table) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, table));
    }
}
