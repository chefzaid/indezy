package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferCommuteDto;
import dev.swirlit.indezy.dto.OfferDto;
import dev.swirlit.indezy.dto.OfferMatchDto;
import dev.swirlit.indezy.dto.OfferRegionDto;
import dev.swirlit.indezy.dto.OfferRelationDto;
import dev.swirlit.indezy.dto.OfferSearchRequest;
import dev.swirlit.indezy.dto.OfferSiteDto;
import dev.swirlit.indezy.dto.OfferStateDto;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferSiteStatus;
import dev.swirlit.indezy.model.enums.OfferDealBreaker;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.OfferSuspicion;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.JobOfferSpecifications;
import dev.swirlit.indezy.repository.JobOfferSpecifications.Origin;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.OfferMatch;
import dev.swirlit.indezy.repository.OfferSiteStatusRepository;
import dev.swirlit.indezy.util.FrenchGeography;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Result DTO assembly, state/copy/skill hydration, and facet helpers extracted from {@link OfferSearchService}.
 */
final class OfferSearchResultAssembler {

    private OfferSearchResultAssembler() {
    }

    record DtoInputs(OfferStateDto state, OfferSearchService.Related related, OfferMatch.Profile profile,
                     OfferRateBenchmarkService benchmarks, Instant now, boolean full) {
    }

    static List<OfferSiteDto> sites(OfferSiteStatusRepository statuses, Set<OfferSite> excluded, Map<OfferSite, Long> open) {
        Map<OfferSite, OfferSiteStatus> byStatus = statuses.findAll().stream()
            .collect(Collectors.toMap(OfferSiteStatus::getSite, Function.identity()));
        return Arrays.stream(OfferSite.values())
            .map(site -> {
                OfferSiteStatus status = byStatus.get(site);
                return new OfferSiteDto(site, site.getDisplayName(), site.getHomeUrl(), open.getOrDefault(site, 0L),
                    status == null ? null : status.getLastSuccessAt(), status != null && status.getConsecutiveFailures() > 0,
                    excluded.contains(site));
            })
            .toList();
    }

    static List<OfferRegionDto> regions() {
        return FrenchGeography.regions().stream()
            .map(region -> new OfferRegionDto(region.code(), region.name(), FrenchGeography.departmentsOf(region.code()).stream()
                .map(department -> new OfferRegionDto.Department(department.code(), department.name()))
                .toList()))
            .toList();
    }

    static JobOfferSpecifications.NoteMatches notesNaming(JobOfferStateRepository states, Long freelanceId, OfferSearchRequest request) {
        List<String> words = JobOfferSpecifications.searchWords(request.getQ());
        if (freelanceId == null || words.isEmpty()) {
            return JobOfferSpecifications.NoteMatches.NONE;
        }
        if (JobOfferSpecifications.narrowed(request)) {
            return null;
        }
        List<Object[]> allNoted = states.findAllNoted(freelanceId);
        Map<String, JobOfferSpecifications.Noted> byTerm = new HashMap<>();
        for (String word : words) {
            Set<Long> matchedOffers = new HashSet<>();
            Set<Long> matchedGroups = new HashSet<>();
            for (Object[] row : allNoted) {
                String noteKey = (String) row[2];
                if (noteKey != null && noteKey.contains(word)) {
                    matchedOffers.add((Long) row[0]);
                    if (row[1] != null) {
                        matchedGroups.add((Long) row[1]);
                    }
                }
            }
            byTerm.put(word, new JobOfferSpecifications.Noted(matchedOffers, matchedGroups));
        }
        return new JobOfferSpecifications.NoteMatches(byTerm);
    }

    static Map<Long, List<String>> skillsOf(JobOfferRepository offers, List<Long> ids) {
        Map<Long, List<String>> skills = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Object[] row : offers.findSkillsOf(ids)) {
                skills.computeIfAbsent((Long) row[0], id -> new ArrayList<>()).add((String) row[1]);
            }
        }
        return skills;
    }

    static OfferRelationDto relation(Map<String, OfferRelationDto> publishers, JobOffer offer, List<String> endClients) {
        String key = offer.getCompanyKey() != null ? offer.getCompanyKey() : JobOffer.companyKeyOf(offer.getCompany());
        OfferRelationDto known = key == null ? null : publishers.get(key);
        String endClient = OfferRelationService.guessEndClient(offer, endClients);
        if (endClient == null) {
            return known;
        }
        return (known == null ? new OfferRelationDto(false, null, null) : known).endClient(endClient);
    }

    static Map<Long, List<JobOffer>> copiesOf(JobOfferRepository offers, List<JobOffer> found) {
        Set<Long> groups = found.stream().map(JobOffer::getCopyGroup).filter(Objects::nonNull).collect(Collectors.toSet());
        if (groups.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<JobOffer>> members = offers.findByCopyGroupIn(groups).stream().collect(Collectors.groupingBy(JobOffer::getCopyGroup));
        Map<Long, List<JobOffer>> copies = new HashMap<>();
        for (JobOffer offer : found) {
            if (offer.getCopyGroup() != null) {
                copies.put(offer.getId(), members.getOrDefault(offer.getCopyGroup(), List.of()).stream()
                    .filter(member -> !member.getId().equals(offer.getId()))
                    .toList());
            }
        }
        return copies;
    }

    static Map<Long, OfferStateDto> statesOf(JobOfferStateRepository states, Long freelanceId,
                                             List<JobOffer> found, Map<Long, List<JobOffer>> copies) {
        if (freelanceId == null || found.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = new ArrayList<>(found.stream().map(JobOffer::getId).toList());
        copies.values().forEach(group -> group.forEach(copy -> ids.add(copy.getId())));
        Map<Long, OfferStateDto> byOffer = states.findStates(freelanceId, ids).stream()
            .collect(Collectors.toMap(OfferStateDto::offerId, Function.identity(), (a, b) -> a));
        Map<Long, OfferStateDto> merged = new HashMap<>();
        for (JobOffer offer : found) {
            List<OfferStateDto> group = new ArrayList<>();
            Stream.concat(Stream.of(offer), copies.getOrDefault(offer.getId(), List.of()).stream())
                .map(member -> byOffer.get(member.getId()))
                .filter(Objects::nonNull)
                .forEach(group::add);
            if (!group.isEmpty()) {
                merged.put(offer.getId(), OfferStateDto.merged(offer.getId(), group));
            }
        }
        return merged;
    }

    static OfferDto toDto(JobOffer offer, List<String> skills, DtoInputs in) {
        Origin origin = in.profile().origin();
        Double straightKm = origin == null || offer.getLatitude() == null || offer.getLongitude() == null ? null :
            OfferSearchService.distanceKm(origin.latitude(), origin.longitude(), offer.getLatitude(), offer.getLongitude());
        Integer distance = straightKm == null ? null : (int) Math.round(straightKm);
        OfferCommuteDto commute = straightKm == null || offer.getWorkMode() == WorkMode.REMOTE ? null :
            CommuteService.offerCommute(straightKm, offer.getDepartmentCode(), in.profile().homeIleDeFrance());
        OfferMatchDto match = OfferMatch.score(offer, skills, in.profile());
        OfferStateDto state = in.state();
        OfferSearchService.Related related = in.related();
        return new OfferDto(
            offer.getId(), offer.getSite(), offer.getSite().getDisplayName(), offer.getUrl(), offer.getTitle(),
            offer.getCompany(), OfferSearchService.excerpt(offer.getDescription()), in.full() ? offer.getDescription() : null,
            offer.getRateMin(), offer.getRateMax(), offer.getCity(), offer.getPostalCode(), offer.getDepartmentCode(),
            FrenchGeography.department(offer.getDepartmentCode()).map(FrenchGeography.Department::name).orElse(null),
            FrenchGeography.region(offer.getRegionCode()).map(FrenchGeography.Region::name).orElse(null),
            offer.getCountryCode(), distance, offer.getWorkMode(), offer.getRemoteDaysPerWeek(), offer.getDurationMonths(),
            offer.getStartDate(), offer.getStartAsap(), offer.getSeniority(), skills, offer.getPublishedAt(),
            offer.getDatePrecision(), offer.getExpiresAt(), offer.getExpiresAt() != null && !offer.getExpiresAt().isAfter(in.now()),
            state != null && state.saved(), state != null && state.hidden(), state != null && state.seen(),
            state == null ? null : state.importedProjectId(), related.alsoOn(), match,
            state == null ? null : state.note(), state == null ? null : state.application(), in.benchmarks().compare(offer, skills),
            OfferSuspicion.of(offer.getSuspicion()), related.spread(), related.history(), commute, related.relation(),
            OfferDealBreaker.of(offer, match),
            offer.getPricingKind() == null ? OfferPricingKind.REGIE : offer.getPricingKind(),
            offer.getBudgetMin(), offer.getBudgetMax(), offer.getBudgetCurrency(), related.verdict(), related.cluster());
    }
}
