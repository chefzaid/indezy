package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.model.enums.ReviewTrend;
import dev.swirlit.indezy.model.enums.WorkMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Members' anonymous reviews of clients and ESNs across Mission and Interview tracks. */
public final class NetworkReviewDtos {

    private NetworkReviewDtos() {
    }

    /**
     * A review draft as its author submits it. Defaults {@code track} to {@link NetworkReviewTrack#MISSION}
     * when omitted for backward compatibility.
     */
    public record Draft(
        NetworkReviewTrack track,
        @Min(1) @Max(5) Integer paymentRating,
        @NotNull @Min(1) @Max(5) Integer processRating,
        @NotNull @Min(1) @Max(5) Integer rateRating,
        @NotBlank @Size(min = 20, max = NetworkReview.TEXT_MAX) String text,
        Boolean wouldWorkAgain,
        @Min(1) @Max(5) Integer engineeringCultureRating,
        @Min(1) @Max(5) Integer techStackAutonomyRating,
        @Min(1) @Max(5) Integer remoteRealityRating,
        @Min(1) @Max(5) Integer renewalFriendlinessRating,
        @Min(1) @Max(5) Integer marginTransparencyRating,
        @Min(1) @Max(5) Integer adminSmoothnessRating,
        @Min(1) @Max(5) Integer accountManagerRating,
        @Min(1) @Max(5) Integer contractFairnessRating,
        @Min(1) @Max(5) Integer communicationRating,
        @Min(1) @Max(5) Integer technicalRelevanceRating,
        @Size(max = 20) List<@jakarta.validation.constraints.NotNull ReviewProcessTag> processTags,
        @Size(max = NetworkReview.SECTION_MAX) String pros,
        @Size(max = NetworkReview.SECTION_MAX) String cons,
        @Size(max = NetworkReview.SECTION_MAX) String advice,
        @Min(2000) @Max(2100) Integer missionYear,
        @Min(1) @Max(4) Integer missionQuarter,
        OfferPricingKind pricingKind,
        WorkMode workMode,
        @Size(max = 24) String tjmBracket,
        Long version) {

        public Draft {
            processTags = processTags == null ? List.of() : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(processTags));
        }

        @Override
        public List<ReviewProcessTag> processTags() {
            return java.util.Collections.unmodifiableList(processTags);
        }

        /** Backward-compatible 4-argument constructor for Mission track reviews. */
        public Draft(Integer paymentRating, Integer processRating, Integer rateRating, String text) {
            this(NetworkReviewTrack.MISSION, paymentRating, processRating, rateRating, text,
                null, null, null, null, null, null, null, null, null, null, null,
                List.of(), null, null, null, null, null, null, null, null, null);
        }

        public NetworkReviewTrack resolvedTrack() {
            return track == null ? NetworkReviewTrack.MISSION : track;
        }

        // Spring MVC logs bodies through toString at DEBUG: never leak review content.
        @Override
        public String toString() {
            return "Draft[track=" + resolvedTrack() + ", ratings=" + paymentRating + "/" + processRating + "/" + rateRating + "]";
        }
    }

    /** A published review, without its author; {@code mine} when the reader wrote it. */
    public record Review(
        Long id,
        NetworkReviewKind kind,
        NetworkReviewTrack track,
        Integer paymentRating,
        int processRating,
        int rateRating,
        Boolean wouldWorkAgain,
        Integer engineeringCultureRating,
        Integer techStackAutonomyRating,
        Integer remoteRealityRating,
        Integer renewalFriendlinessRating,
        Integer marginTransparencyRating,
        Integer adminSmoothnessRating,
        Integer accountManagerRating,
        Integer contractFairnessRating,
        Integer communicationRating,
        Integer technicalRelevanceRating,
        List<ReviewProcessTag> processTags,
        String text,
        String pros,
        String cons,
        String advice,
        Integer missionYear,
        Integer missionQuarter,
        OfferPricingKind pricingKind,
        WorkMode workMode,
        boolean verifiedBilling,
        boolean verifiedSiret,
        long helpfulCount,
        boolean helpfulVotedByMe,
        LocalDateTime updatedAt,
        boolean mine) {

        public Review {
            processTags = processTags == null ? List.of() : List.copyOf(processTags);
        }
    }

    /** The reader's own review of the company on a track, whatever its status, with why it is held. */
    public record Mine(
        Long id,
        NetworkReviewTrack track,
        NetworkReviewStatus status,
        Integer paymentRating,
        int processRating,
        int rateRating,
        Boolean wouldWorkAgain,
        Integer engineeringCultureRating,
        Integer techStackAutonomyRating,
        Integer remoteRealityRating,
        Integer renewalFriendlinessRating,
        Integer marginTransparencyRating,
        Integer adminSmoothnessRating,
        Integer accountManagerRating,
        Integer contractFairnessRating,
        Integer communicationRating,
        Integer technicalRelevanceRating,
        List<ReviewProcessTag> processTags,
        String text,
        String pros,
        String cons,
        String advice,
        Integer missionYear,
        Integer missionQuarter,
        OfferPricingKind pricingKind,
        WorkMode workMode,
        String tjmBracket,
        boolean verifiedBilling,
        boolean verifiedSiret,
        List<String> heldReasons,
        LocalDateTime updatedAt,
        Long version) {

        public Mine {
            processTags = processTags == null ? List.of() : List.copyOf(processTags);
            heldReasons = heldReasons == null ? List.of() : List.copyOf(heldReasons);
        }
    }

    /** Aggregated averages across all Mission-track ratings (core + client-specific + ESN-specific). */
    public record MissionAverages(
        Double payment,
        Double process,
        Double rate,
        Double overall,
        Double wouldWorkAgainPercent,
        Double engineeringCulture,
        Double techStackAutonomy,
        Double remoteReality,
        Double renewalFriendliness,
        Double marginTransparency,
        Double adminSmoothness,
        Double accountManager,
        Double contractFairness) {
    }

    /** Aggregated averages and process signal counts across all Interview-track reviews. */
    public record InterviewAverages(
        Double processSpeed,
        Double communication,
        Double rateTransparency,
        Double technicalRelevance,
        Double overall,
        Map<ReviewProcessTag, Long> tagCounts) {

        public InterviewAverages {
            tagCounts = tagCounts == null ? Map.of() : Map.copyOf(tagCounts);
        }
    }

    /** 12-month reputation trajectory comparing recent Mission reviews against older ones. */
    public record TrendSummary(
        ReviewTrend direction,
        Double recentAverage,
        Double olderAverage,
        int recentCount,
        int olderCount) {
    }

    /** Anonymous TJM bracket distribution, populated only once >= 5 freelancers report a bracket. */
    public record BracketCount(String bracket, int count) {
    }

    /** Helpful vote toggle response. */
    public record HelpfulVoteResult(Long reviewId, long helpfulCount, boolean votedByMe) {
    }

    /** Contextual review nudge suggesting an anonymous Mission or Interview review. */
    public record ReviewNudge(
        Long clientId,
        String companyName,
        NetworkReviewKind kind,
        NetworkReviewTrack track,
        String reasonCode,
        Long projectId,
        String projectRole) {
        @Override
        public String toString() {
            return "ReviewNudge[clientId=" + clientId + ", kind=" + kind + ", track=" + track + "]";
        }
    }

    /**
     * What the network says of one of the workspace's clients: separate Mission and Interview track averages,
     * 12-month trend, k-anonymous TJM brackets, filtered/sorted reviews, the reader's own reviews per track,
     * and eligibility flags for each track.
     */
    public record Company(
        String companyName,
        NetworkReviewKind kind,
        int count,
        Double paymentAverage,
        Double processAverage,
        Double rateAverage,
        List<Review> reviews,
        Mine mine,
        boolean canReview,
        boolean canReviewInterview,
        Mine mineInterview,
        int missionCount,
        int interviewCount,
        int verifiedBillingCount,
        MissionAverages missionAverages,
        InterviewAverages interviewAverages,
        TrendSummary trend,
        List<BracketCount> tjmBrackets) {
        @Override
        public String toString() {
            return "Company[kind=" + kind + ", count=" + count + "]";
        }

        public Company {
            reviews = reviews == null ? List.of() : List.copyOf(reviews);
            tjmBrackets = tjmBrackets == null ? List.of() : List.copyOf(tjmBrackets);
        }
    }

    /** A review held for an administrator, with its author and why it was held. */
    public record Held(Long id, NetworkModerationDtos.Party author, String companyName, NetworkReviewKind kind,
                       NetworkReviewTrack track, Integer paymentRating, int processRating, int rateRating,
                       String text, String pros, String cons, String advice,
                       List<String> reasons, LocalDateTime createdAt, Long version) {

        public Held {
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
        }

        @Override
        public String toString() {
            return "Held[id=" + id + ", track=" + track + ", reasons=" + reasons + "]";
        }
    }

    /** An administrator's decision on a held review: published (with text/sections edited, when given) or rejected. */
    public record Release(boolean publish,
                          @Size(max = NetworkReview.TEXT_MAX) String text,
                          @Size(max = NetworkReview.SECTION_MAX) String pros,
                          @Size(max = NetworkReview.SECTION_MAX) String cons,
                          @Size(max = NetworkReview.SECTION_MAX) String advice,
                          Long version) {

        public Release(boolean publish, String text) {
            this(publish, text, null, null, null, null);
        }

        public Release(boolean publish, String text, String pros, String cons, String advice) {
            this(publish, text, pros, cons, advice, null);
        }

        @Override
        public String toString() {
            return "Release[publish=" + publish + "]";
        }
    }

    /** Draft text sent for defamation-safe, PII-free factual polish. */
    public record PolishRequest(
        @NotBlank @Size(max = NetworkReview.TEXT_MAX) String text,
        @Size(max = NetworkReview.SECTION_MAX) String pros,
        @Size(max = NetworkReview.SECTION_MAX) String cons,
        @Size(max = NetworkReview.SECTION_MAX) String advice) {

        @Override
        public String toString() {
            return "PolishRequest[len=" + (text == null ? 0 : text.length()) + "]";
        }
    }

    /** Factually polished draft + reasons detected by the review filter before rewriting. */
    public record PolishResponse(
        boolean aiGenerated,
        List<String> detectedReasons,
        String text,
        String pros,
        String cons,
        String advice) {

        public PolishResponse {
            detectedReasons = detectedReasons == null ? List.of() : List.copyOf(detectedReasons);
        }

        @Override
        public String toString() {
            return "PolishResponse[aiGenerated=" + aiGenerated + ", reasons=" + detectedReasons + "]";
        }
    }
}
