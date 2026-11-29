package dev.swirlit.indezy.config;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectStatusMigrationTest {

    @Test
    void constraintWithRetiredStatusesIsOutdated() {
        String legacy = "CHECK (((status)::text = ANY ((ARRAY['IDENTIFIED'::character varying, " +
            "'APPLIED'::character varying, 'INTERVIEW'::character varying, 'OFFER'::character varying, " +
            "'WON'::character varying, 'LOST'::character varying])::text[])))";

        assertThat(ProjectStatusMigration.isUpToDate(legacy)).isFalse();
    }

    @Test
    void constraintMissingAStatusIsOutdated() {
        assertThat(ProjectStatusMigration.isUpToDate("CHECK (status IN ('INTERVIEW', 'OFFER', 'WON', 'LOST'))"))
            .isFalse();
    }

    @Test
    void rebuiltConstraintIsUpToDate() {
        String rebuilt = "CHECK (((status)::text = ANY ((ARRAY[" +
            ProjectStatusMigration.allowedValues() + "])::text[])))";

        assertThat(ProjectStatusMigration.isUpToDate(rebuilt)).isTrue();
        assertThat(ProjectStatusMigration.allowedValues())
            .isEqualTo("'CONTACT', 'INTERVIEW', 'OFFER', 'WON', 'LOST', 'WITHDRAWN'");
    }

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final ProjectStatusMigration migration = new ProjectStatusMigration(jdbc, transactions);

    @SuppressWarnings("unchecked")
    private void on(String database, boolean projects, List<String> constraint) {
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn(database);
        when(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "projects")).thenReturn(projects);
        when(jdbc.queryForList(anyString(), eq(String.class), eq(ProjectStatusMigration.CONSTRAINT))).thenReturn(constraint);
        doAnswer(invocation -> {
            invocation.<Consumer<TransactionStatus>>getArgument(0).accept(null);
            return null;
        }).when(transactions).executeWithoutResult(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void leavesAnotherDatabaseOrOneWithoutItsTableAlone() {
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("H2");
        migration.run(null);
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("PostgreSQL");
        when(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "projects")).thenReturn(false);
        migration.run(null);
        verify(transactions, never()).executeWithoutResult(any());
    }

    @Test
    void movesTheRetiredStagesToContactAndRebuildsAnOutdatedConstraint() {
        on("PostgreSQL", true, List.of("CHECK (status IN ('IDENTIFIED', 'APPLIED', 'INTERVIEW'))"));
        when(jdbc.update("UPDATE projects SET status = ? WHERE status IN (?, ?)", "CONTACT", "IDENTIFIED", "APPLIED")).thenReturn(3);

        migration.run(null);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(jdbc);
        order.verify(jdbc).execute("ALTER TABLE projects DROP CONSTRAINT IF EXISTS projects_status_check");
        order.verify(jdbc).update("UPDATE projects SET status = ? WHERE status IN (?, ?)", "CONTACT", "IDENTIFIED", "APPLIED");
        order.verify(jdbc).execute("ALTER TABLE projects ADD CONSTRAINT projects_status_check CHECK (status IN (" +
            ProjectStatusMigration.allowedValues() + "))");
    }

    @Test
    void buildsTheConstraintWhenThereIsNoneAndLeavesAnUpToDateOneAlone() {
        on("PostgreSQL", true, List.of());
        migration.run(null);
        verify(transactions).executeWithoutResult(any());

        org.mockito.Mockito.reset(transactions);
        on("PostgreSQL", true, List.of("CHECK (status IN (" + ProjectStatusMigration.allowedValues() + "))"));
        migration.run(null);
        verify(transactions, never()).executeWithoutResult(any());
    }
}
