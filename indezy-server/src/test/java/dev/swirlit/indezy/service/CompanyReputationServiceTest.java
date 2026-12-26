package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CompanyDto;
import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.ExternalBenchmarksDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.NetworkReviewVote;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ReviewTrend;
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

    @Test
    void coversTrendsTjmBracketsVotesProfileFallbacksExistingCrmAndFilters() {
        // 5 mission reviews (3 recent high + 2 older low -> IMPROVING trend + >=5 TJM brackets) + interview with unknown tag
        NetworkReview r1 = missionReview(1L, "siren:552100554", "Acme Client", NetworkReviewKind.CLIENT, 5, 5);
        r1.setTjmBracket("650-750");
        r1.setUpdatedAt(LocalDateTime.now().minusMonths(1));
        NetworkReview r2 = missionReview(2L, "siren:552100554", "Acme Client", NetworkReviewKind.CLIENT, 5, 5);
        r2.setTjmBracket("650-750");
        r2.setUpdatedAt(null);
        r2.setCreatedAt(LocalDateTime.now().minusMonths(2));
        NetworkReview r3 = missionReview(3L, "siren:552100554", "Acme Client", NetworkReviewKind.CLIENT, 5, 5);
        r3.setTjmBracket("750-850");
        r3.setUpdatedAt(LocalDateTime.now().minusMonths(3));
        NetworkReview r4 = missionReview(4L, "siren:552100554", "Acme Client", NetworkReviewKind.CLIENT, 2, 2);
        r4.setProcessRating(2);
        r4.setTjmBracket("550-650");
        r4.setUpdatedAt(LocalDateTime.now().minusMonths(18));
        NetworkReview r5 = missionReview(5L, "siren:552100554", "Acme Client", NetworkReviewKind.CLIENT, 2, 2);
        r5.setProcessRating(2);
        r5.setTjmBracket("550-650");
        r5.setUpdatedAt(LocalDateTime.now().minusMonths(20));

        NetworkReview ivOnly = interviewReview(6L, "name:onlyiv", "OnlyIv", "FAST_AND_RESPECTFUL,BOGUS_TAG");
        ivOnly.setCommunicationRating(null);
        ivOnly.setTechnicalRelevanceRating(null);
        when(reviews.findByStatusOrderByUpdatedAtDescIdDesc(NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(r1, r2, r3, r4, r5, ivOnly));

        NetworkReviewVote v1 = new NetworkReviewVote();
        v1.setReviewId(1L);
        v1.setUserId(7L);
        NetworkReviewVote v2 = new NetworkReviewVote();
        v2.setReviewId(1L);
        v2.setUserId(99L);
        when(votes.findByReviewIdIn(any())).thenReturn(List.of(v1, v2));

        // Existing CRM clients matched by SIREN and by folded name
        Client crmSiren = new Client();
        crmSiren.setId(50L);
        crmSiren.setCompanyName("Acme Client");
        crmSiren.setSiren("552100554");
        Client crmName = new Client();
        crmName.setId(51L);
        crmName.setCompanyName("OnlyIv");
        when(clients.findByFreelanceId(10L)).thenReturn(List.of(crmSiren, crmName));

        CompanyReputationDtos.CompanyProfile prof = service.profile(7L, 10L, "siren:552100554");
        assertThat(prof.trend()).isNotNull();
        assertThat(prof.trend().direction()).isEqualTo(ReviewTrend.IMPROVING);
        assertThat(prof.tjmBrackets()).isNotEmpty();
        assertThat(prof.reviews().getFirst().helpfulCount()).isEqualTo(2L);
        assertThat(prof.reviews().getFirst().helpfulVotedByMe()).isTrue();
        assertThat(prof.summary().inMyCrm()).isTrue();

        // Profile fallback for unknown SIREN found in openData, unknown name:* key, and invalid key 404
        when(directory.profileBySiren("111222333")).thenReturn(Optional.of(
            new ExternalBenchmarksDtos.OpenDataProfile("111222333", null, null, null, null, null, null, List.of(), null, false, false, null, null)));
        assertThat(service.profile(7L, 10L, "siren:111222333").summary().companyName()).isEqualTo("111222333");
        assertThat(service.profile(7L, 10L, "name:unknownco").summary().companyName()).isEqualTo("unknownco");
        assertThatThrownBy(() -> service.profile(7L, 10L, "badkey")).isInstanceOf(ResourceNotFoundException.class);

        // Search by SIREN, interview-only minRating filter, and directory null-dto skip
        when(directory.search("552100554")).thenReturn(List.of(
            new CompanyDto(null, "Skip", null, null, null, null, null, null, false),
            new CompanyDto("552100554", "Acme Client", null, null, null, null, null, null, false)));
        assertThat(service.search(7L, 10L, "552100554", null, null, null, false)).hasSize(1);
        assertThat(service.search(7L, 10L, "onlyiv", null, 1.0, null, true)).hasSize(1);

        // Lookup by folded name fallback + existing CRM idempotency + ESN scorecard only
        assertThat(service.lookup(7L, 10L, "Acme Client", null)).isNotNull();
        assertThat(service.lookup(7L, 10L, "FastESN", null)).isNotNull();
        assertThat(service.lookup(7L, 10L, "NonExistent", null)).isNull();

        CompanyReputationDtos.AddToCrmResponse existingRes = service.addToCrm(7L, 10L,
            new CompanyReputationDtos.AddToCrmRequest("Acme Client", "552100554", NetworkReviewKind.ESN, " ", " 1 rue "));
        assertThat(existingRes.created()).isFalse();
        assertThat(existingRes.clientId()).isEqualTo(50L);
        assertThat(CompanyReputationService.normalizedOfferKey("Capgemini")).isNotBlank();
    }

    @Test
    void coversDecliningStableTrendsSparseRatingsFiltersAndWorkspaceMissing() {
        // Declining trend (2 recent low + 2 older high), plus null-track review, null ratings, and ESN without enough reviews
        NetworkReview low1 = missionReview(11L, "name:decl", "DeclCo", NetworkReviewKind.CLIENT, 2, 2);
        low1.setProcessRating(2);
        low1.setUpdatedAt(LocalDateTime.now().minusMonths(1));
        NetworkReview low2 = missionReview(12L, "name:decl", "DeclCo", NetworkReviewKind.CLIENT, 2, 2);
        low2.setProcessRating(2);
        low2.setTrack(null);
        low2.setUpdatedAt(null);
        low2.setCreatedAt(null);
        NetworkReview hi1 = missionReview(13L, "name:decl", "DeclCo", NetworkReviewKind.CLIENT, 5, 5);
        hi1.setUpdatedAt(LocalDateTime.now().minusMonths(16));
        NetworkReview hi2 = missionReview(14L, "name:decl", "DeclCo", NetworkReviewKind.CLIENT, 5, 5);
        hi2.setUpdatedAt(LocalDateTime.now().minusMonths(20));

        // Stable trend on another company
        NetworkReview st1 = missionReview(21L, "name:stab", "StabCo", NetworkReviewKind.ESN, 4, 4);
        st1.setProcessRating(4);
        st1.setUpdatedAt(LocalDateTime.now().minusMonths(1));
        NetworkReview st2 = missionReview(22L, "name:stab", "StabCo", NetworkReviewKind.ESN, 4, 4);
        st2.setProcessRating(4);
        st2.setUpdatedAt(LocalDateTime.now().minusMonths(2));
        NetworkReview st3 = missionReview(23L, "name:stab", "StabCo", NetworkReviewKind.ESN, 4, 4);
        st3.setProcessRating(4);
        st3.setUpdatedAt(LocalDateTime.now().minusMonths(18));
        NetworkReview st4 = missionReview(24L, "name:stab", "StabCo", NetworkReviewKind.ESN, 4, 4);
        st4.setProcessRating(4);
        st4.setUpdatedAt(LocalDateTime.now().minusMonths(20));

        // Sparse review with null ratings and blank kind
        NetworkReview sparse = new NetworkReview();
        sparse.setId(30L);
        sparse.setAuthorId(300L);
        sparse.setCompanyKey("name:sparse");
        sparse.setCompanyName("SparseCo");
        sparse.setKind(null);
        sparse.setTrack(NetworkReviewTrack.MISSION);
        sparse.setProcessRating(3);
        sparse.setRateRating(3);
        sparse.setText("Basic review.");
        sparse.setStatus(NetworkReviewStatus.PUBLISHED);

        when(reviews.findByStatusOrderByUpdatedAtDescIdDesc(NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(low1, low2, hi1, hi2, st1, st2, st3, st4, sparse));

        assertThat(service.profile(7L, 10L, "name:decl").trend().direction()).isEqualTo(ReviewTrend.DECLINING);
        assertThat(service.profile(7L, 10L, "name:stab").trend().direction()).isEqualTo(ReviewTrend.STABLE);

        // Filters excluding by minRating, maxPaymentDays, kind, and query
        assertThat(service.search(7L, 10L, "decl", NetworkReviewKind.CLIENT, 4.9, null, true)).isEmpty();
        assertThat(service.search(7L, 10L, null, null, null, 10, false)).isEmpty();
        assertThat(service.search(7L, 10L, "stab", NetworkReviewKind.CLIENT, null, null, true)).isEmpty();

        // Add to CRM matched by folded name (without SIREN), and missing workspace throws 404
        Client byName = new Client();
        byName.setId(60L);
        byName.setCompanyName("DeclCo");
        when(clients.findByFreelanceId(10L)).thenReturn(List.of(byName));
        assertThat(service.addToCrm(7L, 10L,
            new CompanyReputationDtos.AddToCrmRequest("DeclCo", null, null, null, null)).created()).isFalse();

        when(freelances.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.addToCrm(7L, 999L,
            new CompanyReputationDtos.AddToCrmRequest("FreshCo", null, NetworkReviewKind.CLIENT, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversRemainingSearchLeaderboardsProfileLookupAndScoreBranches() {
        // Build reviews covering null ratings on mission & interview, blank companyName, blank tjmBracket, null review id, blank tags
        NetworkReview sparseMission = new NetworkReview();
        sparseMission.setId(null);
        sparseMission.setAuthorId(7L);
        sparseMission.setCompanyKey("siren:444555666");
        sparseMission.setCompanyName("SparseClient");
        sparseMission.setKind(NetworkReviewKind.CLIENT);
        sparseMission.setTrack(NetworkReviewTrack.MISSION);
        sparseMission.setProcessRating(3);
        sparseMission.setRateRating(3);
        sparseMission.setTjmBracket("   ");
        sparseMission.setStatus(NetworkReviewStatus.PUBLISHED);

        NetworkReview unrated1 = new NetworkReview();
        unrated1.setId(60L);
        unrated1.setAuthorId(8L);
        unrated1.setCompanyKey("name:unratedclient");
        unrated1.setCompanyName("UnratedClient");
        unrated1.setKind(NetworkReviewKind.CLIENT);
        unrated1.setTrack(NetworkReviewTrack.MISSION);
        unrated1.setStatus(NetworkReviewStatus.PUBLISHED);

        NetworkReview unrated2 = new NetworkReview();
        unrated2.setId(601L);
        unrated2.setAuthorId(9L);
        unrated2.setCompanyKey("name:unratedclient");
        unrated2.setCompanyName("UnratedClient");
        unrated2.setKind(NetworkReviewKind.CLIENT);
        unrated2.setTrack(NetworkReviewTrack.MISSION);
        unrated2.setStatus(NetworkReviewStatus.PUBLISHED);

        NetworkReview blankNameRev = missionReview(61L, "name:blank", "   ", NetworkReviewKind.ESN, 4, 4);
        blankNameRev.setRateRating(null);
        NetworkReview blankNameRev2 = missionReview(62L, "name:blank", "   ", NetworkReviewKind.ESN, 4, 4);
        blankNameRev2.setRateRating(null);

        NetworkReview sparseIv = new NetworkReview();
        sparseIv.setId(63L);
        sparseIv.setAuthorId(77L);
        sparseIv.setCompanyKey("name:ivlow");
        sparseIv.setCompanyName("IvLow");
        sparseIv.setKind(NetworkReviewKind.ESN);
        sparseIv.setTrack(NetworkReviewTrack.INTERVIEW);
        sparseIv.setProcessRating(null);
        sparseIv.setRateRating(null);
        sparseIv.setCommunicationRating(2);
        sparseIv.setTechnicalRelevanceRating(2);
        sparseIv.setProcessTags("   ");
        sparseIv.setStatus(NetworkReviewStatus.PUBLISHED);

        when(reviews.findByStatusOrderByUpdatedAtDescIdDesc(NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(sparseMission, unrated1, unrated2, blankNameRev, blankNameRev2, sparseIv));

        // ESN scorecard with blank name (skipped) + unmatched ESN (created as 0-review aggregate)
        when(esnScorecards.board(7L)).thenReturn(new EsnScorecardService.Board(List.of(
            new EsnScorecardService.Figures("   ", 5, 5, 10, 10, 12, 15, 1, 30, true),
            new EsnScorecardService.Figures("ZeroRevESN", 5, 5, 10, 10, 12, 15, 1, 30, true)
        ), 5, true));

        // Directory returns DTO with null name (skipped) and DTO with new SIREN matching existing nameKey "name:ivlow"
        when(directory.search("ivlow")).thenReturn(List.of(
            new CompanyDto("777888999", null, null, null, null, null, null, null, false),
            new CompanyDto("888999000", "IvLow", null, null, null, null, null, null, false)
        ));

        // CRM index with blank company name + SIREN client not matching query
        Client blankCrm = new Client();
        blankCrm.setId(91L);
        blankCrm.setCompanyName("   ");
        Client otherSiren = new Client();
        otherSiren.setId(92L);
        otherSiren.setCompanyName("Other");
        otherSiren.setSiren("111000222");
        when(clients.findByFreelanceId(10L)).thenReturn(List.of(blankCrm, otherSiren));

        // Search filters: minRating rejects 0-review ZeroRevESN & low IvLow; query matching companyKey; SIREN mismatch
        assertThat(service.search(7L, 10L, "ivlow", null, 4.0, null, false)).isEmpty();
        assertThat(service.search(7L, 10L, "zerorevesn", null, 3.0, null, false)).isEmpty();
        assertThat(service.search(7L, 10L, "siren", null, null, null, false)).hasSize(1);
        assertThat(service.search(7L, 10L, "zzzzz", null, null, null, false)).isEmpty();

        // Leaderboards with single-mission client & ESN with null rateAverage
        CompanyReputationDtos.Leaderboards lb = service.leaderboards(7L, 10L);
        assertThat(lb.topRatedClients()).isEmpty();
        assertThat(lb.mostTransparentEsns()).isEmpty();

        // Lookup edge cases: blank name, unknown SIREN with null/blank name
        assertThat(service.lookup(7L, 10L, "   ", null)).isNull();
        assertThat(service.lookup(7L, 10L, null, "999999999")).isNull();
        assertThat(service.lookup(7L, 10L, "   ", "999999999")).isNull();

        // Profile edge cases: null key, "name:" too short, openData with non-null name, existing agg with empty openData
        assertThatThrownBy(() -> service.profile(7L, 10L, null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.profile(7L, 10L, "name:")).isInstanceOf(ResourceNotFoundException.class);
        when(directory.profileBySiren("444555666")).thenReturn(Optional.empty());
        assertThat(service.profile(7L, 10L, "siren:444555666").openData()).isNull();
        when(directory.profileBySiren("777666555")).thenReturn(Optional.of(
            new ExternalBenchmarksDtos.OpenDataProfile("777666555", "NamedCorp", null, null, null, null, null,
                List.of(), null, false, false, null, null)));
        assertThat(service.profile(7L, 10L, "siren:777666555").summary().companyName()).isEqualTo("NamedCorp");

        // addToCrm creating a NEW ESN with blank city & non-blank address
        Freelance fl = new Freelance();
        fl.setId(10L);
        when(freelances.findById(10L)).thenReturn(Optional.of(fl));
        when(clients.save(any(Client.class))).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(95L);
            return c;
        });
        CompanyReputationDtos.AddToCrmResponse esnRes = service.addToCrm(7L, 10L,
            new CompanyReputationDtos.AddToCrmRequest("BrandNewESN", "777666555", NetworkReviewKind.ESN, "   ", " 10 rue Paix "));
        assertThat(esnRes.created()).isTrue();
    }

    @Test
    void coversTieBreakerNullOverallWithReviewsOnlyLookupNullNameMixedProfileAndCityAddressCrm() {
        // Two companies with equal reviewCount=1: one interview-only (missionOverall==null), one mission-only (missionOverall!=null, null processRating)
        NetworkReview ivOnly = interviewReview(71L, "name:tieiv", "TieIv", "GHOSTING");
        NetworkReview missOnly = missionReview(72L, "name:tiemiss", "TieMiss", NetworkReviewKind.CLIENT, 4, 4);
        missOnly.setProcessRating(null);
        // Mixed company with BOTH mission & interview reviews for profile() filter branches
        NetworkReview mixM = missionReview(73L, "siren:552100554", "MixCo", NetworkReviewKind.CLIENT, 5, 5);
        NetworkReview mixI = interviewReview(74L, "siren:552100554", "MixCo", "FAST_AND_RESPECTFUL");
        when(reviews.findByStatusOrderByUpdatedAtDescIdDesc(NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(ivOnly, missOnly, mixM, mixI));
        when(esnScorecards.board(7L)).thenReturn(new EsnScorecardService.Board(List.of(
            new EsnScorecardService.Figures("ZeroRevEsn", 5, 5, 10, 10, 12, 15, 1, 30, true)), 5, true));
        when(clients.findByFreelanceId(10L)).thenReturn(List.of());

        // withReviewsOnly=true filters out ZeroRevEsn (reviewCount==0); tie-breaker compares missionOverall null vs non-null
        List<CompanyReputationDtos.CompanySummary> found = service.search(7L, 10L, null, null, null, null, true);
        assertThat(found).hasSize(3);
        assertThat(found).extracting(CompanyReputationDtos.CompanySummary::companyName)
            .doesNotContain("ZeroRevEsn");

        // lookup: null name + null siren -> null; matching SIREN with non-blank name -> found != null skips name fallback
        assertThat(service.lookup(7L, 10L, null, null)).isNull();
        assertThat(service.lookup(7L, 10L, "MixCo", "552100554")).isNotNull();

        // profile on company having BOTH MISSION and INTERVIEW reviews
        when(directory.profileBySiren("552100554")).thenReturn(Optional.empty());
        when(votes.findByReviewIdIn(any())).thenReturn(List.of());
        CompanyReputationDtos.CompanyProfile mixedProfile = service.profile(7L, 10L, "siren:552100554");
        assertThat(mixedProfile.summary().missionCount()).isEqualTo(1);
        assertThat(mixedProfile.summary().interviewCount()).isEqualTo(1);

        // addToCrm with non-blank city & blank address
        Freelance fl = new Freelance();
        fl.setId(10L);
        when(freelances.findById(10L)).thenReturn(Optional.of(fl));
        when(clients.save(any(Client.class))).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(96L);
            return c;
        });
        assertThat(service.addToCrm(7L, 10L,
            new CompanyReputationDtos.AddToCrmRequest("CityOnlyCo", null, NetworkReviewKind.CLIENT, " Lyon ", "   ")).created())
            .isTrue();
        assertThat(service.addToCrm(7L, 10L,
            new CompanyReputationDtos.AddToCrmRequest("BlankCityCo", null, NetworkReviewKind.CLIENT, "   ", null)).created())
            .isTrue();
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
