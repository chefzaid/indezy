package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.OfferVerdict;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface OfferVerdictRepository extends JpaRepository<OfferVerdict, Long> {

    Optional<OfferVerdict> findByFreelanceIdAndOfferId(Long freelanceId, Long offerId);

    List<OfferVerdict> findByFreelanceIdAndOfferIdIn(Long freelanceId, Collection<Long> offerIds);

    /** The workspace's verdicts given since {@code since}, newest first. */
    List<OfferVerdict> findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(Long freelanceId, java.time.LocalDateTime since);

    /** The verdicts of offers the feed no longer keeps. */
    @Modifying(flushAutomatically = true)
    @Transactional
    @Query("DELETE FROM OfferVerdict v WHERE NOT EXISTS (SELECT o.id FROM JobOffer o WHERE o.id = v.offerId)")
    int deleteOrphans();
}
