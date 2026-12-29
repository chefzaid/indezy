package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.OfferCommuteDto;
import dev.swirlit.indezy.dto.OfferCopyDto;
import dev.swirlit.indezy.dto.OfferDto;
import dev.swirlit.indezy.dto.OfferMatchDto;
import dev.swirlit.indezy.dto.OfferHistoryDto;
import dev.swirlit.indezy.dto.OfferFacetDto;
import dev.swirlit.indezy.dto.OfferPageDto;
import dev.swirlit.indezy.dto.OfferPublisherSpreadDto;
import dev.swirlit.indezy.dto.OfferRelationDto;
import dev.swirlit.indezy.dto.OfferRegionDto;
import dev.swirlit.indezy.dto.OfferSearchRequest;
import dev.swirlit.indezy.dto.OfferSiteDto;
import dev.swirlit.indezy.dto.OfferStateDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferSiteStatus;
import dev.swirlit.indezy.model.OfferVerdict;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.OfferSuspicion;
import dev.swirlit.indezy.model.enums.TravelMode;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.JobOfferSpecifications;
import dev.swirlit.indezy.repository.JobOfferSpecifications.Origin;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.OfferMatch;
import dev.swirlit.indezy.repository.OfferSiteExclusionRepository;
import dev.swirlit.indezy.repository.OfferSiteStatusRepository;
import dev.swirlit.indezy.repository.OfferVerdictRepository;
import dev.swirlit.indezy.scraping.GeoLocator;
import dev.swirlit.indezy.util.ExpiringValue;
import dev.swirlit.indezy.util.FrenchGeography;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Reads the offer feed. Deliberately without a transaction of its own: locating the profile's city may
 * write to the geocoding cache, and every read below is a single repository query (no lazy loading).
 */
@Service
@RequiredArgsConstructor
public class OfferSearchService {

    static final int EXCERPT_LENGTH = 280;
    private static final int TOP_SKILLS = 20;
    /** How long the open offers per site and per skill are kept in memory: every feed asks them, and they move slowly. */
    static final Duration FACETS_KEEP_FOR = Duration.ofMinutes(1);
    private static final double EARTH_RADIUS_KM = 6371.0;
    /** Where "today" is read, against the profile's availability date. */
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    /** How much longer than the longest commute a reachable offer may take. */
    static final double REACHABLE_COMMUTE_FACTOR = 1.5;

    private final JobOfferRepository offers;
    private final JobOfferStateRepository states;
    private final OfferSiteStatusRepository statuses;
    private final FreelanceRepository freelances;
    private final GeoLocator geoLocator;
    private final OfferSiteExclusionRepository exclusions;
    private final OfferRateBenchmarkService benchmarks;
    private final OfferHistoryService history;
    private final Clock clock;
    /** Records the profile's terms in the offers; none until Spring sets it (unit tests build the service by hand). */
    private OfferMentionIndexer mentions;
    private OfferRelationService relations;
    private OfferVerdictRepository verdicts;
    private OfferClusteringService clustering;

    @Autowired(required = false)
    void setVerdicts(OfferVerdictRepository verdictRepository) {
        this.verdicts = verdictRepository;
    }

    @Autowired(required = false)
    void setClustering(OfferClusteringService clusteringService) {
        this.clustering = clusteringService;
    }
    private final ExpiringValue<Map<OfferSite, Long>> openBySite = new ExpiringValue<>(FACETS_KEEP_FOR, this::countOpenBySite);
    private final Map<OfferPricingKind, ExpiringValue<Map<OfferSite, Long>>> openBySiteAndKind = initOpenBySiteAndKind();
    private final ExpiringValue<List<SkillCount>> openSkills = new ExpiringValue<>(FACETS_KEEP_FOR, this::countOpenSkills);

    private Map<OfferPricingKind, ExpiringValue<Map<OfferSite, Long>>> initOpenBySiteAndKind() {
        Map<OfferPricingKind, ExpiringValue<Map<OfferSite, Long>>> map = new EnumMap<>(OfferPricingKind.class);
        for (OfferPricingKind kind : OfferPricingKind.values()) {
            map.put(kind, new ExpiringValue<>(FACETS_KEEP_FOR, () -> countOpenBySite(kind)));
        }
        return map;
    }

    /** A skill of the open offers (spellings that differ only by case count as one), in lower case to match a prefix. */
    private record SkillCount(String skill, String lowerCase, long offers) {
    }

    /** One page of offers matching the request, for {@code freelanceId}'s workspace (or none). */
    public OfferPageDto search(Long freelanceId, OfferSearchRequest request) {
        return search(freelanceId, request, null, PageRequest.of(request.getPage(), request.getSize()));
    }

    /**
     * The first {@code size} offers of a search, in its order, that Indezy found after {@code since} and up to
     * {@code until}: a saved search's email.
     */
    public OfferPageDto foundBetween(Long freelanceId, OfferSearchRequest request, Instant since, Instant until, int size) {
        Specification<JobOffer> found = (root, query, cb) ->
            cb.and(cb.greaterThan(root.get("firstSeenAt"), since), cb.lessThanOrEqualTo(root.get("firstSeenAt"), until));
        return search(freelanceId, request, found, PageRequest.of(0, size));
    }

    private OfferPageDto search(Long freelanceId, OfferSearchRequest request, Specification<JobOffer> within, PageRequest pageRequest) {
        Instant now = clock.instant();
        OfferMatch.Profile profile = profileFor(freelanceId, request);
        Specification<JobOffer> matching = JobOfferSpecifications.matching(request, freelanceId, profile, now, notesNaming(freelanceId, request));
        // Another page or sort of the same filters: the caller already knows their total (about 100 ms of counting).
        Page<JobOffer> page = within == null && request.getTotal() != null ? offers.findPage(matching, pageRequest, request.getTotal()) :
            offers.findAll(within == null ? matching : matching.and(within), pageRequest);
        List<Long> ids = page.getContent().stream().map(JobOffer::getId).toList();
        Map<Long, List<String>> skills = skillsOf(ids);
        Map<Long, List<JobOffer>> copies = copiesOf(page.getContent());
        Map<Long, OfferStateDto> stateByOffer = statesOf(freelanceId, page.getContent(), copies);
        Set<OfferSite> excluded = excludedSites(freelanceId);
        Map<Long, OfferHistoryDto> histories = history.of(page.getContent(), copies, now);
        Map<Long, OfferDto.VerdictSummary> verdictSummaries = verdictsOf(freelanceId, page.getContent(), copies, histories);
        Map<Long, dev.swirlit.indezy.dto.OfferClusterDtos.Summary> clusterSummaries = clustering == null ? Map.of() :
            clustering.summariesFor(freelanceId, page.getContent());
        Map<String, OfferRelationDto> publishers = relationsOf(freelanceId);
        List<String> endClients = endClientsOf(freelanceId);
        List<OfferDto> content = page.getContent().stream()
            .map(offer -> toDto(offer, skills.get(offer.getId()), stateByOffer.get(offer.getId()),
                alsoOn(offer, copies.getOrDefault(offer.getId(), List.of()), excluded, now).with(histories.get(offer.getId()))
                    .relating(relation(publishers, offer, endClients)).verdict(verdictSummaries.get(offer.getId()))
                    .cluster(clusterSummaries.get(offer.getId())), profile, now, false))
            .toList();
        return new OfferPageDto(content, page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            profile.origin() != null, profile.canMatch());
    }

    /** One offer with its full description. */
    public OfferDto get(Long freelanceId, Long id) {
        JobOffer offer = offers.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.OFFER_NOT_FOUND, id)));
        OfferMatch.Profile profile = freelanceId == null ? OfferMatch.Profile.NONE : profile(freelanceId);
        Map<Long, List<JobOffer>> copies = copiesOf(List.of(offer));
        Instant now = clock.instant();
        Map<Long, OfferHistoryDto> histories = history.of(List.of(offer), copies, now);
        Map<Long, OfferDto.VerdictSummary> verdictSummaries = verdictsOf(freelanceId, List.of(offer), copies, histories);
        Map<Long, dev.swirlit.indezy.dto.OfferClusterDtos.Summary> clusterSummaries = clustering == null ? Map.of() :
            clustering.summariesFor(freelanceId, List.of(offer));
        return toDto(offer, skillsOf(List.of(id)).get(id), statesOf(freelanceId, List.of(offer), copies).get(id),
            alsoOn(offer, copies.getOrDefault(id, List.of()), excludedSites(freelanceId), now).with(histories.get(id))
                .relating(relation(relationsOf(freelanceId), offer, endClientsOf(freelanceId)))
                .verdict(verdictSummaries.get(id)).cluster(clusterSummaries.get(id)),
            profile, now, true);
    }

    /** Every job board of the feed, with its open offers, collection health and whether the workspace (if any) keeps it. */
    public List<OfferSiteDto> sites(Long freelanceId) {
        return sites(freelanceId, null);
    }

    /** Same as {@link #sites(Long)}, scoped to {@code pricingKind} (REGIE or FORFAIT) when supplied. */
    public List<OfferSiteDto> sites(Long freelanceId, OfferPricingKind pricingKind) {
        Set<OfferSite> excluded = excludedSites(freelanceId);
        Map<OfferSite, OfferSiteStatus> byStatus = statuses.findAll().stream()
            .collect(Collectors.toMap(OfferSiteStatus::getSite, Function.identity()));
        Map<OfferSite, Long> open = pricingKind == null ? openBySite.get(clock.instant()) :
            openBySiteAndKind.get(pricingKind).get(clock.instant());
        return Arrays.stream(OfferSite.values())
            .map(site -> {
                OfferSiteStatus status = byStatus.get(site);
                return new OfferSiteDto(site, site.getDisplayName(), site.getHomeUrl(), open.getOrDefault(site, 0L),
                    status == null ? null : status.getLastSuccessAt(), status != null && status.getConsecutiveFailures() > 0,
                    excluded.contains(site));
            })
            .toList();
    }

    /** The open offers' most frequent skills starting with {@code prefix}, case aside. */
    public List<OfferFacetDto> skills(String prefix) {
        String start = prefix == null ? "" : prefix.strip().toLowerCase(Locale.ROOT);
        return openSkills.get(clock.instant()).stream()
            .filter(skill -> skill.lowerCase().startsWith(start))
            .limit(TOP_SKILLS)
            .map(skill -> new OfferFacetDto(skill.skill(), skill.offers()))
            .toList();
    }

    private Map<OfferSite, Long> countOpenBySite() {
        Map<OfferSite, Long> open = new EnumMap<>(OfferSite.class);
        for (Object[] row : offers.countOpenBySite(clock.instant())) {
            open.put((OfferSite) row[0], (Long) row[1]);
        }
        return open;
    }

    private Map<OfferSite, Long> countOpenBySite(OfferPricingKind pricingKind) {
        Map<OfferSite, Long> open = new EnumMap<>(OfferSite.class);
        for (Object[] row : offers.countOpenBySiteAndPricingKind(clock.instant(), pricingKind)) {
            open.put((OfferSite) row[0], (Long) row[1]);
        }
        return open;
    }

    /** Every skill of the open offers, the most frequent first, then alphabetically. */
    private List<SkillCount> countOpenSkills() {
        return offers.countOpenSkills(clock.instant()).stream()
            .map(row -> new SkillCount((String) row[0], ((String) row[0]).toLowerCase(Locale.ROOT), (Long) row[1]))
            .sorted(Comparator.comparingLong(SkillCount::offers).reversed().thenComparing(SkillCount::lowerCase))
            .toList();
    }

    /** French regions with their departments, for the location filter. */
    public List<OfferRegionDto> regions() {
        return FrenchGeography.regions().stream()
            .map(region -> new OfferRegionDto(region.code(), region.name(), FrenchGeography.departmentsOf(region.code()).stream()
                .map(department -> new OfferRegionDto.Department(department.code(), department.name()))
                .toList()))
            .toList();
    }

    /** The profile a search runs with (none without a workspace); a distance filter needs its city. */
    public OfferMatch.Profile profileFor(Long freelanceId, OfferSearchRequest request) {
        OfferMatch.Profile profile = freelanceId == null ? OfferMatch.Profile.NONE : profile(freelanceId);
        if (request.getRadiusKm() != null && profile.origin() == null) {
            throw new IllegalArgumentException(ErrorMessages.OFFER_DISTANCE_NEEDS_CITY);
        }
        return profile;
    }

    /**
     * The workspace's offers whose note names each word of the search, read before it so the search's text index still
     * narrows (see {@link JobOfferSpecifications.NoteMatches}); none to read without a workspace or a word, and none
     * read with other filters, the notes then being asked of each offer ({@code null}).
     */
    public JobOfferSpecifications.NoteMatches notesNaming(Long freelanceId, OfferSearchRequest request) {
        List<String> words = JobOfferSpecifications.searchWords(request.getQ());
        if (freelanceId == null || words.isEmpty()) {
            return JobOfferSpecifications.NoteMatches.NONE;
        }
        if (JobOfferSpecifications.narrowed(request)) {
            return null;
        }
        Map<String, JobOfferSpecifications.Noted> byTerm = new java.util.HashMap<>();
        for (String word : words) {
            List<Object[]> rows = states.findNoted(freelanceId, "%" + JobOfferSpecifications.escapeLike(word) + "%");
            byTerm.put(word, new JobOfferSpecifications.Noted(rows.stream().map(row -> (Long) row[0]).collect(java.util.stream.Collectors.toSet()),
                rows.stream().map(row -> (Long) row[1]).filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet())));
        }
        return new JobOfferSpecifications.NoteMatches(byTerm);
    }

    /** What the workspace's offers are measured against: the profile's skills, target daily rate, city and availability. */
    public OfferMatch.Profile profile(Long freelanceId) {
        List<Object[]> rows = freelances.findMatchProfileData(freelanceId);
        Optional<GeoLocator.Place> home;
        Integer targetDailyRate;
        LocalDate availability;
        Integer maxDrive;
        Integer maxTransit;
        OfferMatch.Weights weights;
        if (rows != null && !rows.isEmpty()) {
            Object[] row = rows.getFirst();
            String city = (String) row[0];
            home = city == null || city.isBlank() ? Optional.empty() : geoLocator.cachedCity(city);
            targetDailyRate = (Integer) row[1];
            availability = (LocalDate) row[2];
            maxDrive = (Integer) row[3];
            maxTransit = (Integer) row[4];
            weights = OfferMatch.Weights.of((Integer) row[5], (Integer) row[6], (Integer) row[7], (Integer) row[8]);
        } else {
            home = home(freelanceId);
            targetDailyRate = freelances.findTargetDailyRate(freelanceId).orElse(null);
            availability = freelances.findAvailabilityDate(freelanceId).orElse(null);
            maxDrive = freelances.findMaxDriveMinutes(freelanceId).orElse(null);
            maxTransit = freelances.findMaxTransitMinutes(freelanceId).orElse(null);
            weights = freelances.findMatchWeights(freelanceId).stream().findFirst()
                .map(row -> OfferMatch.Weights.of((Integer) row[0], (Integer) row[1], (Integer) row[2], (Integer) row[3]))
                .orElse(OfferMatch.Weights.USUAL);
        }
        boolean homeIdf = home.map(CommuteService::ileDeFrance).orElse(false);
        OfferMatch.Profile profile = new OfferMatch.Profile(freelances.findProfileSkills(freelanceId),
            targetDailyRate, home.map(OfferSearchService::origin).orElse(null),
            availability, LocalDate.now(clock.withZone(PARIS)))
            .inIleDeFrance(homeIdf);
        if (maxDrive != null || maxTransit != null) {
            profile = profile.reaching(reach(maxDrive, maxTransit, 1, homeIdf),
                reach(maxDrive, maxTransit, REACHABLE_COMMUTE_FACTOR, homeIdf));
        }
        profile = profile.weighing(weights);
        return profile.canMatch() && mentions != null ? profile.recording(mentions.indexed(profile.terms())) : profile;
    }

    /** Scores a pipeline opportunity against the workspace profile using the same 4-axis weighted scoring as feed offers. */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public dev.swirlit.indezy.dto.OfferMatchDto matchProject(Long freelanceId, dev.swirlit.indezy.model.Project project) {
        if (freelanceId == null || project == null) {
            return null;
        }
        OfferMatch.Profile profile = profile(freelanceId);
        if (!profile.canMatch()) {
            return null;
        }
        String place = project.getPlace();
        GeoLocator.Place located = place == null || place.isBlank() ? null : geoLocator.cachedCity(place).orElse(null);
        return OfferMatch.score(project,
            located == null ? null : located.latitude(),
            located == null ? null : located.longitude(),
            profile);
    }

    private static double reach(Integer drive, Integer transit, double factor, boolean ileDeFrance) {
        double byCar = drive == null ? 0 : CommuteService.reachKm((int) Math.round(drive * factor), TravelMode.DRIVING, ileDeFrance);
        double byTransit = transit == null ? 0 :
            CommuteService.reachKm((int) Math.round(transit * factor), TravelMode.TRANSIT, ileDeFrance);
        return Math.max(byCar, byTransit);
    }

    @Autowired
    void setMentions(OfferMentionIndexer mentions) {
        this.mentions = mentions;
    }

    @Autowired
    void setRelations(OfferRelationService relations) {
        this.relations = relations;
    }

    /** Where distances are measured from: the profile's city, or the workspace's. */
    Optional<Origin> origin(Long freelanceId) {
        return home(freelanceId).map(OfferSearchService::origin);
    }

    private static Origin origin(GeoLocator.Place place) {
        return new Origin(place.latitude(), place.longitude());
    }

    /**
     * The place of the profile's city, or of the workspace's, as already located: a page measuring distances waits on no
     * geocoding, nor on its timeouts when the service is down; a city never located is located in the background.
     */
    Optional<GeoLocator.Place> home(Long freelanceId) {
        return freelances.findProfileCity(freelanceId)
            .filter(city -> !city.isBlank())
            .or(() -> freelances.findById(freelanceId).map(Freelance::getCity).filter(city -> !city.isBlank()))
            .flatMap(geoLocator::cachedCity);
    }

    private Set<OfferSite> excludedSites(Long freelanceId) {
        return freelanceId == null ? Set.of() : Set.copyOf(exclusions.findSitesByFreelanceId(freelanceId));
    }

    private Map<Long, List<String>> skillsOf(List<Long> ids) {
        Map<Long, List<String>> skills = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Object[] row : offers.findSkillsOf(ids)) {
                skills.computeIfAbsent((Long) row[0], id -> new ArrayList<>()).add((String) row[1]);
            }
        }
        return skills;
    }

    /** The workspace's relations to the feed's publishers; none without a workspace. */
    private Map<String, OfferRelationDto> relationsOf(Long freelanceId) {
        return freelanceId == null || relations == null ? Map.of() : relations.of(freelanceId, LocalDate.now(clock.withZone(PARIS)));
    }

    /** The workspace's end clients, to guess the one behind an offer; none without a workspace. */
    private List<String> endClientsOf(Long freelanceId) {
        return freelanceId == null || relations == null ? List.of() : relations.endClients(freelanceId);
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

    /** The other offers of each offer's copy group, keyed by the offer. */
    private Map<Long, List<JobOffer>> copiesOf(List<JobOffer> found) {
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

    /**
     * What an offer shows beside itself: the open copies of its mission on other sites (one per site), how its
     * intermediaries' rates spread, and its history.
     */
    record Related(List<OfferCopyDto> alsoOn, OfferPublisherSpreadDto spread, OfferHistoryDto history, OfferRelationDto relation,
                   OfferDto.VerdictSummary verdict, dev.swirlit.indezy.dto.OfferClusterDtos.Summary cluster) {

        Related with(OfferHistoryDto offerHistory) {
            return new Related(alsoOn, spread, offerHistory, relation, verdict, cluster);
        }

        Related relating(OfferRelationDto publisherRelation) {
            return new Related(alsoOn, spread, history, publisherRelation, verdict, cluster);
        }

        Related verdict(OfferDto.VerdictSummary summary) {
            return new Related(alsoOn, spread, history, relation, summary, cluster);
        }

        Related cluster(dev.swirlit.indezy.dto.OfferClusterDtos.Summary summary) {
            return new Related(alsoOn, spread, history, relation, verdict, summary);
        }
    }

    static Related alsoOn(JobOffer offer, List<JobOffer> copies, Set<OfferSite> excluded, Instant now) {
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
        return new Related(alsoOn, spread(offer, open), null, null, null, null);
    }

    /** The intermediaries publishing the offer's mission (it and its open copies), when more than one does. */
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

    /** The workspace's state of each offer, merged with its copies' (see {@link OfferStateDto#merged}). */
    private Map<Long, OfferStateDto> statesOf(Long freelanceId, List<JobOffer> found, Map<Long, List<JobOffer>> copies) {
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

    /** Stored AI verdicts for each offer (aggregated across copy-group siblings), flagging stale verdicts after offer changes. */
    private Map<Long, OfferDto.VerdictSummary> verdictsOf(Long freelanceId, List<JobOffer> found, Map<Long, List<JobOffer>> copies,
                                                          Map<Long, OfferHistoryDto> histories) {
        OfferVerdictRepository repo = this.verdicts;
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
                java.time.LocalDateTime stamp = chosen.getUpdatedAt() != null ? chosen.getUpdatedAt() : chosen.getCreatedAt();
                boolean stale = latestChange != null && stamp != null &&
                    latestChange.isAfter(stamp.atZone(clock.getZone()).toInstant());
                result.put(offer.getId(), new OfferDto.VerdictSummary(chosen.isGoodFit(), chosen.getVerdict(), stale));
            }
        }
        return result;
    }

    private OfferDto toDto(JobOffer offer, List<String> skills, OfferStateDto state, Related related, OfferMatch.Profile profile,
                           Instant now, boolean full) {
        Origin origin = profile.origin();
        Double straightKm = origin == null || offer.getLatitude() == null || offer.getLongitude() == null ? null :
            distanceKm(origin.latitude(), origin.longitude(), offer.getLatitude(), offer.getLongitude());
        Integer distance = straightKm == null ? null : (int) Math.round(straightKm);
        OfferCommuteDto commute = straightKm == null || offer.getWorkMode() == WorkMode.REMOTE ? null :
            CommuteService.offerCommute(straightKm, offer.getDepartmentCode(), profile.homeIleDeFrance());
        OfferMatchDto match = OfferMatch.score(offer, skills, profile);
        return new OfferDto(
            offer.getId(), offer.getSite(), offer.getSite().getDisplayName(), offer.getUrl(), offer.getTitle(),
            offer.getCompany(), excerpt(offer.getDescription()), full ? offer.getDescription() : null,
            offer.getRateMin(), offer.getRateMax(), offer.getCity(), offer.getPostalCode(), offer.getDepartmentCode(),
            FrenchGeography.department(offer.getDepartmentCode()).map(FrenchGeography.Department::name).orElse(null),
            FrenchGeography.region(offer.getRegionCode()).map(FrenchGeography.Region::name).orElse(null),
            offer.getCountryCode(), distance, offer.getWorkMode(), offer.getRemoteDaysPerWeek(), offer.getDurationMonths(),
            offer.getStartDate(), offer.getStartAsap(), offer.getSeniority(), skills, offer.getPublishedAt(),
            offer.getDatePrecision(), offer.getExpiresAt(), offer.getExpiresAt() != null && !offer.getExpiresAt().isAfter(now),
            state != null && state.saved(), state != null && state.hidden(), state != null && state.seen(),
            state == null ? null : state.importedProjectId(), related.alsoOn(), match,
            state == null ? null : state.note(), state == null ? null : state.application(), benchmarks.compare(offer, skills),
            OfferSuspicion.of(offer.getSuspicion()), related.spread(), related.history(), commute, related.relation(),
            dev.swirlit.indezy.model.enums.OfferDealBreaker.of(offer, match),
            offer.getPricingKind() == null ? dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE : offer.getPricingKind(),
            offer.getBudgetMin(), offer.getBudgetMax(), offer.getBudgetCurrency(), related.verdict(), related.cluster());
    }

    /** The description's beginning on one line, cut at a word and ended with an ellipsis. */
    static String excerpt(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String line = description.replaceAll("\\s+", " ").strip();
        if (line.length() <= EXCERPT_LENGTH) {
            return line;
        }
        int cut = line.lastIndexOf(' ', EXCERPT_LENGTH);
        return line.substring(0, cut > EXCERPT_LENGTH / 2 ? cut : EXCERPT_LENGTH).strip() + "…";
    }

    /** Great-circle distance. */
    static double distanceKm(double latitude1, double longitude1, double latitude2, double longitude2) {
        double dLatitude = Math.toRadians(latitude2 - latitude1);
        double dLongitude = Math.toRadians(longitude2 - longitude1);
        double a = Math.sin(dLatitude / 2) * Math.sin(dLatitude / 2) +
            Math.cos(Math.toRadians(latitude1)) * Math.cos(Math.toRadians(latitude2)) * Math.sin(dLongitude / 2) * Math.sin(dLongitude / 2);
        return 2 * EARTH_RADIUS_KM * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
