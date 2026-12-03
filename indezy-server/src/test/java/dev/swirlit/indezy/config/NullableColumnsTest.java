package dev.swirlit.indezy.config;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A column an entity made optional accepts rows without it in a schema created before, and none is ever made required. */
@DataJpaTest
@ActiveProfiles("test")
class NullableColumnsTest {

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private JdbcTemplate schema;

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    private Map<String, Boolean> declared() {
        return NullableColumns.declaredNullable(entityManagerFactory.unwrap(SessionFactoryImplementor.class).getMappingMetamodel());
    }

    @Test
    void readsWhichColumnsTheEntitiesLeaveOptional() {
        assertThat(declared()).containsEntry("cv_shares.profile_id", true).containsEntry("cv_shares.version_id", true)
            .containsEntry("cv_shares.recipient", false).containsEntry("cv_shares.freelance_id", false)
            // A primitive is always required.
            .containsEntry("cv_shares.open_count", false);
    }

    @Test
    void wouldRelaxNothingOnASchemaHibernateJustCreated() {
        // H2's schema is the one Hibernate creates: each column it made required is one the entities require.
        List<String> required = schema.query(
            "SELECT LOWER(c.table_name) || '.' || LOWER(c.column_name) FROM information_schema.columns c " +
                "WHERE c.table_schema = 'PUBLIC' AND c.is_nullable = 'NO' AND NOT EXISTS (" +
                "SELECT 1 FROM information_schema.table_constraints t JOIN information_schema.key_column_usage k " +
                "ON k.constraint_name = t.constraint_name AND k.table_schema = t.table_schema AND k.table_name = t.table_name " +
                "WHERE t.constraint_type = 'PRIMARY KEY' AND t.table_schema = c.table_schema AND t.table_name = c.table_name " +
                "AND k.column_name = c.column_name)",
            (row, index) -> row.getString(1));
        Map<String, Boolean> declared = declared();

        assertThat(required).isNotEmpty().filteredOn(column -> Boolean.TRUE.equals(declared.get(column))).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void relaxesAColumnMadeOptionalOnlyAndNeverTheOthers() {
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("PostgreSQL");
        when(jdbc.query(anyString(), any(RowMapper.class))).thenReturn(List.of(
            new NullableColumns.Column("cv_shares", "profile_id"),
            new NullableColumns.Column("cv_shares", "recipient"),
            new NullableColumns.Column("legacy_table", "code")));

        new NullableColumns(jdbc, () -> Map.of("cv_shares.profile_id", true, "cv_shares.recipient", false)).run(null);

        verify(jdbc).execute("ALTER TABLE \"cv_shares\" ALTER COLUMN \"profile_id\" DROP NOT NULL");
        verify(jdbc, never()).execute(contains("recipient"));
        verify(jdbc, never()).execute(contains("legacy_table"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void changesNothingOnAnotherDatabase() {
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("H2");

        new NullableColumns(jdbc, Map::of).run(null);

        verify(jdbc, never()).query(anyString(), any(RowMapper.class));
    }
}
