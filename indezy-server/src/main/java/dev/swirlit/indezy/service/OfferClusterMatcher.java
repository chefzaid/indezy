package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferCluster;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.OfferMatch;
import dev.swirlit.indezy.util.TextFolding;
import dev.swirlit.indezy.util.Tokens;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Pure deterministic similarity, Union-Find clustering, and open-project matching helpers for
 * {@link OfferClusteringService}.
 */
final class OfferClusterMatcher {

    static final int MIN_DESCRIPTION_LENGTH = 120;
    static final double MIN_SKILL_JACCARD = 0.70;
    static final double MIN_TEXT_SIMILARITY = 0.65;

    private OfferClusterMatcher() {
    }

    /** Deterministic similarity check between two candidate offers from distinct publishers. */
    static boolean areSimilar(OfferClusteringService.Candidate a, OfferClusteringService.Candidate b) {
        if (Objects.equals(a.offer().getCompanyKey(), b.offer().getCompanyKey())) {
            return false;
        }
        if (a.offer().getCopyGroup() != null && Objects.equals(a.offer().getCopyGroup(), b.offer().getCopyGroup())) {
            return true;
        }
        if (jaccard(a.skills(), b.skills()) < MIN_SKILL_JACCARD) {
            return false;
        }
        double tokenSim = jaccard(a.tokens(), b.tokens());
        if (tokenSim >= MIN_TEXT_SIMILARITY) {
            return true;
        }
        return jaccard(a.trigrams(), b.trigrams()) >= MIN_TEXT_SIMILARITY;
    }

    static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        Set<String> small = a.size() <= b.size() ? a : b;
        Set<String> large = small == a ? b : a;
        int inter = 0;
        for (String item : small) {
            if (large.contains(item)) {
                inter++;
            }
        }
        int union = a.size() + b.size() - inter;
        return (double) inter / union;
    }

    static Set<String> tokenSet(String title, String description) {
        String folded = TextFolding.words((title == null ? "" : title) + " " + (description == null ? "" : description));
        if (folded.isEmpty()) {
            return Set.of();
        }
        Set<String> tokens = new HashSet<>();
        for (String word : folded.split("\\s+")) {
            if (word.length() >= 3) {
                tokens.add(word);
            }
        }
        return tokens;
    }

    static Set<String> trigramSet(String text) {
        String folded = TextFolding.words(text);
        if (folded == null || folded.length() < 3) {
            return Set.of();
        }
        String capped = folded.length() > 1200 ? folded.substring(0, 1200) : folded;
        Set<String> trigrams = new HashSet<>();
        for (int i = 0; i <= capped.length() - 3; i++) {
            trigrams.add(capped.substring(i, i + 3));
        }
        return trigrams;
    }

    static String bucketKey(JobOffer offer) {
        OfferPricingKind kind = offer.getPricingKind() == null ? OfferPricingKind.REGIE : offer.getPricingKind();
        if (offer.getWorkMode() == WorkMode.REMOTE) {
            return kind.name() + "|REMOTE";
        }
        if (offer.getDepartmentCode() != null && !offer.getDepartmentCode().isBlank()) {
            return kind.name() + "|DEPT:" + offer.getDepartmentCode().strip();
        }
        String city = TextFolding.words(offer.getCity());
        if (city != null && !city.isEmpty()) {
            return kind.name() + "|CITY:" + city;
        }
        return null;
    }

    static void clusterBucket(List<OfferClusteringService.Candidate> slice, Instant now,
                              List<OfferCluster> computedClusters, Map<String, List<Long>> membersByKey,
                              Set<Long> allClusteredIds) {
        int n = slice.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) {
            parent[i] = i;
        }
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                if (areSimilar(slice.get(i), slice.get(j))) {
                    union(parent, i, j);
                }
            }
        }
        Map<Integer, List<OfferClusteringService.Candidate>> groups = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            groups.computeIfAbsent(find(parent, i), k -> new ArrayList<>()).add(slice.get(i));
        }
        for (List<OfferClusteringService.Candidate> group : groups.values()) {
            Set<String> publishers = group.stream()
                .map(c -> c.offer().getCompanyKey())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
            if (group.size() < 2 || publishers.size() < 2) {
                continue;
            }
            List<JobOffer> groupOffers = group.stream().map(OfferClusteringService.Candidate::offer)
                .sorted(Comparator.comparing(JobOffer::getId))
                .toList();
            String signature = groupOffers.stream().map(o -> String.valueOf(o.getId())).collect(Collectors.joining(","));
            String clusterKey = Tokens.sha256Hex("cluster:" + signature);

            Integer minRate = null;
            Integer maxRate = null;
            for (JobOffer o : groupOffers) {
                Integer r = OfferMatch.bestRate(o.getRateMin(), o.getRateMax());
                if (r != null) {
                    minRate = minRate == null ? r : Math.min(minRate, r);
                    maxRate = maxRate == null ? r : Math.max(maxRate, r);
                }
            }
            JobOffer first = groupOffers.getFirst();
            OfferCluster cluster = new OfferCluster();
            cluster.setClusterKey(clusterKey);
            cluster.setCanonicalTitle(first.getTitle());
            cluster.setCityKey(first.getWorkMode() == WorkMode.REMOTE ? "REMOTE" : first.getCity());
            cluster.setPricingKind(first.getPricingKind() == null ? OfferPricingKind.REGIE : first.getPricingKind());
            cluster.setOfferCount(groupOffers.size());
            cluster.setPublisherCount(publishers.size());
            cluster.setMinRate(minRate);
            cluster.setMaxRate(maxRate);
            cluster.setUpdatedAt(now);

            computedClusters.add(cluster);
            List<Long> ids = groupOffers.stream().map(JobOffer::getId).toList();
            membersByKey.put(clusterKey, ids);
            allClusteredIds.addAll(ids);
        }
    }

    static List<PreparedProject> prepareOpenProjects(List<Project> openProjects) {
        if (openProjects.isEmpty()) {
            return List.of();
        }
        List<PreparedProject> prepared = new ArrayList<>(openProjects.size());
        for (Project p : openProjects) {
            String company = p.getMiddleman() != null && p.getMiddleman().getCompanyName() != null ?
                p.getMiddleman().getCompanyName() : (p.getClient() == null ? null : p.getClient().getCompanyName());
            String link = p.getLink() == null || p.getLink().isBlank() ? null : p.getLink().strip();
            String clientKey = p.getClient() == null ? null : JobOffer.companyKeyOf(p.getClient().getCompanyName());
            String middlemanKey = p.getMiddleman() == null ? null : JobOffer.companyKeyOf(p.getMiddleman().getCompanyName());
            String foldedRole = TextFolding.words(p.getRole());
            Set<String> tokens = p.getDescription() != null && p.getDescription().strip().length() >= MIN_DESCRIPTION_LENGTH ?
                tokenSet(p.getRole(), p.getDescription()) : Set.of();
            prepared.add(new PreparedProject(p.getId(), company, link, clientKey, middlemanKey, foldedRole, tokens));
        }
        return prepared;
    }

    static PipelineMatch findManualProjectMatch(List<Project> openProjects, JobOffer offer, Long excludeProjectId) {
        return findManualProjectMatchPrepared(prepareOpenProjects(openProjects), offer, excludeProjectId);
    }

    static PipelineMatch findManualProjectMatchPrepared(List<PreparedProject> openProjects, JobOffer offer, Long excludeProjectId) {
        if (openProjects.isEmpty()) {
            return null;
        }
        String offerUrl = offer.getUrl() == null || offer.getUrl().isBlank() ? null : offer.getUrl().strip();
        String offerCompanyKey = offer.getCompanyKey();
        String offerTitle = TextFolding.words(offer.getTitle());
        Set<String> offerTokens = tokenSet(offer.getTitle(), offer.getDescription());
        for (PreparedProject p : openProjects) {
            if (excludeProjectId != null && Objects.equals(excludeProjectId, p.id())) {
                continue;
            }
            if (offerUrl != null && p.link() != null && offerUrl.equalsIgnoreCase(p.link())) {
                return new PipelineMatch(null, p.id(), p.company());
            }
            boolean sameCompany = offerCompanyKey != null &&
                (offerCompanyKey.equals(p.clientKey()) || offerCompanyKey.equals(p.middlemanKey()));
            if (sameCompany && offerTitle != null && !offerTitle.isEmpty() && offerTitle.equals(p.foldedRole())) {
                return new PipelineMatch(null, p.id(), p.company());
            }
            if (!offerTokens.isEmpty() && !p.tokens().isEmpty() && jaccard(offerTokens, p.tokens()) >= MIN_TEXT_SIMILARITY) {
                return new PipelineMatch(null, p.id(), p.company());
            }
        }
        return null;
    }

    private static int find(int[] parent, int x) {
        while (parent[x] != x) {
            parent[x] = parent[parent[x]];
            x = parent[x];
        }
        return x;
    }

    private static void union(int[] parent, int a, int b) {
        int ra = find(parent, a);
        int rb = find(parent, b);
        if (ra != rb) {
            parent[rb] = ra;
        }
    }

    record PreparedProject(Long id, String company, String link, String clientKey, String middlemanKey,
                           String foldedRole, Set<String> tokens) {
    }

    record PipelineMatch(Long offerId, Long projectId, String company) {
    }
}
