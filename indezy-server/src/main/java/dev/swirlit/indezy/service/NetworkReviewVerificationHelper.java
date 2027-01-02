package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.NetworkReviewVote;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Verification badge checks, helpful-vote toggling, and legacy name-to-SIREN review migration extracted from
 * {@link NetworkReviewService}.
 */
final class NetworkReviewVerificationHelper {

    private NetworkReviewVerificationHelper() {
    }

    static boolean hasVerifiedBilling(InvoiceRepository invoices, ActivityReportRepository activityReports,
                                      Long freelanceId, Long clientId) {
        boolean paidInvoice = invoices != null && invoices.existsPaidWithClient(freelanceId, clientId);
        boolean validatedCra = activityReports != null && activityReports.existsValidatedWithClient(freelanceId, clientId);
        return paidInvoice || validatedCra;
    }

    static boolean hasVerifiedSiret(NetworkMemberRepository networkMembers, Long userId) {
        return networkMembers != null && networkMembers.findByUserId(userId)
            .map(m -> m.getVerifiedSiret() != null && !m.getVerifiedSiret().isBlank())
            .orElse(false);
    }

    static NetworkReviewDtos.HelpfulVoteResult toggleHelpful(NetworkReviewRepository reviews,
                                                             NetworkReviewVoteRepository reviewVotes,
                                                             Long userId, Long reviewId) {
        NetworkReview review = reviews.findById(reviewId)
            .filter(r -> r.getStatus() == NetworkReviewStatus.PUBLISHED)
            .orElseThrow(() -> new ResourceNotFoundException("Review not found"));
        if (userId.equals(review.getAuthorId())) {
            throw new InvalidStateException("You cannot mark your own review as helpful");
        }
        if (reviewVotes == null) {
            return new NetworkReviewDtos.HelpfulVoteResult(reviewId, 0, false);
        }
        Optional<NetworkReviewVote> existing = reviewVotes.findByReviewIdAndUserId(reviewId, userId);
        boolean votedByMe;
        if (existing.isPresent()) {
            reviewVotes.delete(existing.get());
            votedByMe = false;
        } else {
            NetworkReviewVote vote = new NetworkReviewVote();
            vote.setReviewId(reviewId);
            vote.setUserId(userId);
            reviewVotes.save(vote);
            votedByMe = true;
        }
        return new NetworkReviewDtos.HelpfulVoteResult(reviewId, reviewVotes.countByReviewId(reviewId), votedByMe);
    }

    static void migrateNameKeyToSiren(NetworkReviewRepository reviews, Client client) {
        String sirenKey = CompanyKeys.key(client);
        if (!sirenKey.startsWith("siren:")) {
            return;
        }
        String nameKey = CompanyKeys.nameKey(client.getCompanyName());
        if (nameKey == null) {
            return;
        }
        List<NetworkReview> legacyReviews = reviews.findByCompanyKey(nameKey);
        if (legacyReviews.isEmpty()) {
            return;
        }
        Set<String> existing = new HashSet<>();
        for (NetworkReview current : reviews.findByCompanyKey(sirenKey)) {
            existing.add(current.getAuthorId() + ":" + NetworkReviewStats.safeTrack(current).name());
        }
        List<NetworkReview> toMigrate = new ArrayList<>();
        for (NetworkReview legacy : legacyReviews) {
            String marker = legacy.getAuthorId() + ":" + NetworkReviewStats.safeTrack(legacy).name();
            if (existing.add(marker)) {
                legacy.setCompanyKey(sirenKey);
                toMigrate.add(legacy);
            }
        }
        if (!toMigrate.isEmpty()) {
            reviews.saveAllAndFlush(toMigrate);
        }
    }
}
