package dev.swirlit.indezy.integration;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** The statements a request prepares, as the query-count tests compare them. */
final class QueryCounts {

    private QueryCounts() {
    }

    /**
     * Counts the request's statements. A request notes its session's last activity once every five minutes
     * ({@code AccountSessionService.SEEN_EVERY}): the sessions are noted as seen just before, so that the one statement
     * that writes it falls in no count, whichever minute a measured request runs in.
     */
    static long statementsFor(EntityManagerFactory entityManagerFactory, JdbcTemplate jdbcTemplate, Runnable request) {
        jdbcTemplate.update("UPDATE account_sessions SET last_seen_at = ?", LocalDateTime.now(ZoneOffset.UTC));
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        request.run();
        long count = statistics.getPrepareStatementCount();
        statistics.setStatisticsEnabled(false);
        return count;
    }
}
