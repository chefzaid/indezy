package dev.swirlit.indezy.service;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OfferMentionIndexerTest {

    private static final PlatformTransactionManager NOOP_TX = new AbstractPlatformTransactionManager() {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    };

    @Test
    void coversBlankTermFilteringAddTermStatesLockRaceAndPendingBatchLoops() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Clock clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC);
        OfferMentionIndexer indexer = new OfferMentionIndexer(jdbc, NOOP_TX, clock);

        // First readIndexed -> ["java"]; then after addTerm -> ["java", "go", "rust", "kafka"]
        when(jdbc.queryForList(contains("WHERE indexed = TRUE"), eq(String.class)))
            .thenReturn(List.of("java"), List.of("java", "go", "rust", "kafka"));
        // Lock row absent -> insert races with DataIntegrityViolationException -> lock succeeds
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(String.class), eq(OfferMentionIndexer.LOCK)))
            .thenReturn(List.of(), List.of(OfferMentionIndexer.LOCK));
        when(jdbc.update(contains("INSERT INTO offer_terms"), eq(OfferMentionIndexer.LOCK), any()))
            .thenThrow(new DataIntegrityViolationException("race"));

        // addTerm states: "go" already TRUE (early return), "rust" exists as FALSE (skip insert, text search),
        // "kafka" empty (insert, text search), "ai" empty (short term skill-only search)
        when(jdbc.queryForList(contains("SELECT indexed FROM offer_terms"), eq(Boolean.class), eq("go")))
            .thenReturn(List.of(Boolean.TRUE));
        when(jdbc.queryForList(contains("SELECT indexed FROM offer_terms"), eq(Boolean.class), eq("rust")))
            .thenReturn(List.of(Boolean.FALSE));
        when(jdbc.queryForList(contains("SELECT indexed FROM offer_terms"), eq(Boolean.class), eq("kafka")))
            .thenReturn(List.of());

        Set<String> result = indexer.indexed(List.of("   ", "java", "go", "rust", "kafka"));
        assertThat(result).containsExactlyInAnyOrder("java", "go", "rust", "kafka");
        // Cached hit with no missing terms
        assertThat(indexer.indexed(List.of("java", "  "))).containsExactly("java");

        // indexPending: 0 batches (loop skipped), 1 batch returning 1 offer (loop finishes normally), and 2 batches stopping on 0
        assertThat(indexer.indexPending(0)).isZero();

        when(jdbc.queryForList(contains("FOR UPDATE"), eq(String.class), eq(OfferMentionIndexer.LOCK)))
            .thenReturn(List.of(OfferMentionIndexer.LOCK));
        when(jdbc.queryForList(contains("FROM job_offers WHERE mentions_indexed_at IS NULL")))
            .thenReturn(
                List.of(Map.of("id", 1L, "search_text", "java developer")),
                List.of());
        when(jdbc.queryForList(contains("SELECT term FROM offer_terms WHERE term <> ?"), eq(String.class), eq(OfferMentionIndexer.LOCK)))
            .thenReturn(List.of("java"));
        org.mockito.Mockito.doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(1);
            assertThat(handler).isNotNull();
            return null;
        }).when(jdbc).query(contains("FROM job_offer_skills"), any(RowCallbackHandler.class));

        assertThat(indexer.indexPending(1)).isEqualTo(1);
        assertThat(indexer.indexPending(2)).isZero();
    }
}
