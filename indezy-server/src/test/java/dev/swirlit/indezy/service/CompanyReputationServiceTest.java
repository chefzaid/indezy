package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CompanyDto;
import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.ExternalBenchmarksDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CompanyReputationServiceTest {

    private final NetworkService network = mock(NetworkService.class);
    private final NetworkReviewRepository reviews = mock(NetworkReviewRepository.class);
    private final NetworkReviewVoteRepository votes = mock(NetworkReviewVoteRepository.class);
    private final EsnScorecardService esnScorecards = mock(EsnScorecardService.class);
    private final CompanyDirectory directory = mock(CompanyDirectory.class);
    private final ClientRepository clients = mock(ClientRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final CompanyReputationService service = new CompanyReputationService(
        network, reviews, votes, esnScorecards, directory, clients, freelances);

    @BeforeEach
    void setUp() {
        when(esnScorecards.board(7L)).thenReturn(new EsnScorecardService.Board(List.of(
            new EsnScorecardService.Figures("FastESN", 6, 5, 40, 12, 14, 18, 2, 28, true)
        ), 5, true));
        when(clients.findByFreelanceId(10L)).thenReturn(List.of());
        when(votes.findByReviewIdIn(any())).thenReturn(List.of());
    }

    @Test
    void searchesCombinesDirectoryComputesLeaderboardsProfileAndAddToCrm() {
        NetworkReview m1 = missionReview(1L, "siren:552100554", "Acme Client", NetworkReviewKind.CLIENT, 5, 5);
        NetworkReview m2 = missionReview(2L, "siren:552100554", "Acme Client", NetworkReviewKind.CLIENT, 4, 5);
        NetworkReview esn1 = missionReview(3L, "name:fastesn", "FastESN", NetworkReviewKind.ESN, 5, 5);
        NetworkReview esn2 = missionReview(4L, "name:fastesn", "FastESN", NetworkReviewKind.ESN, 5, 5);
        NetworkReview iv1 = interviewReview(5L, "name:ghostco", "GhostCo", "GHOSTING,PHANTOM_MISSION");
        when(reviews.findByStatusOrderByUpdatedAtDescIdDesc(NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(m1, m2, esn1, esn2, iv1));
        when(directory.search("newcorp")).thenReturn(List.of(
            new CompanyDto("999888777", "NewCorp SAS", "1 rue A", "75001", "Paris", "62.01Z", "SAS", "FR12999888777", false)
        ));

        // Search all + directory fallback
        assertThat(service.search(7L, 10L, "newcorp", null, null, null, false))
            .extracting(CompanyReputationDtos.CompanySummary::companyKey)
            .containsExactly("siren:999888777");
        assertThat(service.search(7L, 10L, null, NetworkReviewKind.ESN, 4.0, 35, true))
            .extracting(CompanyReputationDtos.CompanySummary::companyName)
            .containsExactly("FastESN");

        // Leaderboards
        CompanyReputationDtos.Leaderboards lb = service.leaderboards(7L, 10L);
        assertThat(lb.fastestPaying()).extracting(CompanyReputationDtos.CompanySummary::companyName).containsExactly("FastESN");
        assertThat(lb.topRatedClients()).extracting(CompanyReputationDtos.CompanySummary::companyName).containsExactly("Acme Client");
        assertThat(lb.mostTransparentEsns()).extracting(CompanyReputationDtos.CompanySummary::companyName).containsExactly("FastESN");
        assertThat(lb.redFlagWatchlist()).extracting(CompanyReputationDtos.CompanySummary::companyName).containsExactly("GhostCo");

        // Lookup by SIREN and by name
        assertThat(service.lookup(7L, 10L, null, "552100554").companyName()).isEqualTo("Acme Client");
        assertThat(service.lookup(7L, 10L, "FastESN", null).paymentDays()).isEqualTo(28);
        assertThat(service.lookup(7L, 10L, null, null)).isNull();

        // Full 360° profile with INSEE open data
        when(directory.profileBySiren("552100554")).thenReturn(Optional.of(
            new ExternalBenchmarksDtos.OpenDataProfile("552100554", "Acme Client", "32", "250–499 salariés",
                "2010-01-01", "62.01Z", "SAS", List.of("1486"), "Syntec", false, false, 90, 2025)));
        CompanyReputationDtos.CompanyProfile prof = service.profile(7L, 10L, "siren:552100554");
        assertThat(prof.summary().missionCount()).isEqualTo(2);
        assertThat(prof.openData().egaproScore()).isEqualTo(90);
        assertThat(prof.externalLinks()).isNotEmpty();
        assertThatThrownBy(() -> service.profile(7L, 10L, "  ")).isInstanceOf(ResourceNotFoundException.class);

        // 1-click Add to CRM (creates new client)
        Freelance fl = new Freelance();
        fl.setId(10L);
        when(freelances.findById(10L)).thenReturn(Optional.of(fl));
        when(clients.save(any(Client.class))).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(88L);
            return c;
        });
        CompanyReputationDtos.AddToCrmResponse added = service.addToCrm(7L, 10L,
            new CompanyReputationDtos.AddToCrmRequest("Acme Client", "552100554", NetworkReviewKind.CLIENT, "Paris", null));
        assertThat(added.created()).isTrue();
        assertThat(added.clientId()).isEqualTo(88L);
    }

    private static NetworkReview missionReview(Long id, String key, String name, NetworkReviewKind kind, int pay, int rate) {
        NetworkReview r = new NetworkReview();
        r.setId(id);
        r.setAuthorId(100L + id);
        r.setCompanyKey(key);
        r.setCompanyName(name);
        r.setKind(kind);
        r.setTrack(NetworkReviewTrack.MISSION);
        r.setPaymentRating(pay);
        r.setProcessRating(5);
        r.setRateRating(rate);
        r.setWouldWorkAgain(true);
        r.setText("Solid experience overall.");
        r.setStatus(NetworkReviewStatus.PUBLISHED);
        r.setUpdatedAt(LocalDateTime.now().minusDays(5));
        return r;
    }

    private static NetworkReview interviewReview(Long id, String key, String name, String tags) {
        NetworkReview r = new NetworkReview();
        r.setId(id);
        r.setAuthorId(200L + id);
        r.setCompanyKey(key);
        r.setCompanyName(name);
        r.setKind(NetworkReviewKind.ESN);
        r.setTrack(NetworkReviewTrack.INTERVIEW);
        r.setProcessRating(1);
        r.setRateRating(2);
        r.setCommunicationRating(1);
        r.setTechnicalRelevanceRating(2);
        r.setProcessTags(tags);
        r.setText("No reply after 3 rounds.");
        r.setStatus(NetworkReviewStatus.PUBLISHED);
        r.setUpdatedAt(LocalDateTime.now().minusDays(2));
        return r;
    }
}
