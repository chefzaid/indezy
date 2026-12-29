package dev.swirlit.indezy.config;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NetworkReviewSchemaMigrationTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final NetworkReviewSchemaMigration migration = new NetworkReviewSchemaMigration(jdbc, transactions);

    @SuppressWarnings("unchecked")
    private void stubTransactions() {
        doAnswer(invocation -> {
            invocation.<Consumer<TransactionStatus>>getArgument(0).accept(null);
            return null;
        }).when(transactions).executeWithoutResult(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void skipsNonPostgresAndMissingTables() {
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("H2");
        migration.run(null);
        verify(transactions, never()).executeWithoutResult(any());

        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("PostgreSQL");
        when(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "network_reviews")).thenReturn(false);
        when(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "company_watches")).thenReturn(false);
        migration.run(null);
        verify(transactions, never()).executeWithoutResult(any());
        verify(jdbc, never()).execute(anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void skipsNetworkReviewsMigrationWhenAlreadyAlignedAndCreatesWatchIndex() {
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("PostgreSQL");
        when(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "network_reviews")).thenReturn(true);
        when(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "company_watches")).thenReturn(true);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(NetworkReviewSchemaMigration.LEGACY_CONSTRAINT))).thenReturn(0);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(NetworkReviewSchemaMigration.DUAL_TRACK_CONSTRAINT))).thenReturn(1);
        when(jdbc.queryForObject(anyString(), eq(String.class), eq("payment_rating"))).thenReturn("YES");

        migration.run(null);

        verify(transactions, never()).executeWithoutResult(any());
        verify(jdbc).execute("CREATE INDEX IF NOT EXISTS idx_company_watch_key ON company_watches (company_key)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void migratesLegacyUniqueConstraintNotNullPaymentAndBackfillsColumns() {
        stubTransactions();
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("PostgreSQL");
        when(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "network_reviews")).thenReturn(true);
        when(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "company_watches")).thenReturn(false);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(NetworkReviewSchemaMigration.LEGACY_CONSTRAINT))).thenReturn(1);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(NetworkReviewSchemaMigration.DUAL_TRACK_CONSTRAINT))).thenReturn(null);
        when(jdbc.queryForObject(anyString(), eq(String.class), eq("payment_rating"))).thenReturn("NO");

        migration.run(null);

        InOrder order = inOrder(jdbc);
        order.verify(jdbc).execute("ALTER TABLE network_reviews DROP CONSTRAINT IF EXISTS uk_network_reviews_author_company");
        order.verify(jdbc).execute("ALTER TABLE network_reviews ALTER COLUMN payment_rating DROP NOT NULL");
        order.verify(jdbc).update("UPDATE network_reviews SET track = 'MISSION' WHERE track IS NULL");
        order.verify(jdbc).update("UPDATE network_reviews SET verified_billing = FALSE WHERE verified_billing IS NULL");
        order.verify(jdbc).update("UPDATE network_reviews SET verified_siret = FALSE WHERE verified_siret IS NULL");
        order.verify(jdbc).execute("ALTER TABLE network_reviews ADD CONSTRAINT uk_network_reviews_author_company_track " +
            "UNIQUE (author_id, company_key, track)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void relaxesOnlyPaymentRatingWhenConstraintsAlreadyMatch() {
        stubTransactions();
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("PostgreSQL");
        when(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "network_reviews")).thenReturn(true);
        when(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "company_watches")).thenReturn(false);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(NetworkReviewSchemaMigration.LEGACY_CONSTRAINT))).thenReturn(0);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(NetworkReviewSchemaMigration.DUAL_TRACK_CONSTRAINT))).thenReturn(1);
        when(jdbc.queryForObject(anyString(), eq(String.class), eq("payment_rating"))).thenReturn("NO");

        migration.run(null);

        verify(jdbc, never()).execute("ALTER TABLE network_reviews DROP CONSTRAINT IF EXISTS uk_network_reviews_author_company");
        verify(jdbc).execute("ALTER TABLE network_reviews ALTER COLUMN payment_rating DROP NOT NULL");
        verify(jdbc, never()).execute("ALTER TABLE network_reviews ADD CONSTRAINT uk_network_reviews_author_company_track " +
            "UNIQUE (author_id, company_key, track)");
    }
}
