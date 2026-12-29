package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.model.enums.ReviewTrend;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Shared review scoring, track-separated averages, 12-month trend, TJM k-anonymity brackets, tag parsing,
 * and DTO mapping used across {@link NetworkReviewService}, {@link CompanyReputationService},
 * {@link InterviewBriefService}, and {@link ExternalBenchmarksService}.
 */
final class NetworkReviewStats {

    private static final double TENTHS = 10.0;
    private static final double TREND_THRESHOLD = 0.25;

    private NetworkReviewStats() {
    }

    static NetworkReviewTrack safeTrack(NetworkReview review) {
        return review.getTrack() == null ? NetworkReviewTrack.MISSION : review.getTrack();
    }

    /** Per-review numeric score across rated (> 0) axes for the review's track, or 0.0 when unrated. */
    static double score(NetworkReview r) {
        int sum = 0;
        int count = 0;
        if (safeTrack(r) == NetworkReviewTrack.MISSION) {
            for (Integer v : new Integer[] {r.getPaymentRating(), r.getProcessRating(), r.getRateRating()}) {
                if (v != null && v > 0) {
                    sum += v;
                    count++;
                }
            }
        } else {
            for (Integer v : new Integer[] {r.getProcessRating(), r.getCommunicationRating(),
                r.getRateRating(), r.getTechnicalRelevanceRating()}) {
                if (v != null && v > 0) {
                    sum += v;
                    count++;
                }
            }
        }
        return count == 0 ? 0.0 : (double) sum / count;
    }

    static Double averageOverall(List<NetworkReview> reviews) {
        var avg = reviews.stream().mapToDouble(NetworkReviewStats::score).filter(v -> v > 0).average();
        return avg.isPresent() ? roundTenth(avg.getAsDouble()) : null;
    }

    static NetworkReviewDtos.MissionAverages missionAverages(List<NetworkReview> missionReviews) {
        Double overall = averageOverall(missionReviews);
        List<Boolean> recs = missionReviews.stream().map(NetworkReview::getWouldWorkAgain).filter(Objects::nonNull).toList();
        Double recPct = recs.isEmpty() ? null :
            roundTenth(recs.stream().filter(Boolean::booleanValue).count() * 100.0 / recs.size());
        return new NetworkReviewDtos.MissionAverages(
            averageNullable(missionReviews, NetworkReview::getPaymentRating),
            averageNullable(missionReviews, NetworkReview::getProcessRating),
            averageNullable(missionReviews, NetworkReview::getRateRating),
            overall,
            recPct,
            averageNullable(missionReviews, NetworkReview::getEngineeringCultureRating),
            averageNullable(missionReviews, NetworkReview::getTechStackAutonomyRating),
            averageNullable(missionReviews, NetworkReview::getRemoteRealityRating),
            averageNullable(missionReviews, NetworkReview::getRenewalFriendlinessRating),
            averageNullable(missionReviews, NetworkReview::getMarginTransparencyRating),
            averageNullable(missionReviews, NetworkReview::getAdminSmoothnessRating),
            averageNullable(missionReviews, NetworkReview::getAccountManagerRating),
            averageNullable(missionReviews, NetworkReview::getContractFairnessRating));
    }

    static NetworkReviewDtos.InterviewAverages interviewAverages(List<NetworkReview> interviewReviews) {
        Map<ReviewProcessTag, Long> tags = new EnumMap<>(ReviewProcessTag.class);
        for (NetworkReview r : interviewReviews) {
            for (ReviewProcessTag tag : parseTags(r.getProcessTags())) {
                tags.merge(tag, 1L, Long::sum);
            }
        }
        return new NetworkReviewDtos.InterviewAverages(
            averageNullable(interviewReviews, NetworkReview::getProcessRating),
            averageNullable(interviewReviews, NetworkReview::getCommunicationRating),
            averageNullable(interviewReviews, NetworkReview::getRateRating),
            averageNullable(interviewReviews, NetworkReview::getTechnicalRelevanceRating),
            averageOverall(interviewReviews),
            tags);
    }

    /** Compares last-12-month mission review average against older reviews (excluding unrated 0.0 scores). */
    static NetworkReviewDtos.TrendSummary trend(List<NetworkReview> missionReviews, LocalDateTime cutoff) {
        List<NetworkReview> recent = new ArrayList<>();
        List<NetworkReview> older = new ArrayList<>();
        for (NetworkReview r : missionReviews) {
            LocalDateTime ts = r.getUpdatedAt() != null ? r.getUpdatedAt() : r.getCreatedAt();
            if (ts == null || !ts.isBefore(cutoff)) {
                recent.add(r);
            } else {
                older.add(r);
            }
        }
        if (recent.size() < 2 || older.size() < 2) {
            return null;
        }
        Double recentAvg = averageOverall(recent);
        Double olderAvg = averageOverall(older);
        if (recentAvg == null || olderAvg == null) {
            return null;
        }
        double diff = recentAvg - olderAvg;
        ReviewTrend direction = diff >= TREND_THRESHOLD ? ReviewTrend.IMPROVING :
            diff <= -TREND_THRESHOLD ? ReviewTrend.DECLINING : ReviewTrend.STABLE;
        return new NetworkReviewDtos.TrendSummary(direction, recentAvg, olderAvg, recent.size(), older.size());
    }

    static List<NetworkReviewDtos.BracketCount> tjmBrackets(List<NetworkReview> missionReviews, int kAnonymity) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int total = 0;
        for (NetworkReview r : missionReviews) {
            if (r.getTjmBracket() != null && !r.getTjmBracket().isBlank()) {
                counts.merge(r.getTjmBracket(), 1, Integer::sum);
                total++;
            }
        }
        if (total < kAnonymity) {
            return List.of();
        }
        return counts.entrySet().stream()
            .map(e -> new NetworkReviewDtos.BracketCount(e.getKey(), e.getValue()))
            .toList();
    }

    static NetworkReviewDtos.Review toReviewDto(NetworkReview r, Long readerId,
                                                Map<Long, Long> voteCounts, Set<Long> myVotes) {
        Long id = r.getId();
        return new NetworkReviewDtos.Review(
            id, r.getKind(), safeTrack(r),
            r.getPaymentRating(), r.getProcessRating(), r.getRateRating(), r.getWouldWorkAgain(),
            r.getEngineeringCultureRating(), r.getTechStackAutonomyRating(),
            r.getRemoteRealityRating(), r.getRenewalFriendlinessRating(),
            r.getMarginTransparencyRating(), r.getAdminSmoothnessRating(),
            r.getAccountManagerRating(), r.getContractFairnessRating(),
            r.getCommunicationRating(), r.getTechnicalRelevanceRating(),
            parseTags(r.getProcessTags()),
            r.getText(), r.getPros(), r.getCons(), r.getAdvice(),
            r.getMissionYear(), r.getMissionQuarter(), r.getPricingKind(), r.getWorkMode(),
            r.isVerifiedBilling(), r.isVerifiedSiret(),
            id == null ? 0L : voteCounts.getOrDefault(id, 0L),
            id != null && myVotes.contains(id),
            r.getUpdatedAt(), r.getAuthorId() != null && r.getAuthorId().equals(readerId));
    }

    static List<ReviewProcessTag> parseTags(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<ReviewProcessTag> out = new ArrayList<>();
        for (String token : raw.split(",")) {
            try {
                out.add(ReviewProcessTag.valueOf(token.strip()));
            } catch (IllegalArgumentException ignored) {
                // Skip unrecognized tokens.
            }
        }
        return out;
    }

    static Double averageNullable(List<NetworkReview> reviews, Function<NetworkReview, Integer> getter) {
        List<Integer> values = reviews.stream().map(getter).filter(v -> v != null && v > 0).toList();
        if (values.isEmpty()) {
            return null;
        }
        return roundTenth(values.stream().mapToInt(Integer::intValue).average().orElse(0.0));
    }

    static double roundTenth(double value) {
        return Math.round(value * TENTHS) / TENTHS;
    }
}
