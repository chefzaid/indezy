package dev.swirlit.indezy.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferSearchIndexTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final OfferSearchIndex index = new OfferSearchIndex(jdbc);

    @BeforeEach
    void setUp() {
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("PostgreSQL");
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq("job_offers"))).thenReturn(true);
        when(jdbc.queryForList(contains("reloptions"), eq(String.class), eq("job_offers"))).thenReturn(List.of("fillfactor=100,toast_tuple_target=256"));
    }

    @Test
    void keepsTheOffersRowsNarrowOnceAndGoesOnWhenRefused() {
        validity(true);
        when(jdbc.queryForList(contains("reloptions"), eq(String.class), eq("job_offers"))).thenReturn(java.util.Arrays.asList((String) null));

        index.run(null);
        verify(jdbc).execute("ALTER TABLE job_offers SET (toast_tuple_target = 256)");

        doThrow(new DataAccessResourceFailureException("must be owner of table job_offers"))
            .when(jdbc).execute("ALTER TABLE job_offers SET (toast_tuple_target = 256)");
        validity();
        index.run(null);
        verify(jdbc).execute(startsWith("CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_job_offers_search_text_trgm"));
    }

    @Test
    void buildsTheIndexWithTheExtensionWhenMissing() {
        validity();

        index.run(null);

        var order = inOrder(jdbc);
        order.verify(jdbc).execute("CREATE EXTENSION IF NOT EXISTS pg_trgm");
        order.verify(jdbc).execute("CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_job_offers_search_text_trgm ON job_offers " +
            "USING gin (search_text gin_trgm_ops)");
        verify(jdbc, never()).execute(startsWith("DROP"));
    }

    @Test
    void buildsAgainAnIndexAnInterruptedBuildLeftInvalid() {
        validity(false);

        index.run(null);

        var order = inOrder(jdbc);
        order.verify(jdbc).execute("DROP INDEX CONCURRENTLY IF EXISTS idx_job_offers_search_text_trgm");
        order.verify(jdbc).execute(startsWith("CREATE INDEX CONCURRENTLY"));
    }

    @Test
    void leavesAValidIndexAlone() {
        validity(true);

        index.run(null);

        verify(jdbc, never()).execute(anyString());
    }

    @Test
    void keepsSearchingWithoutTheIndexWhenTheExtensionIsRefused() {
        validity();
        doThrow(new DataAccessResourceFailureException("permission denied to create extension \"pg_trgm\""))
            .when(jdbc).execute("CREATE EXTENSION IF NOT EXISTS pg_trgm");

        index.run(null);

        verify(jdbc, never()).execute(contains("gin_trgm_ops"));
        // The mentions' index needs no extension.
        verify(jdbc).execute("CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_job_offers_mentions_indexed ON job_offers (mentions_indexed_at, id)");
    }

    @Test
    void buildsTheMentionsIndexAloneWhenOnlyItIsMissingOrInvalid() {
        when(jdbc.queryForList(anyString(), eq(Boolean.class), eq(OfferSearchIndex.INDEX))).thenReturn(List.of(true));
        when(jdbc.queryForList(anyString(), eq(Boolean.class), eq(OfferSearchIndex.MENTIONS_INDEX))).thenReturn(List.of(false));

        index.run(null);

        var order = inOrder(jdbc);
        order.verify(jdbc).execute("DROP INDEX CONCURRENTLY IF EXISTS idx_job_offers_mentions_indexed");
        order.verify(jdbc).execute("CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_job_offers_mentions_indexed ON job_offers (mentions_indexed_at, id)");
        verify(jdbc, never()).execute(contains("pg_trgm"));
    }

    @Test
    void goesOnWhenTheMentionsIndexCannotBeBuilt() {
        validity();
        doThrow(new DataAccessResourceFailureException("canceling statement due to lock timeout"))
            .when(jdbc).execute(contains("idx_job_offers_mentions_indexed ON"));

        index.run(null);

        verify(jdbc).execute(contains("gin_trgm_ops"));
    }

    @Test
    void changesNothingOnAnotherDatabaseOrBeforeTheTableExists() {
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("H2");
        index.run(null);
        when(jdbc.execute(any(ConnectionCallback.class))).thenReturn("PostgreSQL");
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq("job_offers"))).thenReturn(false);
        index.run(null);

        verify(jdbc, never()).queryForList(anyString(), eq(Boolean.class), eq(OfferSearchIndex.INDEX));
        verify(jdbc, never()).execute(anyString());
    }

    /** Both indexes in the same state. */
    private void validity(Boolean... valid) {
        when(jdbc.queryForList(anyString(), eq(Boolean.class), eq(OfferSearchIndex.INDEX))).thenReturn(List.of(valid));
        when(jdbc.queryForList(anyString(), eq(Boolean.class), eq(OfferSearchIndex.MENTIONS_INDEX))).thenReturn(List.of(valid));
    }
}
