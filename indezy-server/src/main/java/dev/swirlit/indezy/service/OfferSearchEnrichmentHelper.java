package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferCopyDto;
import dev.swirlit.indezy.dto.OfferDto;
import dev.swirlit.indezy.dto.OfferHistoryDto;
import dev.swirlit.indezy.dto.OfferPublisherSpreadDto;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferVerdict;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.repository.OfferMatch;
import dev.swirlit.indezy.repository.OfferVerdictRepository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Package-private enrichment helpers for offer copy groups, publisher spread, AI verdicts, excerpts, and distance math. */
final class OfferSearchEnrichmentHelper {

    private static final double EARTH_RADIUS_KM = 6371.0;

    private OfferSearchEnrichmentHelper() {
    }

    static OfferSearchService.Related alsoOn(JobOffer offer, List<JobOffer> copies, Set<OfferSite> excluded, Instant now) {
        Map<OfferSite, JobOffer> bySite = new EnumMap<>(OfferSite.class);
        List<JobOffer> open = copies.stream().filter(copy -> copy.getExpiresAt() == null || copy.getExpiresAt().isAfter(now)).toList();
        open.stream()
            .filter(copy -> copy.getSite() != offer.getSite() && !excluded.contains(copy.getSite()))
            .sorted(Comparator.comparing(JobOffer::getPublishedAt))
            .forEach(copy -> bySite.putIfAbsent(copy.getSite(), copy));
        List<OfferCopyDto> alsoOn = bySite.values().stream()
            .sorted(Comparator.comparing(copy -> copy.getSite().getDisplayName()))
            .map(copy -> new OfferCopyDto(copy.getId(), copy.getSite(), copy.getSite().getDisplayName(), copy.getUrl()))
            .toList();
        return new OfferSearchService.Related(alsoOn, spread(offer, open), null, null, null, null);
    }

    static OfferPublisherSpreadDto spread(JobOffer offer, List<JobOffer> copies) {
        Map<String, Integer> bestRates = new HashMap<>();
        Set<String> publishers = new HashSet<>();
        Stream.concat(Stream.of(offer), copies.stream()).filter(item -> item.getCompanyKey() != null).forEach(item -> {
            publishers.add(item.getCompanyKey());
            Integer rate = OfferMatch.bestRate(item.getRateMin(), item.getRateMax());
            if (rate != null) {
                bestRates.merge(item.getCompanyKey(), rate, Math::max);
            }
        });
        if (publishers.size() < 2) {
            return null;
        }
        return new OfferPublisherSpreadDto(publishers.size(), bestRates.values().stream().min(Integer::compare).orElse(null),
            bestRates.values().stream().max(Integer::compare).orElse(null));
    }

    static Map<Long, OfferDto.VerdictSummary> verdictsOf(OfferVerdictRepository repo, Long freelanceId, List<JobOffer> found,
                                                         Map<Long, List<JobOffer>> copies, Map<Long, OfferHistoryDto> histories) {
        if (repo == null || freelanceId == null || found.isEmpty()) {
            return Map.of();
        }
        Set<Long> allIds = new HashSet<>();
        for (JobOffer offer : found) {
            allIds.add(offer.getId());
            copies.getOrDefault(offer.getId(), List.of()).forEach(copy -> allIds.add(copy.getId()));
        }
        Map<Long, OfferVerdict> byOffer = repo.findByFreelanceIdAndOfferIdIn(freelanceId, allIds).stream()
            .collect(Collectors.toMap(OfferVerdict::getOfferId, Function.identity(), (first, second) -> first));
        if (byOffer.isEmpty()) {
            return Map.of();
        }
        Map<Long, OfferDto.VerdictSummary> result = new HashMap<>();
        for (JobOffer offer : found) {
            OfferVerdict chosen = Stream.concat(Stream.of(offer), copies.getOrDefault(offer.getId(), List.of()).stream())
                .map(member -> byOffer.get(member.getId()))
                .filter(Objects::nonNull)
                .max(Comparator.comparing((OfferVerdict v) -> v.getUpdatedAt() != null ? v.getUpdatedAt() : v.getCreatedAt(),
                    Comparator.nullsFirst(Comparator.naturalOrder()))
                    .thenComparing(v -> Objects.equals(v.getOfferId(), offer.getId())))
                .orElse(null);
            if (chosen != null) {
                OfferHistoryDto hist = histories.get(offer.getId());
                Instant latestChange = hist != null && hist.changes() != null ?
                    hist.changes().getFirst().changedAt() : null;
                LocalDateTime stamp = chosen.getUpdatedAt() != null ? chosen.getUpdatedAt() : chosen.getCreatedAt();
                boolean stale = latestChange != null && stamp != null &&
                    latestChange.isAfter(stamp.atZone(ZoneId.systemDefault()).toInstant());
                result.put(offer.getId(), new OfferDto.VerdictSummary(chosen.isGoodFit(), chosen.getVerdict(), stale));
            }
        }
        return result;
    }

    static String excerpt(String description, int maxLength) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String line = description.replaceAll("\\s+", " ").strip();
        if (line.length() <= maxLength) {
            return line;
        }
        int cut = line.lastIndexOf(' ', maxLength);
        return line.substring(0, cut > maxLength / 2 ? cut : maxLength).strip() + "…";
    }

    static double distanceKm(double latitude1, double longitude1, double latitude2, double longitude2) {
        double dLatitude = Math.toRadians(latitude2 - latitude1);
        double dLongitude = Math.toRadians(longitude2 - longitude1);
        double a = Math.sin(dLatitude / 2) * Math.sin(dLatitude / 2) +
            Math.cos(Math.toRadians(latitude1)) * Math.cos(Math.toRadians(latitude2)) * Math.sin(dLongitude / 2) * Math.sin(dLongitude / 2);
        return 2 * EARTH_RADIUS_KM * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
