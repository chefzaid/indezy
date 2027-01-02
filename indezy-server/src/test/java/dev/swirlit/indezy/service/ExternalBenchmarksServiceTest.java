package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ExternalBenchmarksDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.ExternalCompanySnapshot;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ExternalCompanySnapshotRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalBenchmarksServiceTest {

    private final ClientRepository clients = mock(ClientRepository.class);
    private final ExternalCompanySnapshotRepository snapshots = mock(ExternalCompanySnapshotRepository.class);
    private final NetworkReviewRepository reviews = mock(NetworkReviewRepository.class);
    private final CompanyDirectory directory = mock(CompanyDirectory.class);
    private final ExternalBenchmarksService service = new ExternalBenchmarksService(clients, snapshots, reviews, directory);

    private Client client;

    @BeforeEach
    void setUp() {
        Freelance fl = new Freelance();
        fl.setId(10L);
        client = new Client();
        client.setId(20L);
        client.setFreelance(fl);
        client.setCompanyName("Capgemini");
        client.setSiren("330703844");
        when(clients.findById(20L)).thenReturn(Optional.of(client));
        when(snapshots.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(snapshots.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void buildsDeepLinksOpenDataSnapshotAndRealityGap() {
        var openData = new ExternalBenchmarksDtos.OpenDataProfile(
            "330703844", "CAPGEMINI", "53", "10 000+ salariés", "1975-01-01", "62.02A", "SA",
            List.of("1486"), "Syntec (Bureaux d'études techniques)", false, false, 91, 2025);
        when(directory.profileBySiren("330703844")).thenReturn(Optional.of(openData));

        ExternalCompanySnapshot snap = new ExternalCompanySnapshot();
        snap.setId(5L);
        snap.setFreelanceId(10L);
        snap.setClientId(20L);
        snap.setSource("GLASSDOOR");
        snap.setOverallRating(new BigDecimal("3.0"));
        snap.setRecommendPercent(62);
        snap.setReviewCount(1400);
        snap.setSourceUrl("https://www.glassdoor.fr/Avis/Capgemini");
        snap.setCapturedAt(LocalDateTime.now());
        when(snapshots.findByFreelanceIdAndClientIdAndSource(10L, 20L, "GLASSDOOR")).thenReturn(Optional.of(snap));

        // 3 Indezy mission reviews averaging 4.5 vs 3.0 Glassdoor -> FREELANCE_HIGHER
        List<NetworkReview> missions = List.of(missionReview(1L, 5, 4, 5), missionReview(2L, 4, 5, 4), missionReview(3L, 5, 4, 5));
        when(reviews.findByCompanyKeyInAndStatusOrderByUpdatedAtDescIdDesc(
            List.of("siren:330703844", "name:capgemini"), NetworkReviewStatus.PUBLISHED)).thenReturn(missions);

        ExternalBenchmarksDtos.Benchmarks res = service.getBenchmarks(10L, 20L);
        assertThat(res.links()).hasSize(6);
        assertThat(res.links()).extracting(ExternalBenchmarksDtos.ExternalLink::code)
            .containsExactly("GLASSDOOR", "WTTJ", "CHOOSEMYCOMPANY", "LINKEDIN", "PAPPERS", "ANNUAIRE");
        assertThat(res.openData().egaproScore()).isEqualTo(91);
        assertThat(res.realityGap()).isNotNull();
        assertThat(res.realityGap().direction()).isEqualTo("FREELANCE_HIGHER");
        assertThat(res.realityGap().indezyReviewCount()).isEqualTo(3);
    }

    @Test
    void validatesSnapshotUrlSavesDeletesAndExports() {
        ExternalBenchmarksDtos.SnapshotRequest badUrl = new ExternalBenchmarksDtos.SnapshotRequest(
            "GLASSDOOR", new BigDecimal("3.8"), null, null, null, null, null, null, null, "javascript:alert(1)", null, null);
        assertThatThrownBy(() -> service.saveSnapshot(10L, 20L, badUrl)).isInstanceOf(InvalidStateException.class);

        when(directory.profileBySiren("330703844")).thenReturn(Optional.empty());
        when(snapshots.findByFreelanceIdAndClientIdAndSource(10L, 20L, "GLASSDOOR")).thenReturn(Optional.empty());
        ExternalBenchmarksDtos.SnapshotRequest ok = new ExternalBenchmarksDtos.SnapshotRequest(
            null, new BigDecimal("4.2"), new BigDecimal("4.0"), new BigDecimal("3.9"), new BigDecimal("3.7"),
            new BigDecimal("4.1"), 78, 82, 320, "https://www.glassdoor.fr/Avis/Acme", "Captured manually", null);
        service.saveSnapshot(10L, 20L, ok);
        verify(snapshots).saveAndFlush(any(ExternalCompanySnapshot.class));

        service.deleteSnapshot(10L, 20L, null);
        verify(snapshots).deleteByFreelanceIdAndClientIdAndSource(10L, 20L, "GLASSDOOR");

        when(clients.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getBenchmarks(10L, 999L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversExternalHigherAlignedUnderThresholdDeepLinksExportAndOwnershipGuards() {
        // Without SIREN: single nameKey lookup, EXTERNAL_HIGHER & ALIGNED reality gaps, <3 reviews returns null
        client.setSiren(null);
        client.setSiret(null);
        ExternalCompanySnapshot snap = new ExternalCompanySnapshot();
        snap.setId(6L);
        snap.setFreelanceId(10L);
        snap.setClientId(20L);
        snap.setSource("GLASSDOOR");
        snap.setOverallRating(new BigDecimal("4.6"));
        snap.setCapturedAt(LocalDateTime.now());
        when(snapshots.findByFreelanceIdAndClientIdAndSource(10L, 20L, "GLASSDOOR")).thenReturn(Optional.of(snap));

        // Only 2 mission reviews (+ 1 interview ignored) -> null reality gap
        NetworkReview iv = missionReview(4L, 5, 5, 5);
        iv.setTrack(NetworkReviewTrack.INTERVIEW);
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:capgemini", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(missionReview(1L, 3, 3, 3), missionReview(2L, 3, 3, 3), iv));
        assertThat(service.getBenchmarks(10L, 20L).realityGap()).isNull();

        // 3 mission reviews averaging 3.0 vs 4.6 Glassdoor -> EXTERNAL_HIGHER (includes null-rating review branch)
        NetworkReview sparse = new NetworkReview();
        sparse.setId(3L);
        sparse.setTrack(null);
        sparse.setStatus(NetworkReviewStatus.PUBLISHED);
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:capgemini", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(missionReview(1L, 3, 3, 3), missionReview(2L, 3, 3, 3), sparse));
        assertThat(service.getBenchmarks(10L, 20L).realityGap().direction()).isEqualTo("EXTERNAL_HIGHER");

        // ALIGNED when delta within +-0.6
        snap.setOverallRating(new BigDecimal("4.0"));
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:capgemini", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(missionReview(1L, 4, 4, 4), missionReview(2L, 4, 4, 4), missionReview(3L, 4, 4, 4)));
        assertThat(service.getBenchmarks(10L, 20L).realityGap().direction()).isEqualTo("ALIGNED");

        // Deep links without name / without SIREN, export, custom source, http:// URL, blank URL/notes, wrong freelance
        assertThat(ExternalBenchmarksService.buildDeepLinks(null, null)).isEmpty();
        assertThat(ExternalBenchmarksService.buildDeepLinks("Acme", null)).hasSize(6);
        assertThat(ExternalBenchmarksService.buildDeepLinks("", "330703844")).hasSize(2);

        when(snapshots.findByFreelanceIdOrderByCapturedAtDescIdDesc(10L)).thenReturn(List.of(snap));
        assertThat(service.exportForWorkspace(10L)).hasSize(1);

        when(snapshots.findByFreelanceIdAndClientIdAndSource(10L, 20L, "WTTJ")).thenReturn(Optional.empty());
        service.saveSnapshot(10L, 20L, new ExternalBenchmarksDtos.SnapshotRequest(
            "wttj", new BigDecimal("4.0"), null, null, null, null, null, null, null, "http://example.com", "  ", null));
        service.deleteSnapshot(10L, 20L, "wttj");
        verify(snapshots).deleteByFreelanceIdAndClientIdAndSource(10L, 20L, "WTTJ");

        assertThatThrownBy(() -> service.getBenchmarks(999L, 20L)).isInstanceOf(ResourceNotFoundException.class);
        client.setFreelance(null);
        assertThatThrownBy(() -> service.getBenchmarks(10L, 20L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversBlankSourceNullUrlNullSnapshotRatingAndBlankCompanyNameWithSiren() {
        // Blank source defaults to GLASSDOOR on save & delete; null & blank sourceUrl allowed
        when(snapshots.findByFreelanceIdAndClientIdAndSource(10L, 20L, "GLASSDOOR")).thenReturn(Optional.empty());
        when(directory.profileBySiren("330703844")).thenReturn(Optional.empty());
        service.saveSnapshot(10L, 20L, new ExternalBenchmarksDtos.SnapshotRequest(
            "   ", null, null, null, null, null, null, null, null, null, null, null));
        service.saveSnapshot(10L, 20L, new ExternalBenchmarksDtos.SnapshotRequest(
            "   ", null, null, null, null, null, null, null, null, "   ", null, null));
        service.deleteSnapshot(10L, 20L, "   ");
        verify(snapshots).deleteByFreelanceIdAndClientIdAndSource(10L, 20L, "GLASSDOOR");

        // Snapshot with null overallRating skips reality gap
        ExternalCompanySnapshot nullRating = new ExternalCompanySnapshot();
        nullRating.setId(9L);
        nullRating.setSource("GLASSDOOR");
        nullRating.setOverallRating(null);
        when(snapshots.findByFreelanceIdAndClientIdAndSource(10L, 20L, "GLASSDOOR")).thenReturn(Optional.of(nullRating));
        assertThat(service.getBenchmarks(10L, 20L).realityGap()).isNull();

        // Client with SIREN and blank/null companyName falls back to single SIREN key lookup
        ExternalCompanySnapshot rated = new ExternalCompanySnapshot();
        rated.setId(10L);
        rated.setSource("GLASSDOOR");
        rated.setOverallRating(new BigDecimal("4.0"));
        when(snapshots.findByFreelanceIdAndClientIdAndSource(10L, 20L, "GLASSDOOR")).thenReturn(Optional.of(rated));
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("siren:330703844", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(missionReview(1L, 4, 4, 4), missionReview(2L, 4, 4, 4), missionReview(3L, 4, 4, 4)));
        client.setCompanyName("   ");
        assertThat(service.getBenchmarks(10L, 20L).realityGap().direction()).isEqualTo("ALIGNED");
        client.setCompanyName(null);
        assertThat(service.getBenchmarks(10L, 20L).realityGap().direction()).isEqualTo("ALIGNED");
    }

    private static NetworkReview missionReview(Long id, int pay, int proc, int rate) {
        NetworkReview r = new NetworkReview();
        r.setId(id);
        r.setAuthorId(100L + id);
        r.setTrack(NetworkReviewTrack.MISSION);
        r.setPaymentRating(pay);
        r.setProcessRating(proc);
        r.setRateRating(rate);
        r.setStatus(NetworkReviewStatus.PUBLISHED);
        return r;
    }
}
