package dev.swirlit.indezy.model;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PostgreSQL indexes no foreign key by itself, and the schema is Hibernate's: a column a record is read by (its
 * workspace, its account, its opportunity, its client, its contact, or any entity it belongs to) is the first column of
 * an index, or unique, so that reading one workspace's records does not scan every workspace's. A list kept beside an
 * entity (an element collection without an order column) indexes its owner too.
 */
class EntityIndexesTest {

    private static final Set<String> OWNER_KEYS = Set.of("freelance_id", "user_id", "project_id", "client_id", "contact_id");

    @Test
    void indexesTheColumnsRecordsAreReadBy() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        List<String> missing = new ArrayList<>();
        int entities = 0;
        for (var candidate : scanner.findCandidateComponents("dev.swirlit.indezy.model")) {
            Class<?> type = Class.forName(candidate.getBeanClassName());
            entities++;
            Set<String> indexed = indexed(type);
            for (Field field : fields(type)) {
                String column = keyColumn(field);
                if (column != null && !indexed.contains(column) && !column.equals(selfKey(type))) {
                    missing.add(type.getSimpleName() + "." + field.getName() + " (" + column + ")");
                }
                CollectionTable table = field.getAnnotation(CollectionTable.class);
                if (field.isAnnotationPresent(ElementCollection.class) && table != null && List.class.equals(field.getType()) &&
                        !field.isAnnotationPresent(OrderColumn.class)) {
                    String owner = table.joinColumns()[0].name();
                    if (Arrays.stream(table.indexes()).noneMatch(index -> first(index).equals(owner))) {
                        missing.add(type.getSimpleName() + "." + field.getName() + " (" + table.name() + "." + owner + ")");
                    }
                }
            }
        }
        assertThat(entities).isGreaterThan(100);
        assertThat(missing).isEmpty();
    }

    /** The columns an index starts with, or that are unique, the primary key included. */
    private static Set<String> indexed(Class<?> type) {
        Set<String> indexed = new HashSet<>(Set.of("id"));
        Table table = type.getAnnotation(Table.class);
        if (table != null) {
            Arrays.stream(table.indexes()).map(EntityIndexesTest::first).forEach(indexed::add);
            Arrays.stream(table.uniqueConstraints()).map(UniqueConstraint::columnNames).filter(names -> names.length > 0)
                .map(names -> names[0].strip()).forEach(indexed::add);
        }
        for (Field field : fields(type)) {
            Column column = field.getAnnotation(Column.class);
            JoinColumn join = field.getAnnotation(JoinColumn.class);
            if (column != null && column.unique()) {
                indexed.add(column.name());
            }
            if (join != null && join.unique()) {
                indexed.add(join.name());
            }
        }
        return indexed;
    }

    /** The column a field reads its record by: a many-to-one's join column, or an owner's key kept as a number. */
    private static String keyColumn(Field field) {
        JoinColumn join = field.getAnnotation(JoinColumn.class);
        if ((field.isAnnotationPresent(ManyToOne.class) || field.isAnnotationPresent(OneToOne.class)) && join != null) {
            return join.name();
        }
        Column column = field.getAnnotation(Column.class);
        return column != null && OWNER_KEYS.contains(column.name()) ? column.name() : null;
    }

    /** The key other tables name an entity by ({@code users} is not read by {@code user_id}). */
    private static String selfKey(Class<?> type) {
        return Map.of(User.class, "user_id", Freelance.class, "freelance_id", Project.class, "project_id", Client.class, "client_id",
            Contact.class, "contact_id").get(type);
    }

    private static String first(Index index) {
        return index.columnList().split(",")[0].strip();
    }

    private static List<Field> fields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            fields.addAll(Arrays.asList(current.getDeclaredFields()));
        }
        return fields;
    }
}
