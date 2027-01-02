package dev.swirlit.indezy.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.swirlit.indezy.model.OfferApplication;
import dev.swirlit.indezy.model.enums.OfferDatePrecision;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.OfferSuspicion;
import dev.swirlit.indezy.model.enums.Seniority;
import dev.swirlit.indezy.model.enums.WorkMode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * A job offer as the feed shows it, with what the caller's workspace did with it. The list carries an
 * excerpt; {@code description} is filled only when one offer is asked for.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OfferDto(
    Long id,
    OfferSite site,
    String siteName,
    String url,
    String title,
    String company,
    String excerpt,
    String description,
    Integer rateMin,
    Integer rateMax,
    String city,
    String postalCode,
    String departmentCode,
    String departmentName,
    String regionName,
    String countryCode,
    Integer distanceKm,
    WorkMode workMode,
    Integer remoteDaysPerWeek,
    Integer durationMonths,
    LocalDate startDate,
    Boolean startAsap,
    Seniority seniority,
    List<String> skills,
    Instant publishedAt,
    OfferDatePrecision datePrecision,
    Instant expiresAt,
    boolean expired,
    boolean saved,
    boolean hidden,
    boolean seen,
    Long importedProjectId,
    /** The same mission on other sites, one copy per site. */
    List<OfferCopyDto> alsoOn,
    /** How well the mission fits the profile; absent when the profile names no skills. */
    OfferMatchDto match,
    /** The workspace's private note on the mission. */
    String note,
    /** When and how the workspace applied to the mission. */
    OfferApplication application,
    /** The daily rate against the market; absent without a stated rate, a skill or ten comparable offers. */
    OfferRateMarketDto rateMarket,
    /** Why the offer looks like a fake or spam listing; absent when it does not. */
    List<OfferSuspicion> suspicion,
    /** The intermediaries publishing the mission and their rates; absent when one publishes it. */
    OfferPublisherSpreadDto publisherSpread,
    /** What changed on the offer and how often its mission came back; absent without either. */
    OfferHistoryDto history,
    /** The estimated trip from the profile's city; absent without both places or for a fully remote mission. */
    OfferCommuteDto commute,
    /** The workspace's relation to the publisher: worked with, or covered by a non-solicitation clause; absent otherwise. */
    OfferRelationDto relation,
    /** What can rule the offer out, read from it and its match without AI; empty when nothing does. */
    List<dev.swirlit.indezy.model.enums.OfferDealBreaker> dealBreakers,
    /** Daily-rate mission ({@code REGIE}) or fixed-price project brief ({@code FORFAIT}). */
    OfferPricingKind pricingKind,
    Integer budgetMin,
    Integer budgetMax,
    String budgetCurrency,
    /** Stored AI triage summary for this workspace (aggregated across copy-group siblings); null when not yet triaged. */
    VerdictSummary verdict,
    /** Cross-ESN duplicate-mission cluster summary & doublon warning; null when not part of a multi-intermediary cluster. */
    OfferClusterDtos.Summary clusterSummary) {

    public OfferDto {
        skills = skills == null ? List.of() : List.copyOf(skills);
        alsoOn = alsoOn == null ? List.of() : List.copyOf(alsoOn);
        suspicion = suspicion == null ? null : List.copyOf(suspicion);
        dealBreakers = dealBreakers == null ? List.of() : List.copyOf(dealBreakers);
    }

    /** Compact AI verdict badge shown on offer feed cards. */
    public record VerdictSummary(boolean goodFit, String verdict, boolean stale) {
    }

    @Override
    public String toString() {
        return "OfferDto[id=" + id + ", site=" + site + "]";
    }
}
