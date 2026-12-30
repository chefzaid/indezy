package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Stateless DTO mapping, sorting, deduplication, and field normalization helpers for {@link NetworkReviewService}.
 */
final class NetworkReviewMapper {

    private static final Set<String> ALLOWED_TJM_BRACKETS = Set.of(
        "<450", "450-550", "550-650", "650-750", "750-850", "850-1000", "1000+"
    );

    private NetworkReviewMapper() {
    }

    record VoteIndex(Map<Long, Long> counts, Set<Long> votedByMe) {
    }

    static Comparator<NetworkReview> comparator(String sort, Map<Long, Long> voteCounts) {
        String key = sort == null ? "NEWEST" : sort.toUpperCase(Locale.ROOT);
        Comparator<NetworkReview> newest = Comparator
            .comparing(NetworkReview::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(NetworkReview::getId, Comparator.nullsLast(Comparator.reverseOrder()));
        return switch (key) {
            case "HELPFUL" -> Comparator.<NetworkReview>comparingLong(r -> voteCounts.getOrDefault(r.getId(), 0L))
                .reversed().thenComparing(newest);
            case "HIGHEST" -> Comparator.comparingDouble(NetworkReviewStats::score).reversed().thenComparing(newest);
            case "LOWEST" -> Comparator.comparingDouble(NetworkReviewStats::score).thenComparing(newest);
            default -> newest;
        };
    }

    static List<NetworkReview> deduplicateByAuthorAndTrack(List<NetworkReview> listed) {
        Set<String> seen = new HashSet<>();
        List<NetworkReview> unique = new ArrayList<>();
        for (NetworkReview review : listed) {
            if (seen.add(review.getAuthorId() + "|" + NetworkReviewStats.safeTrack(review).name())) {
                unique.add(review);
            }
        }
        return unique;
    }

    /** The names a review must not give: the full name and the last name. */
    static List<String> names(Contact contact) {
        List<String> names = new ArrayList<>();
        String full = (Objects.toString(contact.getFirstName(), "") + " " + Objects.toString(contact.getLastName(), "")).strip();
        if (!full.isEmpty()) {
            names.add(full);
        }
        if (contact.getLastName() != null && !contact.getLastName().isBlank()) {
            names.add(contact.getLastName().strip());
        }
        return names;
    }

    static String cleanOptional(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    static String sanitizeBracket(String bracket) {
        if (bracket == null) {
            return null;
        }
        String cleaned = bracket.strip();
        return ALLOWED_TJM_BRACKETS.contains(cleaned) ? cleaned : null;
    }

    static String serializeTags(List<ReviewProcessTag> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        return tags.stream().filter(Objects::nonNull).distinct().map(Enum::name).collect(Collectors.joining(","));
    }

    static List<ReviewProcessTag> parseTags(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<ReviewProcessTag> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            try {
                out.add(ReviewProcessTag.valueOf(part.strip()));
            } catch (IllegalArgumentException ignored) {
                // Skip any unknown legacy token gracefully.
            }
        }
        return out;
    }

    static NetworkReviewDtos.Review toDto(NetworkReview review, Long readerId, VoteIndex votes) {
        long helpful = review.getId() == null ? 0L : votes.counts().getOrDefault(review.getId(), 0L);
        boolean voted = review.getId() != null && votes.votedByMe().contains(review.getId());
        return new NetworkReviewDtos.Review(
            review.getId(), review.getKind(), NetworkReviewStats.safeTrack(review),
            review.getPaymentRating(), review.getProcessRating(), review.getRateRating(),
            review.getWouldWorkAgain(),
            review.getEngineeringCultureRating(), review.getTechStackAutonomyRating(),
            review.getRemoteRealityRating(), review.getRenewalFriendlinessRating(),
            review.getMarginTransparencyRating(), review.getAdminSmoothnessRating(),
            review.getAccountManagerRating(), review.getContractFairnessRating(),
            review.getCommunicationRating(), review.getTechnicalRelevanceRating(),
            parseTags(review.getProcessTags()),
            review.getText(), review.getPros(), review.getCons(), review.getAdvice(),
            review.getMissionYear(), review.getMissionQuarter(), review.getPricingKind(), review.getWorkMode(),
            review.isVerifiedBilling(), review.isVerifiedSiret(),
            helpful, voted, review.getUpdatedAt(), review.getAuthorId().equals(readerId));
    }

    static NetworkReviewDtos.Mine mine(NetworkReview review) {
        return new NetworkReviewDtos.Mine(
            review.getId(), NetworkReviewStats.safeTrack(review), review.getStatus(),
            review.getPaymentRating(), review.getProcessRating(), review.getRateRating(),
            review.getWouldWorkAgain(),
            review.getEngineeringCultureRating(), review.getTechStackAutonomyRating(),
            review.getRemoteRealityRating(), review.getRenewalFriendlinessRating(),
            review.getMarginTransparencyRating(), review.getAdminSmoothnessRating(),
            review.getAccountManagerRating(), review.getContractFairnessRating(),
            review.getCommunicationRating(), review.getTechnicalRelevanceRating(),
            parseTags(review.getProcessTags()),
            review.getText(), review.getPros(), review.getCons(), review.getAdvice(),
            review.getMissionYear(), review.getMissionQuarter(), review.getPricingKind(), review.getWorkMode(),
            review.getTjmBracket(), review.isVerifiedBilling(), review.isVerifiedSiret(),
            review.getHeldReasons() == null ? List.of() : Stream.of(review.getHeldReasons().split(",")).toList(),
            review.getUpdatedAt(), review.getVersion());
    }

    static NetworkReviewService.Exported toExported(NetworkReview review) {
        return new NetworkReviewService.Exported(
            review.getCompanyKey(), review.getCompanyName(), review.getKind(), NetworkReviewStats.safeTrack(review),
            review.getPaymentRating(), review.getProcessRating(), review.getRateRating(),
            review.getWouldWorkAgain(),
            review.getEngineeringCultureRating(), review.getTechStackAutonomyRating(),
            review.getRemoteRealityRating(), review.getRenewalFriendlinessRating(),
            review.getMarginTransparencyRating(), review.getAdminSmoothnessRating(),
            review.getAccountManagerRating(), review.getContractFairnessRating(),
            review.getCommunicationRating(), review.getTechnicalRelevanceRating(),
            parseTags(review.getProcessTags()),
            review.getText(), review.getPros(), review.getCons(), review.getAdvice(),
            review.getMissionYear(), review.getMissionQuarter(), review.getPricingKind(), review.getWorkMode(),
            review.getTjmBracket(), review.isVerifiedBilling(), review.isVerifiedSiret(),
            review.getStatus(), review.getCreatedAt(), review.getUpdatedAt());
    }
}
