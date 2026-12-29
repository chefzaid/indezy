package dev.swirlit.indezy.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Aligns an existing PostgreSQL {@code network_reviews} and {@code company_watches} schema with the dual-track
 * review model ({@code MISSION} vs {@code INTERVIEW}).
 *
 * <p>Hibernate's {@code ddl-auto: update} never drops legacy unique constraints or relaxes {@code NOT NULL}
 * columns on PostgreSQL. This idempotent runner drops {@code uk_network_reviews_author_company}, relaxes
 * {@code payment_rating NOT NULL}, backfills legacy rows ({@code track = 'MISSION'}, {@code verified_billing = false},
 * {@code verified_siret = false}), ensures {@code uk_network_reviews_author_company_track}, and ensures
 * {@code idx_company_watch_key} exists.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
@Slf4j
public class NetworkReviewSchemaMigration implements ApplicationRunner {

    static final String LEGACY_CONSTRAINT = "uk_network_reviews_author_company";
    static final String DUAL_TRACK_CONSTRAINT = "uk_network_reviews_author_company_track";
    static final String WATCH_KEY_INDEX = "idx_company_watch_key";

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    @Override
    public void run(ApplicationArguments args) {
        if (!PostgresCatalog.isPostgres(jdbcTemplate)) {
            return;
        }
        if (PostgresCatalog.tableExists(jdbcTemplate, "network_reviews")) {
            migrateNetworkReviews();
        }
        if (PostgresCatalog.tableExists(jdbcTemplate, "company_watches")) {
            jdbcTemplate.execute("CREATE INDEX IF NOT EXISTS " + WATCH_KEY_INDEX + " ON company_watches (company_key)");
        }
    }

    private void migrateNetworkReviews() {
        boolean hasLegacyConstraint = constraintExists(LEGACY_CONSTRAINT);
        boolean hasDualTrackConstraint = constraintExists(DUAL_TRACK_CONSTRAINT);
        boolean paymentNotNull = isColumnNotNull("payment_rating");
        if (!hasLegacyConstraint && hasDualTrackConstraint && !paymentNotNull) {
            return;
        }
        transactionTemplate.executeWithoutResult(status -> {
            if (hasLegacyConstraint) {
                jdbcTemplate.execute("ALTER TABLE network_reviews DROP CONSTRAINT IF EXISTS " + LEGACY_CONSTRAINT);
            }
            if (paymentNotNull) {
                jdbcTemplate.execute("ALTER TABLE network_reviews ALTER COLUMN payment_rating DROP NOT NULL");
            }
            jdbcTemplate.update("UPDATE network_reviews SET track = 'MISSION' WHERE track IS NULL");
            jdbcTemplate.update("UPDATE network_reviews SET verified_billing = FALSE WHERE verified_billing IS NULL");
            jdbcTemplate.update("UPDATE network_reviews SET verified_siret = FALSE WHERE verified_siret IS NULL");
            if (!hasDualTrackConstraint) {
                jdbcTemplate.execute("ALTER TABLE network_reviews ADD CONSTRAINT " + DUAL_TRACK_CONSTRAINT +
                    " UNIQUE (author_id, company_key, track)");
            }
            log.info("Aligned network_reviews schema for dual-track reviews");
        });
    }

    private boolean constraintExists(String name) {
        Integer count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM pg_constraint WHERE conrelid = 'network_reviews'::regclass AND conname = ?",
            Integer.class, name);
        return count != null && count > 0;
    }

    private boolean isColumnNotNull(String column) {
        String nullable = jdbcTemplate.queryForObject(
            "SELECT is_nullable FROM information_schema.columns " +
                "WHERE table_schema = current_schema() AND table_name = 'network_reviews' AND column_name = ?",
            String.class, column);
        return "NO".equalsIgnoreCase(nullable);
    }
}
