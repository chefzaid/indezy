package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Aggregation, CRM indexing, summary building, and leaderboard ranking helpers extracted from
 * {@link CompanyReputationService}.
 */
final class CompanyReputationAggregator {

    private static final Set<ReviewProcessTag> NEGATIVE_TAGS = EnumSet.of(
        ReviewProcessTag.GHOSTING, ReviewProcessTag.RATE_BAIT_AND_SWITCH,
        ReviewProcessTag.PHANTOM_MISSION, ReviewProcessTag.EXCESSIVE_STEPS
    );

    private CompanyReputationAggregator() {
    }

    static final class CompanyAggregate {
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

    record CrmIndex(Map<String, Client> bySiren, Map<String, Client> byFoldedName) {
    }

    static Map<String, CompanyAggregate> buildAggregates(Long userId, NetworkReviewRepository reviews,
                                                         EsnScorecardService esnScorecards) {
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

    static CrmIndex loadCrmIndex(Long freelanceId, ClientRepository clients) {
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

    static Client findExistingClient(CrmIndex crm, String companyName, String siren) {
        if (siren != null && crm.bySiren().containsKey(siren)) {
            return crm.bySiren().get(siren);
        }
        String folded = NetworkReviewFilter.fold(companyName);
        return folded.isBlank() ? null : crm.byFoldedName().get(folded);
    }

    static CompanyAggregate findMatchingAggregate(Map<String, CompanyAggregate> aggregates,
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

    static boolean matchesQuery(CompanyReputationDtos.CompanySummary s, String rawQuery, String foldedQuery) {
        if (s.siren() != null && s.siren().contains(rawQuery.replaceAll("\\s+", ""))) {
            return true;
        }
        String foldedName = NetworkReviewFilter.fold(s.companyName());
        return foldedName.contains(foldedQuery) || s.companyKey().toLowerCase(Locale.ROOT).contains(foldedQuery);
    }

    static CompanyReputationDtos.CompanySummary toSummary(CompanyAggregate agg, CrmIndex crm) {
        List<NetworkReview> missions = agg.reviews.stream()
            .filter(r -> NetworkReviewStats.safeTrack(r) == NetworkReviewTrack.MISSION).toList();
        List<NetworkReview> interviews = agg.reviews.stream()
            .filter(r -> NetworkReviewStats.safeTrack(r) == NetworkReviewTrack.INTERVIEW).toList();
        NetworkReviewDtos.MissionAverages mAvg = NetworkReviewStats.missionAverages(missions);
        NetworkReviewDtos.InterviewAverages iAvg = NetworkReviewStats.interviewAverages(interviews);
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

    static CompanyReputationDtos.Leaderboards buildLeaderboards(List<CompanyReputationDtos.CompanySummary> all, int limit) {
        List<CompanyReputationDtos.CompanySummary> fastestPaying = all.stream()
            .filter(s -> s.paymentDays() != null)
            .sorted(Comparator.comparingInt(CompanyReputationDtos.CompanySummary::paymentDays)
                .thenComparing(CompanyReputationDtos.CompanySummary::companyName, String.CASE_INSENSITIVE_ORDER))
            .limit(limit)
            .toList();

        List<CompanyReputationDtos.CompanySummary> topClients = all.stream()
            .filter(s -> s.kind() == NetworkReviewKind.CLIENT && s.missionCount() >= 2 && s.missionOverall() != null)
            .sorted(Comparator.comparingDouble(CompanyReputationDtos.CompanySummary::missionOverall).reversed()
                .thenComparingInt(CompanyReputationDtos.CompanySummary::missionCount).reversed())
            .limit(limit)
            .toList();

        List<CompanyReputationDtos.CompanySummary> transparentEsns = all.stream()
            .filter(s -> s.kind() == NetworkReviewKind.ESN && s.missionCount() >= 2 && s.rateAverage() != null)
            .sorted(Comparator.comparingDouble(CompanyReputationDtos.CompanySummary::rateAverage).reversed()
                .thenComparingInt(CompanyReputationDtos.CompanySummary::missionCount).reversed())
            .limit(limit)
            .toList();

        List<CompanyReputationDtos.CompanySummary> redFlags = all.stream()
            .filter(s -> s.negativeSignalCount() >= 2)
            .sorted(Comparator.comparingInt(CompanyReputationDtos.CompanySummary::negativeSignalCount).reversed()
                .thenComparing(CompanyReputationDtos.CompanySummary::companyName, String.CASE_INSENSITIVE_ORDER))
            .limit(limit)
            .toList();

        return new CompanyReputationDtos.Leaderboards(fastestPaying, topClients, transparentEsns, redFlags);
    }
}
