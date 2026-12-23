package dev.swirlit.indezy.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** DTOs for the ESN Duplicate-Offer & Margin Radar. */
public final class OfferClusterDtos {

    private OfferClusterDtos() {
    }

    /** Compact cluster badge attached to {@link OfferDto} in the feed and on offer pages. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Summary(
        int offerCount,
        int publisherCount,
        Integer minDailyRate,
        Integer maxDailyRate,
        String alreadyInPipelineCompany,
        Long alreadyInPipelineOfferId,
        Long alreadyInPipelineProjectId
    ) {
    }

    /** One intermediary's listing inside a cross-ESN mission cluster. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Sibling(
        Long id,
        String title,
        String company,
        OfferSite site,
        String siteName,
        String url,
        Integer rateMin,
        Integer rateMax,
        Integer budgetMin,
        Integer budgetMax,
        WorkMode workMode,
        Integer remoteDaysPerWeek,
        String city,
        Instant publishedAt,
        boolean current,
        Long importedProjectId,
        LocalDate appliedOn,
        Integer scorecardOfferRate,
        Integer scorecardMargin,
        Integer scorecardAnswerDays
    ) {
    }

    /** Full comparison view returned by {@code GET /api/offers/{id}/cluster}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Detail(
        String clusterKey,
        int offerCount,
        int publisherCount,
        Integer minDailyRate,
        Integer maxDailyRate,
        Integer rateSpread,
        String alreadyInPipelineCompany,
        Long alreadyInPipelineOfferId,
        Long alreadyInPipelineProjectId,
        List<Sibling> siblings
    ) {
        public Detail {
            siblings = siblings == null ? List.of() : List.copyOf(siblings);
        }
    }
}
