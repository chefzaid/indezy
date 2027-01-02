package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.service.EsnScorecardService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

/** Payloads for the 360° Company & ESN Reputation Hub (/network/companies). */
public final class CompanyReputationDtos {

    private CompanyReputationDtos() {
    }

    /** Compact company reputation card for directory search, leaderboards, and offer/project badges. */
    public record CompanySummary(
        String companyKey,
        String companyName,
        String siren,
        NetworkReviewKind kind,
        int reviewCount,
        int missionCount,
        int interviewCount,
        Double missionOverall,
        Double paymentAverage,
        Double rateAverage,
        Double interviewOverall,
        Double wouldWorkAgainPercent,
        int verifiedBillingCount,
        Integer paymentDays,
        Integer marginLow,
        Integer marginHigh,
        Integer offerRate,
        int negativeSignalCount,
        List<ReviewProcessTag> topRedFlags,
        boolean inMyCrm,
        Long myClientId) {

        public CompanySummary {
            topRedFlags = topRedFlags == null ? List.of() : List.copyOf(topRedFlags);
        }

        @Override
        public String toString() {
            return "CompanySummary[companyKey=" + companyKey + ", reviewCount=" + reviewCount + "]";
        }
    }

    /** Full 360° reputation profile for /network/companies/:companyKey (strictly dual-lens). */
    public record CompanyProfile(
        CompanySummary summary,
        NetworkReviewDtos.MissionAverages missionAverages,
        NetworkReviewDtos.InterviewAverages interviewAverages,
        NetworkReviewDtos.TrendSummary trend,
        List<NetworkReviewDtos.BracketCount> tjmBrackets,
        List<NetworkReviewDtos.Review> reviews,
        EsnScorecardService.Figures esnScorecard,
        ExternalBenchmarksDtos.OpenDataProfile openData,
        List<ExternalBenchmarksDtos.ExternalLink> externalLinks) {

        public CompanyProfile {
            tjmBrackets = tjmBrackets == null ? List.of() : List.copyOf(tjmBrackets);
            reviews = reviews == null ? List.of() : List.copyOf(reviews);
            externalLinks = externalLinks == null ? List.of() : List.copyOf(externalLinks);
        }
    }

    /** Community Leaderboards & Red-Flag Radar (respecting ADR 0016 k-anonymity thresholds). */
    public record Leaderboards(
        List<CompanySummary> fastestPaying,
        List<CompanySummary> topRatedClients,
        List<CompanySummary> mostTransparentEsns,
        List<CompanySummary> redFlagWatchlist) {

        public Leaderboards {
            fastestPaying = fastestPaying == null ? List.of() : List.copyOf(fastestPaying);
            topRatedClients = topRatedClients == null ? List.of() : List.copyOf(topRatedClients);
            mostTransparentEsns = mostTransparentEsns == null ? List.of() : List.copyOf(mostTransparentEsns);
            redFlagWatchlist = redFlagWatchlist == null ? List.of() : List.copyOf(redFlagWatchlist);
        }
    }

    /** Request to add a company from the Reputation Hub into the user's private CRM. */
    public record AddToCrmRequest(
        @NotBlank @Size(max = 255) String companyName,
        @Size(max = 9) String siren,
        NetworkReviewKind kind,
        @Size(max = 120) String city,
        @Size(max = 255) String address) {
        @Override
        public String toString() {
            return "AddToCrmRequest[kind=" + kind + "]";
        }
    }

    /** Result of adding (or locating an existing) company in the user's private CRM. */
    public record AddToCrmResponse(Long clientId, String companyName, boolean created) {
        @Override
        public String toString() {
            return "AddToCrmResponse[clientId=" + clientId + ", created=" + created + "]";
        }
    }

    /** AI (or deterministic fallback) consensus brief over >= 3 Indezy reviews of a company. */
    public record ReputationBrief(
        boolean eligible,
        boolean aiGenerated,
        int reviewCount,
        List<String> strengths,
        List<String> watchOuts,
        String cdiVsFreelanceTakeaway,
        List<String> interviewQuestions) {

        public ReputationBrief {
            strengths = strengths == null ? List.of() : List.copyOf(strengths);
            watchOuts = watchOuts == null ? List.of() : List.copyOf(watchOuts);
            interviewQuestions = interviewQuestions == null ? List.of() : List.copyOf(interviewQuestions);
        }
    }

    /** Request to add a company/ESN to the member's watchlist. */
    public record WatchRequest(
        @NotBlank @Size(max = 160) String companyKey,
        @NotBlank @Size(max = 255) String companyName,
        @Size(max = 9) String siren,
        NetworkReviewKind kind) {
        @Override
        public String toString() {
            return "WatchRequest[companyKey=" + companyKey + ", kind=" + kind + "]";
        }
    }

    /** A watched company enriched with live reputation signals. */
    public record WatchedCompany(
        String companyKey,
        String companyName,
        String siren,
        NetworkReviewKind kind,
        LocalDateTime watchedAt,
        CompanySummary summary) {
        @Override
        public String toString() {
            return "WatchedCompany[companyKey=" + companyKey + ", kind=" + kind + "]";
        }
    }
}
