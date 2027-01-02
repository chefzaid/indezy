package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.OfferClusterDtos;
import dev.swirlit.indezy.dto.OfferStateDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferCluster;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.OfferClusterRepository;
import dev.swirlit.indezy.repository.OfferMatch;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.service.OfferClusterMatcher.PipelineMatch;
import dev.swirlit.indezy.service.OfferClusterMatcher.PreparedProject;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * ESN Duplicate-Offer & Margin Radar: deterministically groups active offers published by distinct intermediaries
 * that represent the same underlying end-client mission, precomputing rate spreads and flagging potential double
 * submissions (doublons) when the workspace has already applied to or imported a sibling offer.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OfferClusteringService {

    static final Duration WINDOW = Duration.ofDays(30);
    static final int MIN_DESCRIPTION_LENGTH = 120;
    static final int MIN_SKILLS = 2;
    static final double MIN_SKILL_JACCARD = 0.70;
    static final double MIN_TEXT_SIMILARITY = 0.65;
    private static final int UPDATE_CHUNK = 500;
    private static final int MAX_BUCKET_SIZE = 1000;

    private final JobOfferRepository offers;
    private final OfferClusterRepository clusters;
    private final JobOfferStateRepository states;
    private final ClientRepository clients;
    private final CompanyScorecardService scorecards;
    private final EntityManager entityManager;
    private final Clock clock;
    private ProjectRepository projects;
    private JdbcTemplate jdbc;

    @Autowired(required = false)
    void setProjects(ProjectRepository projectRepo) {
        this.projects = projectRepo;
    }

    @Autowired(required = false)
    void setJdbc(JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbcTemplate;
    }

    /**
     * Recomputes cross-ESN clusters over active offers from the last 30 days. Uses a PostgreSQL transaction-scoped
     * advisory lock when running against PostgreSQL so HA replicas never compute clusters concurrently.
     */
    @Transactional
    public int refresh() {
        if (!tryAdvisoryLock()) {
            log.debug("Offer clustering skipped: another replica holds the advisory lock");
            return 0;
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Instant since = now.minus(WINDOW);
        List<JobOffer> candidates = offers.findClusterCandidates(since, now).stream()
            .filter(o -> o.getDescription() != null && o.getDescription().strip().length() >= MIN_DESCRIPTION_LENGTH)
            .toList();
        if (candidates.size() < 2) {
            offers.clearAllClusterKeys();
            clusters.deleteAll();
            return 0;
        }

        Map<Long, Set<String>> skillSets = loadSkillSets(candidates);
        List<Candidate> eligible = new ArrayList<>();
        for (JobOffer offer : candidates) {
            Set<String> sk = skillSets.getOrDefault(offer.getId(), Set.of());
            if (sk.size() < MIN_SKILLS) {
                continue;
            }
            String bucket = bucketKey(offer);
            if (bucket == null) {
                continue;
            }
            eligible.add(new Candidate(offer, sk, tokenSet(offer.getTitle(), offer.getDescription()),
                trigramSet(offer.getTitle() + " " + offer.getDescription()), bucket));
        }

        Map<String, List<Candidate>> byBucket = eligible.stream()
            .collect(Collectors.groupingBy(Candidate::bucket, LinkedHashMap::new, Collectors.toList()));

        List<OfferCluster> computedClusters = new ArrayList<>();
        Map<String, List<Long>> membersByKey = new LinkedHashMap<>();
        Set<Long> allClusteredIds = new HashSet<>();

        for (List<Candidate> bucket : byBucket.values()) {
            if (bucket.size() < 2) {
                continue;
            }
            List<Candidate> slice = bucket.size() > MAX_BUCKET_SIZE ? bucket.subList(0, MAX_BUCKET_SIZE) : bucket;
            OfferClusterMatcher.clusterBucket(slice, now, computedClusters, membersByKey, allClusteredIds);
        }

        if (allClusteredIds.isEmpty()) {
            offers.clearAllClusterKeys();
        } else {
            offers.clearStaleClusterKeys(allClusteredIds);
        }
        clusters.saveAllAndFlush(computedClusters);
        clusters.deleteOlderThan(now);
        for (Map.Entry<String, List<Long>> entry : membersByKey.entrySet()) {
            List<Long> ids = entry.getValue();
            for (int start = 0; start < ids.size(); start += UPDATE_CHUNK) {
                offers.setClusterKey(entry.getKey(), ids.subList(start, Math.min(ids.size(), start + UPDATE_CHUNK)));
            }
        }
        log.info("Offer clustering scanned {} eligible offers into {} cross-ESN clusters ({} offers)",
            eligible.size(), computedClusters.size(), allClusteredIds.size());
        return computedClusters.size();
    }

    /**
     * O(1)-query cluster summary lookup for a page of offers in the feed. Preserves search p95 latency by reading
     * precomputed {@link OfferCluster} rows and checking sibling workspace state only for clustered offers.
     */
    @Transactional(readOnly = true)
    public Map<Long, OfferClusterDtos.Summary> summariesFor(Long freelanceId, List<JobOffer> pageOffers) {
        if (pageOffers == null || pageOffers.isEmpty()) {
            return Map.of();
        }
        Set<String> keys = pageOffers.stream()
            .map(JobOffer::getClusterKey)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        if (keys.isEmpty()) {
            return Map.of();
        }
        Map<String, OfferCluster> clusterByKey = clusters.findAllById(keys).stream()
            .collect(Collectors.toMap(OfferCluster::getClusterKey, Function.identity()));
        if (clusterByKey.isEmpty()) {
            return Map.of();
        }

        Map<String, List<PipelineMatch>> pipelineByCluster = freelanceId == null ? Map.of() :
            findPipelineMatches(freelanceId, keys);
        List<PreparedProject> openProjects = OfferClusterMatcher.prepareOpenProjects(loadOpenProjects(freelanceId));

        Map<Long, OfferClusterDtos.Summary> result = new HashMap<>();
        for (JobOffer offer : pageOffers) {
            String key = offer.getClusterKey();
            if (key == null) {
                continue;
            }
            OfferCluster c = clusterByKey.get(key);
            if (c == null || c.getPublisherCount() < 2) {
                continue;
            }
            List<PipelineMatch> clusterMatches = pipelineByCluster.getOrDefault(key, List.of());
            Long selfProjectId = clusterMatches.stream()
                .filter(m -> Objects.equals(m.offerId(), offer.getId()) && m.projectId() != null)
                .map(PipelineMatch::projectId)
                .findFirst().orElse(null);
            PipelineMatch match = clusterMatches.stream()
                .filter(m -> !Objects.equals(m.offerId(), offer.getId()))
                .findFirst().orElse(null);
            if (match == null && !openProjects.isEmpty()) {
                match = OfferClusterMatcher.findManualProjectMatchPrepared(openProjects, offer, selfProjectId);
            }
            boolean otherInPipeline = match != null;
            result.put(offer.getId(), new OfferClusterDtos.Summary(
                c.getOfferCount(),
                c.getPublisherCount(),
                c.getMinRate(),
                c.getMaxRate(),
                otherInPipeline ? match.company() : null,
                otherInPipeline ? match.offerId() : null,
                otherInPipeline ? match.projectId() : null
            ));
        }
        return result;
    }

    /** Full ESN margin-radar comparison for one offer, ordered by best daily rate descending. */
    @Transactional(readOnly = true)
    public OfferClusterDtos.Detail detail(Long freelanceId, Long offerId) {
        JobOffer offer = offers.findById(offerId)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.OFFER_NOT_FOUND, offerId)));
        List<JobOffer> members;
        String key = offer.getClusterKey();
        if (key != null) {
            members = offers.findByClusterKey(key);
        } else if (offer.getCopyGroup() != null) {
            members = offers.findCopyGroupOf(offer);
            key = "copy-" + offer.getCopyGroup();
        } else {
            members = List.of(offer);
            key = "single-" + offer.getId();
        }
        if (members.stream().noneMatch(m -> Objects.equals(m.getId(), offer.getId()))) {
            List<JobOffer> withSelf = new ArrayList<>(members);
            withSelf.add(offer);
            members = withSelf;
        }

        List<Long> memberIds = members.stream().map(JobOffer::getId).toList();
        Map<Long, OfferStateDto> stateByOffer = freelanceId == null ? Map.of() :
            states.findStates(freelanceId, memberIds).stream()
                .collect(Collectors.toMap(OfferStateDto::offerId, Function.identity(), (a, b) -> a));

        Map<String, CompanyScorecardService.Scorecard> scorecardsByKey = loadWorkspaceScorecards(freelanceId, members);

        PipelineMatch doublon = null;
        Set<String> publishers = new HashSet<>();
        Integer minRate = null;
        Integer maxRate = null;
        List<OfferClusterDtos.Sibling> siblings = new ArrayList<>();

        for (JobOffer m : members) {
            if (m.getCompanyKey() != null) {
                publishers.add(m.getCompanyKey());
            }
            Integer bestRate = OfferMatch.bestRate(m.getRateMin(), m.getRateMax());
            if (bestRate != null) {
                minRate = minRate == null ? bestRate : Math.min(minRate, bestRate);
                maxRate = maxRate == null ? bestRate : Math.max(maxRate, bestRate);
            }
            OfferStateDto st = stateByOffer.get(m.getId());
            Long importedProjectId = st == null ? null : st.importedProjectId();
            var appliedOn = st != null && st.application() != null ? st.application().appliedOn() : null;
            if (doublon == null && !Objects.equals(m.getId(), offer.getId()) && (importedProjectId != null || appliedOn != null)) {
                doublon = new PipelineMatch(m.getId(), importedProjectId,
                    m.getCompany() != null && !m.getCompany().isBlank() ? m.getCompany() : m.getSite().getDisplayName());
            }
            CompanyScorecardService.Scorecard sc = m.getCompanyKey() == null ? null : scorecardsByKey.get(m.getCompanyKey());
            siblings.add(new OfferClusterDtos.Sibling(
                m.getId(), m.getTitle(), m.getCompany(), m.getSite(), m.getSite().getDisplayName(), m.getUrl(),
                m.getRateMin(), m.getRateMax(), m.getBudgetMin(), m.getBudgetMax(), m.getWorkMode(),
                m.getRemoteDaysPerWeek(), m.getCity(), m.getPublishedAt(), Objects.equals(m.getId(), offer.getId()),
                importedProjectId, appliedOn,
                sc == null ? null : sc.offerRate(),
                sc != null && sc.marginMin() != null && sc.marginMax() != null ? (sc.marginMin() + sc.marginMax()) / 2 : null,
                sc == null ? null : sc.answerDays()
            ));
        }

        if (doublon == null && freelanceId != null) {
            OfferStateDto selfState = stateByOffer.get(offer.getId());
            Long selfProjectId = selfState == null ? null : selfState.importedProjectId();
            List<Project> openProjects = loadOpenProjects(freelanceId);
            for (JobOffer m : members) {
                PipelineMatch manual = OfferClusterMatcher.findManualProjectMatch(openProjects, m, selfProjectId);
                if (manual != null) {
                    doublon = manual;
                    break;
                }
            }
        }

        siblings.sort(Comparator.comparing((OfferClusterDtos.Sibling s) -> OfferMatch.bestRate(s.rateMin(), s.rateMax()),
                Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(OfferClusterDtos.Sibling::publishedAt, Comparator.nullsLast(Comparator.reverseOrder())));

        Integer spread = minRate != null ? maxRate - minRate : null;
        return new OfferClusterDtos.Detail(
            key,
            members.size(),
            publishers.size(),
            minRate,
            maxRate,
            spread,
            doublon == null ? null : doublon.company(),
            doublon == null ? null : doublon.offerId(),
            doublon == null ? null : doublon.projectId(),
            siblings
        );
    }

    /** Deterministic similarity check between two candidate offers from distinct publishers. */
    static boolean areSimilar(Candidate a, Candidate b) {
        return OfferClusterMatcher.areSimilar(a, b);
    }

    static double jaccard(Set<String> a, Set<String> b) {
        return OfferClusterMatcher.jaccard(a, b);
    }

    static Set<String> tokenSet(String title, String description) {
        return OfferClusterMatcher.tokenSet(title, description);
    }

    static Set<String> trigramSet(String text) {
        return OfferClusterMatcher.trigramSet(text);
    }

    static String bucketKey(JobOffer offer) {
        return OfferClusterMatcher.bucketKey(offer);
    }

    private Map<Long, Set<String>> loadSkillSets(List<JobOffer> candidates) {
        return OfferClusteringEnricher.loadSkillSets(offers, candidates);
    }

    private Map<String, List<PipelineMatch>> findPipelineMatches(Long freelanceId, Collection<String> clusterKeys) {
        return OfferClusteringEnricher.findPipelineMatches(offers, states, freelanceId, clusterKeys);
    }

    private List<Project> loadOpenProjects(Long freelanceId) {
        return OfferClusteringEnricher.loadOpenProjects(projects, freelanceId);
    }

    private Map<String, CompanyScorecardService.Scorecard> loadWorkspaceScorecards(Long freelanceId, List<JobOffer> members) {
        return OfferClusteringEnricher.loadWorkspaceScorecards(clients, scorecards, freelanceId, members);
    }

    private boolean tryAdvisoryLock() {
        return OfferClusteringEnricher.tryAdvisoryLock(entityManager, jdbc);
    }

    record Candidate(JobOffer offer, Set<String> skills, Set<String> tokens, Set<String> trigrams, String bucket) {
    }
}
