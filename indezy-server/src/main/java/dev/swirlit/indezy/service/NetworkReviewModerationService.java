package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkModerationDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.NetworkReportOutcome;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Administrator moderation queue for anonymous member reviews: listing held reviews, releasing/rejecting
 * held reviews with watcher notifications, and removing reported reviews.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NetworkReviewModerationService {

    private final NetworkReviewRepository reviews;
    private final NetworkNotificationService notices;
    private final AccountEventService events;
    private CompanyWatchService companyWatches;

    @Autowired(required = false)
    void setCompanyWatches(CompanyWatchService companyWatches) {
        this.companyWatches = companyWatches;
    }

    /** Raw held reviews, the oldest first, so callers can batch-preload authors before DTO mapping. */
    @Transactional(readOnly = true)
    List<NetworkReview> heldRows() {
        return reviews.findByStatusOrderByUpdatedAtAscIdAsc(NetworkReviewStatus.HELD, PageRequest.of(0, NetworkReviewService.SHOWN));
    }

    /** Maps preloaded held reviews to moderation DTOs using a preloaded author resolver. */
    List<NetworkReviewDtos.Held> toHeldDtos(List<NetworkReview> rows, Function<Long, NetworkModerationDtos.Party> party) {
        return rows.stream()
            .map(review -> new NetworkReviewDtos.Held(review.getId(), party.apply(review.getAuthorId()), review.getCompanyName(),
                review.getKind(), NetworkReviewService.safeTrack(review), review.getPaymentRating(), review.getProcessRating(), review.getRateRating(),
                review.getText(), review.getPros(), review.getCons(), review.getAdvice(),
                review.getHeldReasons() == null ? List.of() : List.of(review.getHeldReasons().split(",")),
                review.getUpdatedAt(), review.getVersion()))
            .toList();
    }

    /** The reviews held, the oldest first, for an administrator. */
    @Transactional(readOnly = true)
    public List<NetworkReviewDtos.Held> held(Function<Long, NetworkModerationDtos.Party> party) {
        return toHeldDtos(heldRows(), party);
    }

    /** Publishes a held review, with its text/sections edited when given, or rejects it; returns the rejected author id (or null if published). */
    @Transactional
    public Long release(Long adminId, Long reviewId, NetworkReviewDtos.Release release) {
        NetworkReview review = reviews.findById(reviewId).filter(found -> found.getStatus() == NetworkReviewStatus.HELD)
            .orElseThrow(() -> new ResourceNotFoundException("No held review with this id"));
        OptimisticLocks.check(NetworkReview.class, reviewId, release.version(), review.getVersion());
        Long rejectedAuthorId = null;
        if (release.publish()) {
            if (release.text() != null && !release.text().isBlank()) {
                review.setText(release.text().strip());
            }
            if (release.pros() != null) {
                review.setPros(NetworkReviewService.cleanOptional(release.pros()));
            }
            if (release.cons() != null) {
                review.setCons(NetworkReviewService.cleanOptional(release.cons()));
            }
            if (release.advice() != null) {
                review.setAdvice(NetworkReviewService.cleanOptional(release.advice()));
            }
            review.setStatus(NetworkReviewStatus.PUBLISHED);
            notices.moderation(review.getAuthorId(), NetworkNotificationType.REVIEW_PUBLISHED);
            if (companyWatches != null) {
                List<String> watchKeys = new ArrayList<>();
                watchKeys.add(review.getCompanyKey());
                String fallbackNameKey = CompanyKeys.nameKey(review.getCompanyName());
                if (fallbackNameKey != null && !fallbackNameKey.equals(review.getCompanyKey())) {
                    watchKeys.add(fallbackNameKey);
                }
                companyWatches.notifyWatchersOfNewReview(review.getAuthorId(), watchKeys);
            }
        } else {
            review.setStatus(NetworkReviewStatus.REJECTED);
            notices.moderation(review.getAuthorId(), NetworkNotificationType.REVIEW_REJECTED);
            rejectedAuthorId = review.getAuthorId();
            if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
                events.record(rejectedAuthorId, AccountEventType.NETWORK_SANCTIONED, NetworkReportOutcome.REMOVED.name());
            }
        }
        review.setHeldReasons(null);
        log.info("Administrator {} {} review {} of member {}", adminId, release.publish() ? "published" : "rejected", reviewId,
            review.getAuthorId());
        return rejectedAuthorId;
    }

    /** The name of the company a review is about, for the reports dashboard. */
    @Transactional(readOnly = true)
    public Optional<String> companyName(Long reviewId) {
        return reviews.findById(reviewId).map(NetworkReview::getCompanyName);
    }

    /** Batched company names for a set of review IDs, avoiding N+1 queries on the moderation dashboard. */
    @Transactional(readOnly = true)
    public Map<Long, String> companyNames(Collection<Long> reviewIds) {
        if (reviewIds == null || reviewIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> names = new HashMap<>();
        for (NetworkReview review : reviews.findAllById(reviewIds)) {
            if (review.getCompanyName() != null) {
                names.put(review.getId(), review.getCompanyName());
            }
        }
        return names;
    }

    /** Removes a published review after a report. */
    @Transactional
    public void remove(Long reviewId) {
        reviews.findById(reviewId).ifPresent(review -> review.setStatus(NetworkReviewStatus.REMOVED));
    }
}
