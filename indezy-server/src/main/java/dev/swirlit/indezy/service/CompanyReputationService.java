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
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;
import dev.swirlit.indezy.service.CompanyReputationAggregator.CompanyAggregate;
import dev.swirlit.indezy.service.CompanyReputationAggregator.CrmIndex;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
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
            .map(agg -> CompanyReputationAggregator.toSummary(agg, crm))
            .filter(s -> foldedQuery.isEmpty() || CompanyReputationAggregator.matchesQuery(s, query, foldedQuery))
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
            .map(agg -> CompanyReputationAggregator.toSummary(agg, crm))
            .toList();
        return CompanyReputationAggregator.buildLeaderboards(all, LEADERBOARD_LIMIT);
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
        return found == null ? null : CompanyReputationAggregator.toSummary(found, loadCrmIndex(freelanceId));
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

        CompanyReputationDtos.CompanySummary summary = CompanyReputationAggregator.toSummary(agg, db.crm());
        List<NetworkReview> missions = agg.reviews.stream().filter(r -> NetworkReviewStats.safeTrack(r) == NetworkReviewTrack.MISSION).toList();
        List<NetworkReview> interviews = agg.reviews.stream().filter(r -> NetworkReviewStats.safeTrack(r) == NetworkReviewTrack.INTERVIEW).toList();
        List<NetworkReviewDtos.Review> reviewDtos = agg.reviews.stream()
            .map(r -> NetworkReviewStats.toReviewDto(r, userId, db.voteCounts(), db.myVotes()))
            .toList();
        List<ExternalBenchmarksDtos.ExternalLink> links = ExternalBenchmarksService.buildDeepLinks(summary.companyName(), summary.siren());

        return new CompanyReputationDtos.CompanyProfile(
            summary,
            NetworkReviewStats.missionAverages(missions),
            NetworkReviewStats.interviewAverages(interviews),
            trend(missions),
            NetworkReviewStats.tjmBrackets(missions, NetworkReviewService.TJM_K_ANONYMITY),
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
            CompanyAggregate match = CompanyReputationAggregator.findMatchingAggregate(
                aggregates, w.getCompanyName(), w.getSiren(), w.getCompanyKey());
            if (match != null) {
                out.put(w.getCompanyKey(), CompanyReputationAggregator.toSummary(match, crm));
            }
        }
        return out;
    }

    /** 1-click "Add to my CRM" from the Reputation Hub; idempotent if the company already exists in workspace. */
    @Transactional
    public CompanyReputationDtos.AddToCrmResponse addToCrm(Long userId, Long freelanceId,
                                                           CompanyReputationDtos.AddToCrmRequest req) {
        network.requireMember(userId);
        String name = req.companyName().strip();
        String siren = CompanyKeys.resolveSiren(req.siren(), null);
        CrmIndex crm = loadCrmIndex(freelanceId);
        Client existing = CompanyReputationAggregator.findExistingClient(crm, name, siren);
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
        return CompanyReputationAggregator.buildAggregates(userId, reviews, esnScorecards);
    }

    private CrmIndex loadCrmIndex(Long freelanceId) {
        return CompanyReputationAggregator.loadCrmIndex(freelanceId, clients);
    }

    private NetworkReviewDtos.TrendSummary trend(List<NetworkReview> missions) {
        return NetworkReviewStats.trend(missions, LocalDateTime.now(clock.withZone(java.time.ZoneId.systemDefault())).minusMonths(12));
    }
}
