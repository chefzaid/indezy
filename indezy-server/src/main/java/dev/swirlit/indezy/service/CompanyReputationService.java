package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CompanyDto;
import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.ExternalBenchmarksDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.CompanyWatch;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.NetworkReviewVote;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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
    private NetworkReviewService reviewService;
    private Clock clock = Clock.systemUTC();

    @Autowired(required = false)
    void setReviewService(@org.springframework.context.annotation.Lazy NetworkReviewService reviewService) {
        this.reviewService = reviewService;
    }

    private Transactions transactions = Transactions.inline();

    @Autowired(required = false)
    void setClock(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        this.transactions = transactions != null ? transactions : Transactions.inline();
    }

    /** Searchable Company & ESN directory across reviews, ESN scorecards, and live INSEE lookup (HTTP outside DB tx). */
    public List<CompanyReputationDtos.CompanySummary> search(Long userId, Long freelanceId, String q,
                                                             NetworkReviewKind kind, Double minRating,
                                                             Integer maxPaymentDays, boolean withReviewsOnly) {
        record SearchDb(Map<String, CompanyAggregate> aggregates, CrmIndex crm) {
        }
        SearchDb db = transactions.read(() -> {
            network.requireMember(userId);
            return new SearchDb(buildAggregates(userId), loadCrmIndex(freelanceId));
        });
        Map<String, CompanyAggregate> aggregates = db.aggregates();
        String query = q == null ? "" : q.strip();
        String foldedQuery = NetworkReviewFilter.fold(query);

        // Enrich with French public directory results outside any DB transaction (>= 3 chars)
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

        CrmIndex crm = db.crm();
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

    /** Full 360° profile for a companyKey ("siren:<9digits>" or "name:<folded>"), with INSEE lookup outside DB tx. */
    public CompanyReputationDtos.CompanyProfile profile(Long userId, Long freelanceId, String companyKey) {
        if (companyKey == null || companyKey.isBlank()) {
            throw new ResourceNotFoundException("Company not found");
        }
        String key = companyKey.strip();
        record ProfileDb(CompanyAggregate agg, CrmIndex crm, Map<Long, Long> voteCounts, Set<Long> myVotes) {
        }
        ProfileDb db = transactions.read(() -> {
            network.requireMember(userId);
            Map<String, CompanyAggregate> aggregates = buildAggregates(userId);
            CompanyAggregate found = aggregates.get(key);
            CrmIndex crm = loadCrmIndex(freelanceId);
            Map<Long, Long> voteCounts = new HashMap<>();
            Set<Long> myVotes = new HashSet<>();
            if (found != null) {
                List<Long> ids = found.reviews.stream().map(NetworkReview::getId).filter(Objects::nonNull).toList();
                if (!ids.isEmpty()) {
                    for (NetworkReviewVote v : reviewVotes.findByReviewIdIn(ids)) {
                        voteCounts.merge(v.getReviewId(), 1L, Long::sum);
                        if (userId.equals(v.getUserId())) {
                            myVotes.add(v.getReviewId());
                        }
                    }
                }
            }
            return new ProfileDb(found, crm, voteCounts, myVotes);
        });

        CompanyAggregate agg = db.agg();
        String siren = key.startsWith("siren:") ? key.substring("siren:".length()) : (agg != null ? agg.siren : null);
        // External INSEE/Egapro lookup runs outside any open database transaction.
        ExternalBenchmarksDtos.OpenDataProfile openData = siren != null ? directory.profileBySiren(siren).orElse(null) : null;

        if (agg == null) {
            if (openData != null) {
                agg = new CompanyAggregate(key, openData.companyName() != null ? openData.companyName() : siren, siren, NetworkReviewKind.CLIENT);
            } else if (key.startsWith("name:") && key.length() > 5) {
                agg = new CompanyAggregate(key, key.substring(5), null, NetworkReviewKind.CLIENT);
            } else {
                throw new ResourceNotFoundException("Company not found");
            }
        }

        CompanyReputationDtos.CompanySummary summary = toSummary(agg, db.crm());
        List<NetworkReview> missions = agg.reviews.stream().filter(r -> safeTrack(r) == NetworkReviewTrack.MISSION).toList();
        List<NetworkReview> interviews = agg.reviews.stream().filter(r -> safeTrack(r) == NetworkReviewTrack.INTERVIEW).toList();
        List<NetworkReviewDtos.Review> reviewDtos = agg.reviews.stream()
            .map(r -> toReviewDto(r, userId, db.voteCounts(), db.myVotes()))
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

    /** Single-pass summary lookup for all companies on a member's watchlist (avoids N full scans). */
    @Transactional(readOnly = true)
    public Map<String, CompanyReputationDtos.CompanySummary> summariesForWatches(Long userId, Long freelanceId,
                                                                                 List<CompanyWatch> watchList) {
        if (watchList == null || watchList.isEmpty()) {
            return Map.of();
        }
        network.requireMember(userId);
        Map<String, CompanyAggregate> aggregates = buildAggregates(userId);
        CrmIndex crm = loadCrmIndex(freelanceId);
        Map<String, CompanyReputationDtos.CompanySummary> out = new LinkedHashMap<>();
        for (CompanyWatch w : watchList) {
            CompanyAggregate match = findMatchingAggregate(aggregates, w.getCompanyName(), w.getSiren(), w.getCompanyKey());
            if (match != null) {
                out.put(w.getCompanyKey(), toSummary(match, crm));
            }
        }
        return out;
    }

    private static CompanyAggregate findMatchingAggregate(Map<String, CompanyAggregate> aggregates,
                                                          String companyName, String siren, String rawKey) {
        if (rawKey != null && aggregates.containsKey(rawKey)) {
            return aggregates.get(rawKey);
        }
        String resolvedSiren = CompanyKeys.resolveSiren(siren, null);
        if (resolvedSiren != null) {
            CompanyAggregate bySiren = aggregates.get("siren:" + resolvedSiren);
            if (bySiren != null) {
                return bySiren;
            }
        }
        String nameKey = CompanyKeys.nameKey(companyName);
        if (nameKey != null) {
            CompanyAggregate byName = aggregates.get(nameKey);
            if (byName != null) {
                return byName;
            }
        }
        String folded = CompanyKeys.foldName(companyName);
        if (!folded.isBlank()) {
            for (CompanyAggregate a : aggregates.values()) {
                if (folded.equals(CompanyKeys.foldName(a.companyName))) {
                    return a;
                }
            }
        }
        return null;
    }

    /** 1-click "Add to my CRM" from the Reputation Hub; idempotent if the company already exists in workspace. */
    @Transactional
    public CompanyReputationDtos.AddToCrmResponse addToCrm(Long userId, Long freelanceId,
                                                           CompanyReputationDtos.AddToCrmRequest req) {
        network.requireMember(userId);
        String name = req.companyName().strip();
        String siren = CompanyKeys.resolveSiren(req.siren(), null);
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
        if (reviewService != null && siren != null) {
            reviewService.migrateNameKeyToSiren(saved);
        }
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
        return NetworkReviewStats.missionAverages(list);
    }

    private static NetworkReviewDtos.InterviewAverages interviewAverages(List<NetworkReview> list) {
        return NetworkReviewStats.interviewAverages(list);
    }

    private NetworkReviewDtos.TrendSummary trend(List<NetworkReview> missions) {
        return NetworkReviewStats.trend(missions, LocalDateTime.now(clock.withZone(java.time.ZoneId.systemDefault())).minusMonths(12));
    }

    private static List<NetworkReviewDtos.BracketCount> tjmBrackets(List<NetworkReview> missions) {
        return NetworkReviewStats.tjmBrackets(missions, NetworkReviewService.TJM_K_ANONYMITY);
    }

    private static NetworkReviewDtos.Review toReviewDto(NetworkReview r, Long readerId,
                                                        Map<Long, Long> voteCounts, Set<Long> myVotes) {
        return NetworkReviewStats.toReviewDto(r, readerId, voteCounts, myVotes);
    }

    private static NetworkReviewTrack safeTrack(NetworkReview r) {
        return NetworkReviewStats.safeTrack(r);
    }
}
