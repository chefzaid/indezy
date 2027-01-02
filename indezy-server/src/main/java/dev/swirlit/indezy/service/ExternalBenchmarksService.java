package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.ExternalBenchmarksDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.ExternalCompanySnapshot;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ExternalCompanySnapshotRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Dual-lens External Public Benchmarks service (Phase 3 Tier 1): combines zero-risk smart deep links, keyless French
 * public open-data enrichment (INSEE Sirene + Egapro), and private user-captured Glassdoor snapshots, computing a
 * separate "CDI vs. Freelance Reality Gap" banner without ever blending external scores with Indezy freelancer reviews.
 */
@Service
@RequiredArgsConstructor
public class ExternalBenchmarksService {

    static final String DEFAULT_SOURCE = "GLASSDOOR";
    static final int REALITY_GAP_MIN_REVIEWS = 3;
    private static final double GAP_THRESHOLD = 0.6;
    private static final double TENTHS = 10.0;

    private final ClientRepository clients;
    private final ExternalCompanySnapshotRepository snapshots;
    private final NetworkReviewRepository reviews;
    private final CompanyDirectory directory;
    private NetworkService network;
    private Transactions transactions = Transactions.inline();
    private Clock clock = Clock.systemUTC();

    @Autowired(required = false)
    void setNetwork(NetworkService network) {
        this.network = network;
    }

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        this.transactions = transactions != null ? transactions : Transactions.inline();
    }

    @Autowired(required = false)
    void setClock(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public ExternalBenchmarksDtos.Benchmarks getBenchmarks(Long freelanceId, Long clientId) {
        return getBenchmarks(null, freelanceId, clientId);
    }

    public ExternalBenchmarksDtos.Benchmarks getBenchmarks(Long userId, Long freelanceId, Long clientId) {
        record DbState(Long id, String companyName, String siren, ExternalBenchmarksDtos.Snapshot snapshot,
                       ExternalBenchmarksDtos.RealityGap gap) {
            @Override
            public String toString() {
                return "DbState[id=" + id + "]";
            }
        }
        DbState state = transactions.read(() -> {
            Client client = ownClient(freelanceId, clientId);
            String siren = CompanyKeys.resolveSiren(client.getSiren(), client.getSiret());
            ExternalBenchmarksDtos.Snapshot snapshot = snapshots
                .findByFreelanceIdAndClientIdAndSource(freelanceId, clientId, DEFAULT_SOURCE)
                .or(() -> snapshots.findFirstByFreelanceIdAndClientIdOrderByCapturedAtDescIdDesc(freelanceId, clientId))
                .map(s -> toDto(s, client.getCompanyName()))
                .orElse(null);
            ExternalBenchmarksDtos.RealityGap gap = computeRealityGap(userId, client, snapshot);
            return new DbState(client.getId(), client.getCompanyName(), siren, snapshot, gap);
        });
        // External INSEE/Egapro lookup runs outside any open database transaction.
        ExternalBenchmarksDtos.OpenDataProfile openData =
            state.siren() != null ? directory.profileBySiren(state.siren()).orElse(null) : null;
        List<ExternalBenchmarksDtos.ExternalLink> links = buildDeepLinks(state.companyName(), state.siren());
        return new ExternalBenchmarksDtos.Benchmarks(
            state.id(), state.companyName(), state.siren(), openData, links, state.snapshot(), state.gap());
    }

    @RetriedOnRace
    public ExternalBenchmarksDtos.Benchmarks saveSnapshot(Long freelanceId, Long clientId,
                                                          ExternalBenchmarksDtos.SnapshotRequest req) {
        return saveSnapshot(null, freelanceId, clientId, req);
    }

    @RetriedOnRace
    public ExternalBenchmarksDtos.Benchmarks saveSnapshot(Long userId, Long freelanceId, Long clientId,
                                                          ExternalBenchmarksDtos.SnapshotRequest req) {
        transactions.write(() -> {
            ownClient(freelanceId, clientId);
            String source = req.source() == null || req.source().isBlank() ? DEFAULT_SOURCE : req.source().strip().toUpperCase(Locale.ROOT);
            String sourceUrl = sanitizeHttpUrl(req.sourceUrl());
            ExternalCompanySnapshot entity = snapshots
                .findByFreelanceIdAndClientIdAndSource(freelanceId, clientId, source)
                .orElseGet(ExternalCompanySnapshot::new);
            if (entity.getId() != null) {
                OptimisticLocks.check(ExternalCompanySnapshot.class, entity.getId(), req.version(), entity.getVersion());
            }
            entity.setFreelanceId(freelanceId);
            entity.setClientId(clientId);
            entity.setSource(source);
            entity.setOverallRating(scaleOne(req.overallRating()));
            entity.setCultureRating(scaleOne(req.cultureRating()));
            entity.setWorkLifeRating(scaleOne(req.workLifeRating()));
            entity.setManagementRating(scaleOne(req.managementRating()));
            entity.setCompensationRating(scaleOne(req.compensationRating()));
            entity.setRecommendPercent(req.recommendPercent());
            entity.setCeoApprovalPercent(req.ceoApprovalPercent());
            entity.setReviewCount(req.reviewCount());
            entity.setSourceUrl(sourceUrl);
            entity.setNotes(req.notes() == null || req.notes().isBlank() ? null : req.notes().strip());
            entity.setCapturedAt(LocalDateTime.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)));
            snapshots.saveAndFlush(entity);
            return null;
        });
        return getBenchmarks(userId, freelanceId, clientId);
    }

    @Transactional
    public void deleteSnapshot(Long freelanceId, Long clientId, String source) {
        ownClient(freelanceId, clientId);
        String resolved = source == null || source.isBlank() ? DEFAULT_SOURCE : source.strip().toUpperCase(Locale.ROOT);
        snapshots.deleteByFreelanceIdAndClientIdAndSource(freelanceId, clientId, resolved);
    }

    @Transactional(readOnly = true)
    public List<ExternalBenchmarksDtos.Snapshot> exportForWorkspace(Long freelanceId) {
        List<ExternalCompanySnapshot> list = snapshots.findByFreelanceIdOrderByCapturedAtDescIdDesc(freelanceId);
        if (list.isEmpty()) {
            return List.of();
        }
        java.util.Map<Long, String> namesByClient = new java.util.HashMap<>();
        for (Client c : clients.findByFreelanceId(freelanceId)) {
            namesByClient.put(c.getId(), c.getCompanyName());
        }
        return list.stream()
            .map(s -> toDto(s, namesByClient.get(s.getClientId())))
            .toList();
    }

    static List<ExternalBenchmarksDtos.ExternalLink> buildDeepLinks(String companyName, String siren) {
        String name = companyName == null ? "" : companyName.strip();
        String enc = URLEncoder.encode(name, StandardCharsets.UTF_8);
        List<ExternalBenchmarksDtos.ExternalLink> links = new ArrayList<>();
        if (!name.isEmpty()) {
            links.add(new ExternalBenchmarksDtos.ExternalLink("GLASSDOOR", "Glassdoor",
                "https://www.glassdoor.fr/Avis/company-reviews.htm?sc.keyword=" + enc));
            links.add(new ExternalBenchmarksDtos.ExternalLink("WTTJ", "Welcome to the Jungle",
                "https://www.welcometothejungle.com/fr/companies?query=" + enc));
            links.add(new ExternalBenchmarksDtos.ExternalLink("CHOOSEMYCOMPANY", "ChooseMyCompany",
                "https://choosemycompany.com/fr/entreprises?q=" + enc));
            links.add(new ExternalBenchmarksDtos.ExternalLink("LINKEDIN", "LinkedIn",
                "https://www.linkedin.com/search/results/companies/?keywords=" + enc));
        }
        String legalQuery = siren != null ? siren : enc;
        if (!legalQuery.isEmpty()) {
            links.add(new ExternalBenchmarksDtos.ExternalLink("PAPPERS", "Pappers",
                siren != null ? "https://www.pappers.fr/entreprise/" + siren : "https://www.pappers.fr/recherche?q=" + enc));
            links.add(new ExternalBenchmarksDtos.ExternalLink("ANNUAIRE", "Annuaire des Entreprises",
                siren != null ? "https://annuaire-entreprises.data.gouv.fr/entreprise/" + siren :
                    "https://annuaire-entreprises.data.gouv.fr/rechercher?terme=" + enc));
        }
        return links;
    }

    private ExternalBenchmarksDtos.RealityGap computeRealityGap(Long userId, Client client,
                                                                ExternalBenchmarksDtos.Snapshot snapshot) {
        if (snapshot == null || snapshot.overallRating() == null) {
            return null;
        }
        if (network != null && userId != null && !network.isMember(userId)) {
            return null;
        }
        List<String> keys = CompanyKeys.lookupKeys(client);
        List<NetworkReview> published = keys.size() == 1 ?
            reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc(keys.getFirst(), NetworkReviewStatus.PUBLISHED) :
            reviews.findByCompanyKeyInAndStatusOrderByUpdatedAtDescIdDesc(keys, NetworkReviewStatus.PUBLISHED);
        List<NetworkReview> missions = published.stream()
            .filter(r -> NetworkReviewStats.safeTrack(r) == NetworkReviewTrack.MISSION)
            .toList();
        if (missions.size() < REALITY_GAP_MIN_REVIEWS) {
            return null;
        }
        Double indezyAvg = NetworkReviewStats.averageOverall(missions);
        if (indezyAvg == null) {
            return null;
        }
        double extAvg = snapshot.overallRating().doubleValue();
        double delta = Math.round((indezyAvg - extAvg) * TENTHS) / TENTHS;
        String direction = delta >= GAP_THRESHOLD ? "FREELANCE_HIGHER" :
            delta <= -GAP_THRESHOLD ? "EXTERNAL_HIGHER" : "ALIGNED";
        return new ExternalBenchmarksDtos.RealityGap(direction, extAvg, indezyAvg, missions.size(), delta);
    }

    private Client ownClient(Long freelanceId, Long clientId) {
        return clients.findById(clientId)
            .filter(c -> c.getFreelance() != null && Objects.equals(c.getFreelance().getId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Client not found"));
    }

    private static BigDecimal scaleOne(BigDecimal value) {
        return value == null ? null : value.setScale(1, RoundingMode.HALF_UP);
    }

    private static String sanitizeHttpUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.strip();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            throw new InvalidStateException("Snapshot URL must start with http:// or https://");
        }
        return trimmed;
    }

    private static ExternalBenchmarksDtos.Snapshot toDto(ExternalCompanySnapshot s, String companyName) {
        return new ExternalBenchmarksDtos.Snapshot(
            s.getId(), s.getClientId(), companyName, s.getSource(), s.getOverallRating(), s.getCultureRating(),
            s.getWorkLifeRating(), s.getManagementRating(), s.getCompensationRating(), s.getRecommendPercent(),
            s.getCeoApprovalPercent(), s.getReviewCount(), s.getSourceUrl(), s.getCapturedAt(), s.getNotes(), s.getVersion());
    }
}
