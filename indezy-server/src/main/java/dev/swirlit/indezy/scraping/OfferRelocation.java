package dev.swirlit.indezy.scraping;

import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.service.Transactions;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Locates the stored offers that name a place and have no coordinates: a lookup that timed out is not remembered, and
 * the sites read page by page never read a stored offer again, so nothing else would ask once more. Lookups answered
 * before come from the geocoding cache. Geocoding HTTP calls run outside any database transaction so HikariCP
 * connections are never held across external network waits.
 */
@Service
@RequiredArgsConstructor
public class OfferRelocation {

    /** Offers looked up per batch: a lookup may wait on the geocoding service. */
    static final int BATCH = 50;

    private final JobOfferRepository offers;
    private final OfferNormalizer normalizer;
    private Transactions transactions = Transactions.inline();

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        this.transactions = transactions != null ? transactions : Transactions.inline();
    }

    /** Looks up to {@value #BATCH} offers after {@code afterId} up again; the last one looked at, or {@code null} when none was left. */
    public Long locateStoredOffers(Long afterId) {
        List<JobOffer> unlocated = transactions.read(() -> offers.findUnlocatedAfter(afterId, PageRequest.of(0, BATCH)));
        if (unlocated.isEmpty()) {
            return null;
        }
        Long lastId = unlocated.getLast().getId();
        // Run external geocoding lookups outside any open database transaction.
        unlocated.forEach(normalizer::relocate);
        List<JobOffer> located = unlocated.stream()
            .filter(offer -> offer.getLatitude() != null && offer.getLongitude() != null)
            .toList();
        if (!located.isEmpty()) {
            transactions.write(() -> {
                offers.saveAllAndFlush(located);
                return null;
            });
        }
        return lastId;
    }
}
