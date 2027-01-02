package dev.swirlit.indezy.scraping;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.model.OfferSiteStatus;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.repository.OfferSiteStatusRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/** Schedule and health of each site's runs: who may run a site now, and how its last run went. */
@Service
@RequiredArgsConstructor
public class OfferSiteRuns {

    /** A failing site waits its interval doubled per failure, up to this long. */
    static final Duration MAX_BACKOFF = Duration.ofHours(24);
    private static final int MAX_ERROR_LENGTH = 500;
    /** A site is read on request at most this often. */
    public static final Duration REFRESH_EVERY = Duration.ofMinutes(15);

    private final OfferSiteStatusRepository statuses;
    private final OfferProperties properties;
    private final OfferMetrics metrics;

    /** Whether this caller may read {@code site} now: it is due and no other run holds it. */
    @RetriedOnRace
    @Transactional
    public boolean claim(OfferSite site, Instant now) {
        if (!statuses.existsById(site)) {
            statuses.saveAndFlush(new OfferSiteStatus(site, now));
        }
        return statuses.claim(site, now, now.minus(properties.staleRunAfter())) == 1;
    }

    /**
     * Makes {@code site} due now, unless it ran or was asked for in the last {@link #REFRESH_EVERY} or a run holds it: a
     * request does not read the site sooner than that, whoever makes it. Returns whether it was accepted.
     */
    @RetriedOnRace
    @Transactional
    public boolean requestRefresh(OfferSite site, Instant now) {
        if (!statuses.existsById(site)) {
            statuses.saveAndFlush(new OfferSiteStatus(site, now));
        }
        return statuses.requestRefresh(site, now, now.minus(REFRESH_EVERY), now.minus(properties.staleRunAfter())) == 1;
    }

    /** When {@code status}'s site may be asked for again: {@link #REFRESH_EVERY} after its last run or request. */
    public static Instant refreshAvailableAt(OfferSiteStatus status) {
        Instant last = status.getLastRunAt();
        if (status.getRefreshRequestedAt() != null && (last == null || status.getRefreshRequestedAt().isAfter(last))) {
            last = status.getRefreshRequestedAt();
        }
        return last == null ? null : last.plus(REFRESH_EVERY);
    }

    @RetriedOnRace
    @Transactional
    public void succeeded(OfferSite site, Instant now, int found, int created) {
        OfferSiteStatus status = statuses.findById(site).orElseGet(() -> new OfferSiteStatus(site, now));
        metrics.runEnded(site, true, found, created, durationOf(status, now));
        status.setRunningSince(null);
        status.setLastRunAt(now);
        status.setLastSuccessAt(now);
        status.setLastError(null);
        status.setLastFound(found);
        status.setLastNew(created);
        status.setConsecutiveFailures(0);
        status.setNextRunAt(now.plus(site.getRefreshInterval()));
        statuses.saveAndFlush(status);
    }

    @RetriedOnRace
    @Transactional
    public void failed(OfferSite site, Instant now, String error) {
        OfferSiteStatus status = statuses.findById(site).orElseGet(() -> new OfferSiteStatus(site, now));
        metrics.runEnded(site, false, 0, 0, durationOf(status, now));
        int failures = status.getConsecutiveFailures() + 1;
        Duration wait = site.getRefreshInterval().multipliedBy(1L << Math.min(failures, 10));
        status.setRunningSince(null);
        status.setLastRunAt(now);
        status.setLastError(error == null ? null : error.substring(0, Math.min(error.length(), MAX_ERROR_LENGTH)));
        status.setConsecutiveFailures(failures);
        status.setNextRunAt(now.plus(wait.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : wait));
        statuses.saveAndFlush(status);
    }

    /** How long the run that ends now took, from when it claimed the site. */
    private static Duration durationOf(OfferSiteStatus status, Instant now) {
        return status.getRunningSince() == null ? null : Duration.between(status.getRunningSince(), now);
    }
}
