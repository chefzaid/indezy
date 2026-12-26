package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CompanyDto;
import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.ExternalBenchmarksDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.NetworkReviewVote;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.model.enums.ReviewTrend;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * 360° Company & ESN Reputation Hub service (Phase 2): searchable directory combining Indezy freelancer reviews,
 * ADR 0016 ESN objective scorecards (>= 5 freelancers), and French public open data (INSEE Sirene + Egapro),
 * plus Community Leaderboards, Red-Flag Watchlist, and 1-click "Add to my CRM".
 */
@Service
@RequiredArgsConstructor
public class CompanyReputationService {

    static final int MAX_RESULTS = 40;
    static final int LEADERBOARD_LIMIT = 10;
    private static final double TENTHS = 10.0;
    private static final double TREND_THRESHOLD = 0.3;
    private static final Set<ReviewProcessTag> NEGATIVE_TAGS = EnumSet.of(
        ReviewProcessTag.GHOSTING, ReviewProcessTag.RATE_BAIT_AND_SWITCH,
        ReviewProcessTag.PHANTOM_MISSION, ReviewProcessTag.EXCESSIVE_STEPS
    );

    private final NetworkService network;
    private final NetworkReviewRepository reviews;
    private final NetworkReviewVoteRepository reviewVotes;
    private final EsnScorecardService esnScorecards;
    private final CompanyDirectory directory;
    private final ClientRepository clients;
    private final FreelanceRepository freelances;

    /** Searchable Company & ESN directory across reviews, ESN scorecards, and live INSEE lookup. */
    @Transactional(readOnly = true)
    public List<CompanyReputationDtos.CompanySummary> search(Long userId, Long freelanceId, String q,
                                                             NetworkReviewKind kind, Double minRating,
                                                             Integer maxPaymentDays, boolean withReviewsOnly) {
        network.requireMember(userId);
        Map<String, CompanyAggregate> aggregates = buildAggregates(userId);
        String query = q == null ? "" : q.strip();
        String foldedQuery = NetworkReviewFilter.fold(query);

        // Enrich with French public directory results when searching by name or SIREN (>= 3 chars)
        if (!withReviewsOnly && query.length() >= CompanyDirectory.MIN_QUERY) {
            for (CompanyDto dto : directory.search(query)) {
                if (dto.siren() == null || dto.name() == null) {
                    continue;
                }
                String sirenKey = "siren:" + dto.siren();
                String nameKey = "name:" + NetworkReviewFilter.fold(dto.name());
                if (!aggregates.containsKey(sirenKey) && !aggregates.containsKey(nameKey)) {
                    aggregates.put(sirenKey, new CompanyAggregate(sirenKey, dto.name(), dto.siren(), NetworkReviewKind.CLIENT));
                }
            }
        }

        CrmIndex crm = loadCrmIndex(freelanceId);
        return aggregates.values().stream()
            .map(agg -> toSummary(agg, crm))
            .filter(s -> foldedQuery.isEmpty() || matchesQuery(s, query, foldedQuery))
            .filter(s -> kind == null || s.kind() == kind)
            .filter(s -> !withReviewsOnly || s.reviewCount() > 0)
            .filter(s -> minRating == null || (s.missionOverall() != null && s.missionOverall() >= minRating) ||
                (s.missionOverall() == null && s.interviewOverall() != null && s.interviewOverall() >= minRating))
            .filter(s -> maxPaymentDays == null || (s.paymentDays() != null && s.paymentDays() <= maxPaymentDays))
            .sorted(Comparator.comparingInt(CompanyReputationDtos.CompanySummary::reviewCount).reversed()
                .thenComparing(Comparator.comparingDouble((CompanyReputationDtos.CompanySummary s) ->
                    s.missionOverall() == null ? 0.0 : s.missionOverall()).reversed())
                .thenComparing(CompanyReputationDtos.CompanySummary::companyName, String.CASE_INSENSITIVE_ORDER))
            .limit(MAX_RESULTS)
            .toList();
    }

    /** Community Leaderboards & Red-Flag Watchlist. */
    @Transactional(readOnly = true)
    public CompanyReputationDtos.Leaderboards leaderboards(Long userId, Long freelanceId) {
        network.requireMember(userId);
        CrmIndex crm = loadCrmIndex(freelanceId);
        List<CompanyReputationDtos.CompanySummary> all = buildAggregates(userId).values().stream()
            .map(agg -> toSummary(agg, crm))
            .toList();

        List<CompanyReputationDtos.CompanySummary> fastestPaying = all.stream()
            .filter(s -> s.paymentDays() != null)
            .sorted(Comparator.comparingInt(CompanyReputationDtos.CompanySummary::paymentDays)
                .thenComparing(CompanyReputationDtos.CompanySummary::companyName, String.CASE_INSENSITIVE_ORDER))
            .limit(LEADERBOARD_LIMIT)
            .toList();

        List<CompanyReputationDtos.CompanySummary> topClients = all.stream()
            .filter(s -> s.kind() == NetworkReviewKind.CLIENT && s.missionCount() >= 2 && s.missionOverall() != null)
            .sorted(Comparator.comparingDouble(CompanyReputationDtos.CompanySummary::missionOverall).reversed()
                .thenComparingInt(CompanyReputationDtos.CompanySummary::missionCount).reversed())
            .limit(LEADERBOARD_LIMIT)
            .toList();

        List<CompanyReputationDtos.CompanySummary> transparentEsns = all.stream()
            .filter(s -> s.kind() == NetworkReviewKind.ESN && s.missionCount() >= 2 && s.rateAverage() != null)
            .sorted(Comparator.comparingDouble(CompanyReputationDtos.CompanySummary::rateAverage).reversed()
                .thenComparingInt(CompanyReputationDtos.CompanySummary::missionCount).reversed())
            .limit(LEADERBOARD_LIMIT)
            .toList();

        List<CompanyReputationDtos.CompanySummary> redFlags = all.stream()
            .filter(s -> s.negativeSignalCount() >= 2)
            .sorted(Comparator.comparingInt(CompanyReputationDtos.CompanySummary::negativeSignalCount).reversed()
                .thenComparing(CompanyReputationDtos.CompanySummary::companyName, String.CASE_INSENSITIVE_ORDER))
            .limit(LEADERBOARD_LIMIT)
            .toList();

        return new CompanyReputationDtos.Leaderboards(fastestPaying, topClients, transparentEsns, redFlags);
    }

    /** Compact lookup by company name and/or SIREN for surfacing badges on offers and opportunities. */
    @Transactional(readOnly = true)
    public CompanyReputationDtos.CompanySummary lookup(Long userId, Long freelanceId, String name, String siren) {
        network.requireMember(userId);
        String resolvedSiren = ClientService.resolveSiren(siren, null);
        String folded = NetworkReviewFilter.fold(name);
        if (resolvedSiren == null && (folded == null || folded.isBlank())) {
            return null;
        }
        Map<String, CompanyAggregate> aggregates = buildAggregates(userId);
        CompanyAggregate found = resolvedSiren != null ? aggregates.get("siren:" + resolvedSiren) : null;
        if (found == null && folded != null && !folded.isBlank()) {
            found = aggregates.get("name:" + folded);
            if (found == null) {
                found = aggregates.values().stream()
                    .filter(a -> folded.equals(NetworkReviewFilter.fold(a.companyName)))
                    .findFirst().orElse(null);
            }
        }
        return found == null ? null : toSummary(found, loadCrmIndex(freelanceId));
    }

    /** Full 360° profile for a companyKey ("siren:<9digits>" or "name:<folded>"). */
    @Transactional(readOnly = true)
    public CompanyReputationDtos.CompanyProfile profile(Long userId, Long freelanceId, String companyKey) {
        network.requireMember(userId);
        if (companyKey == null || companyKey.isBlank()) {
            throw new ResourceNotFoundException("Company not found");
        }
        String key = companyKey.strip();
        Map<String, CompanyAggregate> aggregates = buildAggregates(userId);
        CompanyAggregate agg = aggregates.get(key);
        String siren = key.startsWith("siren:") ? key.substring("siren:".length()) : null;
        ExternalBenchmarksDtos.OpenDataProfile openData = siren != null ? directory.profileBySiren(siren).orElse(null) : null;

        if (agg == null) {
            if (openData != null) {
                agg = new CompanyAggregate(key, openData.companyName() != null ? openData.companyName() : siren, siren, NetworkReviewKind.CLIENT);
            } else if (key.startsWith("name:") && key.length() > 5) {
                agg = new CompanyAggregate(key, key.substring(5), null, NetworkReviewKind.CLIENT);
            } else {
                throw new ResourceNotFoundException("Company not found");
            }
        } else if (openData == null && agg.siren != null) {
            openData = directory.profileBySiren(agg.siren).orElse(null);
        }

        CrmIndex crm = loadCrmIndex(freelanceId);
        CompanyReputationDtos.CompanySummary summary = toSummary(agg, crm);
        List<NetworkReview> missions = agg.reviews.stream().filter(r -> safeTrack(r) == NetworkReviewTrack.MISSION).toList();
        List<NetworkReview> interviews = agg.reviews.stream().filter(r -> safeTrack(r) == NetworkReviewTrack.INTERVIEW).toList();
        Map<Long, Long> voteCounts = new HashMap<>();
        Set<Long> myVotes = new HashSet<>();
        List<Long> ids = agg.reviews.stream().map(NetworkReview::getId).filter(Objects::nonNull).toList();
        if (!ids.isEmpty()) {
            for (NetworkReviewVote v : reviewVotes.findByReviewIdIn(ids)) {
                voteCounts.merge(v.getReviewId(), 1L, Long::sum);
                if (userId.equals(v.getUserId())) {
                    myVotes.add(v.getReviewId());
                }
            }
        }
        List<NetworkReviewDtos.Review> reviewDtos = agg.reviews.stream()
            .map(r -> toReviewDto(r, userId, voteCounts, myVotes))
            .toList();
        List<ExternalBenchmarksDtos.ExternalLink> links = ExternalBenchmarksService.buildDeepLinks(summary.companyName(), summary.siren());

        return new CompanyReputationDtos.CompanyProfile(
            summary,
            missionAverages(missions),
            interviewAverages(interviews),
            trend(missions),
            tjmBrackets(missions),
            reviewDtos,
            agg.esnScorecard,
            openData,
            links);
    }

    /** 1-click "Add to my CRM" from the Reputation Hub; idempotent if the company already exists in workspace. */
    @Transactional
    public CompanyReputationDtos.AddToCrmResponse addToCrm(Long userId, Long freelanceId,
                                                           CompanyReputationDtos.AddToCrmRequest req) {
        network.requireMember(userId);
        String name = req.companyName().strip();
        String siren = ClientService.resolveSiren(req.siren(), null);
        CrmIndex crm = loadCrmIndex(freelanceId);
        Client existing = findExistingClient(crm, name, siren);
        if (existing != null) {
            return new CompanyReputationDtos.AddToCrmResponse(existing.getId(), existing.getCompanyName(), false);
        }
        Freelance freelance = freelances.findById(freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));
        Client created = new Client();
        created.setFreelance(freelance);
        created.setCompanyName(name);
        created.setSiren(siren);
        created.setIsFinal(req.kind() != NetworkReviewKind.ESN);
        created.setCity(req.city() == null || req.city().isBlank() ? null : req.city().strip());
        created.setAddress(req.address() == null || req.address().isBlank() ? null : req.address().strip());
        Client saved = clients.save(created);
        return new CompanyReputationDtos.AddToCrmResponse(saved.getId(), saved.getCompanyName(), true);
    }

    private Map<String, CompanyAggregate> buildAggregates(Long userId) {
        Map<String, CompanyAggregate> byKey = new LinkedHashMap<>();
        Map<String, String> foldedToKey = new HashMap<>();

        for (NetworkReview r : reviews.findByStatusOrderByUpdatedAtDescIdDesc(NetworkReviewStatus.PUBLISHED)) {
            String key = r.getCompanyKey();
            String siren = key.startsWith("siren:") ? key.substring("siren:".length()) : null;
            CompanyAggregate agg = byKey.computeIfAbsent(key,
                k -> new CompanyAggregate(k, r.getCompanyName(), siren, r.getKind()));
            agg.reviews.add(r);
            String folded = NetworkReviewFilter.fold(r.getCompanyName());
            if (!folded.isBlank()) {
                foldedToKey.putIfAbsent(folded, key);
            }
        }

        EsnScorecardService.Board board = esnScorecards.board(userId);
        for (EsnScorecardService.Figures fig : board.companies()) {
            String folded = NetworkReviewFilter.fold(fig.company());
            String existingKey = foldedToKey.get(folded);
            if (existingKey != null) {
                byKey.get(existingKey).esnScorecard = fig;
            } else if (!folded.isBlank()) {
                String nameKey = "name:" + folded;
                CompanyAggregate agg = byKey.computeIfAbsent(nameKey,
                    k -> new CompanyAggregate(k, fig.company(), null, NetworkReviewKind.ESN));
                agg.esnScorecard = fig;
                foldedToKey.putIfAbsent(folded, nameKey);
            }
        }
        return byKey;
    }

    private static final class CompanyAggregate {
        final String companyKey;
        final String companyName;
        final String siren;
        final NetworkReviewKind kind;
        final List<NetworkReview> reviews = new ArrayList<>();
        EsnScorecardService.Figures esnScorecard;

        CompanyAggregate(String companyKey, String companyName, String siren, NetworkReviewKind kind) {
            this.companyKey = companyKey;
            this.companyName = companyName;
            this.siren = siren;
            this.kind = kind == null ? NetworkReviewKind.CLIENT : kind;
        }
    }

    private record CrmIndex(Map<String, Client> bySiren, Map<String, Client> byFoldedName) {
    }

    private CrmIndex loadCrmIndex(Long freelanceId) {
        Map<String, Client> bySiren = new HashMap<>();
        Map<String, Client> byName = new HashMap<>();
        for (Client c : clients.findByFreelanceId(freelanceId)) {
            String siren = ClientService.resolveSiren(c.getSiren(), c.getSiret());
            if (siren != null) {
                bySiren.putIfAbsent(siren, c);
            }
            String folded = NetworkReviewFilter.fold(c.getCompanyName());
            if (!folded.isBlank()) {
                byName.putIfAbsent(folded, c);
            }
        }
        return new CrmIndex(bySiren, byName);
    }

    private static Client findExistingClient(CrmIndex crm, String companyName, String siren) {
        if (siren != null && crm.bySiren().containsKey(siren)) {
            return crm.bySiren().get(siren);
        }
        String folded = NetworkReviewFilter.fold(companyName);
        return folded.isBlank() ? null : crm.byFoldedName().get(folded);
    }

    private static boolean matchesQuery(CompanyReputationDtos.CompanySummary s, String rawQuery, String foldedQuery) {
        if (s.siren() != null && s.siren().contains(rawQuery.replaceAll("\\s+", ""))) {
            return true;
        }
        String foldedName = NetworkReviewFilter.fold(s.companyName());
        return foldedName.contains(foldedQuery) || s.companyKey().toLowerCase(Locale.ROOT).contains(foldedQuery);
    }

    private static CompanyReputationDtos.CompanySummary toSummary(CompanyAggregate agg, CrmIndex crm) {
        List<NetworkReview> missions = agg.reviews.stream().filter(r -> safeTrack(r) == NetworkReviewTrack.MISSION).toList();
        List<NetworkReview> interviews = agg.reviews.stream().filter(r -> safeTrack(r) == NetworkReviewTrack.INTERVIEW).toList();
        NetworkReviewDtos.MissionAverages mAvg = missionAverages(missions);
        NetworkReviewDtos.InterviewAverages iAvg = interviewAverages(interviews);
        int verifiedBilling = (int) agg.reviews.stream().filter(NetworkReview::isVerifiedBilling).count();

        int negSignals = 0;
        List<ReviewProcessTag> redFlags = new ArrayList<>();
        for (Map.Entry<ReviewProcessTag, Long> entry : iAvg.tagCounts().entrySet()) {
            if (NEGATIVE_TAGS.contains(entry.getKey())) {
                negSignals += entry.getValue().intValue();
                redFlags.add(entry.getKey());
            }
        }
        Client crmClient = findExistingClient(crm, agg.companyName, agg.siren);
        EsnScorecardService.Figures card = agg.esnScorecard;

        return new CompanyReputationDtos.CompanySummary(
            agg.companyKey, agg.companyName, agg.siren, agg.kind,
            agg.reviews.size(), missions.size(), interviews.size(),
            mAvg.overall(), mAvg.payment(), mAvg.rate(), iAvg.overall(), mAvg.wouldWorkAgainPercent(),
            verifiedBilling,
            card == null ? null : card.paymentDays(),
            card == null ? null : card.marginLow(),
            card == null ? null : card.marginHigh(),
            card == null ? null : card.offerRate(),
            negSignals, redFlags,
            crmClient != null, crmClient == null ? null : crmClient.getId());
    }

    private static NetworkReviewDtos.MissionAverages missionAverages(List<NetworkReview> list) {
        var scores = list.stream().mapToDouble(CompanyReputationService::score).filter(v -> v > 0).average();
        Double overall = scores.isPresent() ? roundTenth(scores.getAsDouble()) : null;
        List<Boolean> recs = list.stream().map(NetworkReview::getWouldWorkAgain).filter(Objects::nonNull).toList();
        Double recPct = recs.isEmpty() ? null : roundTenth(recs.stream().filter(Boolean::booleanValue).count() * 100.0 / recs.size());
        return new NetworkReviewDtos.MissionAverages(
            avg(list, NetworkReview::getPaymentRating), avg(list, NetworkReview::getProcessRating),
            avg(list, NetworkReview::getRateRating), overall, recPct,
            avg(list, NetworkReview::getEngineeringCultureRating), avg(list, NetworkReview::getTechStackAutonomyRating),
            avg(list, NetworkReview::getRemoteRealityRating), avg(list, NetworkReview::getRenewalFriendlinessRating),
            avg(list, NetworkReview::getMarginTransparencyRating), avg(list, NetworkReview::getAdminSmoothnessRating),
            avg(list, NetworkReview::getAccountManagerRating), avg(list, NetworkReview::getContractFairnessRating));
    }

    private static NetworkReviewDtos.InterviewAverages interviewAverages(List<NetworkReview> list) {
        Map<ReviewProcessTag, Long> tags = new EnumMap<>(ReviewProcessTag.class);
        for (NetworkReview r : list) {
            for (ReviewProcessTag tag : parseTags(r.getProcessTags())) {
                tags.merge(tag, 1L, Long::sum);
            }
        }
        var scores = list.stream().mapToDouble(CompanyReputationService::score).filter(v -> v > 0).average();
        Double overall = scores.isPresent() ? roundTenth(scores.getAsDouble()) : null;
        return new NetworkReviewDtos.InterviewAverages(
            avg(list, NetworkReview::getProcessRating), avg(list, NetworkReview::getCommunicationRating),
            avg(list, NetworkReview::getRateRating), avg(list, NetworkReview::getTechnicalRelevanceRating),
            overall, tags);
    }

    private static NetworkReviewDtos.TrendSummary trend(List<NetworkReview> missions) {
        LocalDateTime cutoff = LocalDateTime.now().minusMonths(12);
        List<NetworkReview> recent = new ArrayList<>();
        List<NetworkReview> older = new ArrayList<>();
        for (NetworkReview r : missions) {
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
        double recentAvg = roundTenth(recent.stream().mapToDouble(CompanyReputationService::score).average().orElse(0));
        double olderAvg = roundTenth(older.stream().mapToDouble(CompanyReputationService::score).average().orElse(0));
        double diff = recentAvg - olderAvg;
        ReviewTrend dir = diff >= TREND_THRESHOLD ? ReviewTrend.IMPROVING :
            diff <= -TREND_THRESHOLD ? ReviewTrend.DECLINING : ReviewTrend.STABLE;
        return new NetworkReviewDtos.TrendSummary(dir, recentAvg, olderAvg, recent.size(), older.size());
    }

    private static List<NetworkReviewDtos.BracketCount> tjmBrackets(List<NetworkReview> missions) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int total = 0;
        for (NetworkReview r : missions) {
            if (r.getTjmBracket() != null && !r.getTjmBracket().isBlank()) {
                counts.merge(r.getTjmBracket(), 1, Integer::sum);
                total++;
            }
        }
        if (total < NetworkReviewService.TJM_K_ANONYMITY) {
            return List.of();
        }
        return counts.entrySet().stream().map(e -> new NetworkReviewDtos.BracketCount(e.getKey(), e.getValue())).toList();
    }

    private static NetworkReviewDtos.Review toReviewDto(NetworkReview r, Long readerId,
                                                        Map<Long, Long> voteCounts, Set<Long> myVotes) {
        return new NetworkReviewDtos.Review(
            r.getId(), r.getKind(), safeTrack(r),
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
            voteCounts.getOrDefault(r.getId(), 0L), r.getId() != null && myVotes.contains(r.getId()),
            r.getUpdatedAt(), r.getAuthorId().equals(readerId));
    }

    private static NetworkReviewTrack safeTrack(NetworkReview r) {
        return r.getTrack() == null ? NetworkReviewTrack.MISSION : r.getTrack();
    }

    private static double score(NetworkReview r) {
        List<Integer> vals = new ArrayList<>(4);
        if (safeTrack(r) == NetworkReviewTrack.MISSION) {
            if (r.getPaymentRating() != null) {
                vals.add(r.getPaymentRating());
            }
            if (r.getProcessRating() != null) {
                vals.add(r.getProcessRating());
            }
            if (r.getRateRating() != null) {
                vals.add(r.getRateRating());
            }
        } else {
            if (r.getProcessRating() != null) {
                vals.add(r.getProcessRating());
            }
            if (r.getCommunicationRating() != null) {
                vals.add(r.getCommunicationRating());
            }
            if (r.getRateRating() != null) {
                vals.add(r.getRateRating());
            }
            if (r.getTechnicalRelevanceRating() != null) {
                vals.add(r.getTechnicalRelevanceRating());
            }
        }
        return vals.stream().mapToInt(Integer::intValue).average().orElse(0);
    }

    private static Double avg(List<NetworkReview> list, Function<NetworkReview, Integer> getter) {
        List<Integer> vals = list.stream().map(getter).filter(Objects::nonNull).toList();
        return vals.isEmpty() ? null : roundTenth(vals.stream().mapToInt(Integer::intValue).average().orElse(0));
    }

    private static double roundTenth(double v) {
        return Math.round(v * TENTHS) / TENTHS;
    }

    private static List<ReviewProcessTag> parseTags(String raw) {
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

    /** Unused import guard helper kept clean via JobOffer normalization when needed. */
    static String normalizedOfferKey(String name) {
        return JobOffer.companyKeyOf(name);
    }
}
