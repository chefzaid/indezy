package dev.swirlit.indezy.config;

import jakarta.persistence.EntityManagerFactory;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.MappingMetamodel;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Lets an existing PostgreSQL schema leave empty a column an entity made optional.
 *
 * <p>Hibernate's {@code ddl-auto: update} creates a column {@code NOT NULL} when its entity requires it but never relaxes
 * it, so a column made optional since (a CV link's profile, now that a link can share a CV version instead) keeps
 * refusing rows without it. This runner drops {@code NOT NULL} from each column the entities map as optional, which
 * PostgreSQL does in its catalog only. It never adds one, leaves alone the columns the entities do not map and those of a
 * primary key, and does nothing on another database.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@Slf4j
public class NullableColumns implements ApplicationRunner {

    /** A {@code NOT NULL} column of the schema, outside any primary key. */
    record Column(String table, String column) {
    }

    private final JdbcTemplate jdbcTemplate;
    private final Supplier<Map<String, Boolean>> declaredNullable;

    @Autowired
    public NullableColumns(JdbcTemplate jdbcTemplate, EntityManagerFactory entityManagerFactory) {
        this(jdbcTemplate, () -> declaredNullable(entityManagerFactory.unwrap(SessionFactoryImplementor.class).getMappingMetamodel()));
    }

    NullableColumns(JdbcTemplate jdbcTemplate, Supplier<Map<String, Boolean>> declaredNullable) {
        this.jdbcTemplate = jdbcTemplate;
        this.declaredNullable = declaredNullable;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!PostgresCatalog.isPostgres(jdbcTemplate)) {
            return;
        }
        Map<String, Boolean> declared = declaredNullable.get();
        for (Column column : requiredColumns()) {
            if (Boolean.TRUE.equals(declared.get(MappedColumns.key(column.table(), column.column())))) {
                // Both names come from the database's own catalog, each quoted as an identifier: no user input reaches the statement.
                jdbcTemplate.execute("ALTER TABLE " + MappedColumns.identifier(column.table()) + " ALTER COLUMN " + // NOSONAR java:S2077
                    MappedColumns.identifier(column.column()) + " DROP NOT NULL");
                log.info("Column {}.{} made optional", column.table(), column.column());
            }
        }
    }

    /**
     * Whether each column the entities map may be left empty, as {@code table.column}; a column two mappings share (a
     * table of a hierarchy) is optional only when each of them leaves it so.
     */
    static Map<String, Boolean> declaredNullable(MappingMetamodel metamodel) {
        Map<String, Boolean> nullable = new HashMap<>();
        SelectableConsumer collect = (index, selectable) -> {
            if (!selectable.isFormula()) {
                nullable.merge(MappedColumns.key(selectable.getContainingTableExpression(), selectable.getSelectionExpression()),
                    selectable.isNullable(), Boolean::logicalAnd);
            }
        };
        MappedColumns.forEach(metamodel, collect);
        return nullable;
    }

    private List<Column> requiredColumns() {
        return jdbcTemplate.query(
            "SELECT c.table_name, c.column_name FROM information_schema.columns c " +
                "WHERE c.table_schema = current_schema() AND c.is_nullable = 'NO' AND NOT EXISTS (" +
                "SELECT 1 FROM information_schema.table_constraints t JOIN information_schema.key_column_usage k " +
                "ON k.constraint_name = t.constraint_name AND k.table_schema = t.table_schema AND k.table_name = t.table_name " +
                "WHERE t.constraint_type = 'PRIMARY KEY' AND t.table_schema = c.table_schema AND t.table_name = c.table_name " +
                "AND k.column_name = c.column_name)",
            (row, index) -> new Column(row.getString(1), row.getString(2)));
    }
}
