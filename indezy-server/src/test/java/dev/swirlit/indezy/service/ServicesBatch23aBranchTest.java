package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.SourceDto;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.SourceMapper;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.NetworkFollowRequest;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.LoginFailureRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkFollowRequestRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.OfferPublisherBlockRepository;
import dev.swirlit.indezy.repository.PipelineTemplateRepository;
import dev.swirlit.indezy.repository.ProfileCvRepository;
import dev.swirlit.indezy.repository.ProjectAttachmentRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SeasonRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServicesBatch23aBranchTest {

    private static final Instant NOW = Instant.parse("2026-10-20T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void coversSchedulersImportBuilderLoginAttemptsAndNetworkFileLinks() {
        ProjectArchivingService archiving = mock(ProjectArchivingService.class);
        ProjectArchivingScheduler archScheduler = new ProjectArchivingScheduler(archiving);
        archScheduler.setClock(null);
        archScheduler.setClock(CLOCK);
        archScheduler.archiveIdle();
        verify(archiving).archiveIdle(any(), any());

        ContactRetentionService retention = mock(ContactRetentionService.class);
        ContactRetentionScheduler retScheduler = new ContactRetentionScheduler(retention);
        retScheduler.setClock(null);
        retScheduler.setClock(CLOCK);
        retScheduler.anonymizeDormant();
        verify(retention).anonymizeDormant(any());

        ImportSectionBuilder builder = new ImportSectionBuilder(WorkspaceImportReport.Kind.CLIENTS);
        builder.add(null);
        builder.add("   ");
        for (int i = 0; i < WorkspaceImportReport.ITEMS_MAX + 5; i++) {
            builder.add("Item " + i);
        }
        WorkspaceImportReport.Section section = builder.build();
        assertThat(section.items()).hasSize(WorkspaceImportReport.ITEMS_MAX);
        assertThat(section.items().getFirst().label()).isEqualTo("—");

        LoginFailureRepository failures = mock(LoginFailureRepository.class);
        LoginAttemptService attempts = new LoginAttemptService(failures, CLOCK);
        when(failures.forgetEndedBefore(NOW)).thenReturn(0, 3);
        attempts.forgetEnded();
        attempts.forgetEnded();
        assertThat(attempts.isBlocked(null)).isFalse();

        assertThat(new NetworkFileLinks(null, "jwt-sec").url(1L, "file", NOW)).contains("/public/network-files/1/");
        assertThat(new NetworkFileLinks("   ", "jwt-sec").url(1L, "file", NOW)).contains("/public/network-files/1/");
        assertThat(new NetworkFileLinks("enc-sec", "jwt-sec").url(1L, "file", NOW)).contains("/public/network-files/1/");
    }

    @Test
    void coversAccessGuardSourceServiceProfileCvAndNetworkServices() throws Exception {
        // AccessGuard.requireClients with null element and empty collection
        CurrentWorkspaceResolver resolver = mock(CurrentWorkspaceResolver.class);
        ClientRepository clients = mock(ClientRepository.class);
        when(resolver.currentFreelanceId()).thenReturn(Optional.of(10L));
        AccessGuard guard = new AccessGuard(resolver, mock(ProjectRepository.class), clients,
            mock(ContactRepository.class), mock(SourceRepository.class), mock(InterviewStepRepository.class),
            mock(SeasonRepository.class), mock(PipelineTemplateRepository.class), mock(ProjectAttachmentRepository.class));
        assertThatThrownBy(() -> guard.requireClients(Arrays.asList(1L, null)))
            .isInstanceOf(ResourceNotFoundException.class);
        guard.requireClients(List.of());
        verify(clients, never()).findOwnerFreelanceIds(any());

        // SourceService.requireUniqueName with blank name
        SourceRepository sources = mock(SourceRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        SourceMapper sourceMapper = mock(SourceMapper.class);
        SourceService sourceService = new SourceService(sources, mock(ProjectRepository.class), freelances, sourceMapper);
        Freelance fl = new Freelance();
        fl.setId(10L);
        when(freelances.findById(10L)).thenReturn(Optional.of(fl));
        when(sourceMapper.toEntity(any())).thenReturn(new Source());
        when(sources.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(sourceMapper.toDto(any())).thenReturn(new SourceDto());
        SourceDto blankSource = new SourceDto();
        blankSource.setFreelanceId(10L);
        blankSource.setName("   ");
        assertThat(sourceService.create(blankSource)).isNotNull();

        // ProfileCvService: non-CV image format rejected + blank/null filename default
        ProfileCvService cvService = new ProfileCvService(mock(ProfileCvRepository.class), mock(MalwareScanner.class), Transactions.inline());
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", png);
        assertThatThrownBy(() -> cvService.keep(10L, null, png.toByteArray())).isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> cvService.keep(10L, "   ", png.toByteArray())).isInstanceOf(FieldRejectedException.class);

        // NetworkFollowRequestService: filters out blocked requesters and blocked targets
        NetworkService network = mock(NetworkService.class);
        NetworkFollowRequestRepository reqRepo = mock(NetworkFollowRequestRepository.class);
        NetworkRestrictionRepository restrictions = mock(NetworkRestrictionRepository.class);
        NetworkFollowRequestService followReqs = new NetworkFollowRequestService(
            network, mock(NetworkMemberRepository.class), mock(NetworkFollowRepository.class),
            reqRepo, restrictions, mock(NetworkNotificationService.class));
        NetworkFollowRequest blockedIn = new NetworkFollowRequest();
        blockedIn.setRequesterId(2L);
        blockedIn.setMemberId(1L);
        NetworkFollowRequest blockedOut = new NetworkFollowRequest();
        blockedOut.setRequesterId(1L);
        blockedOut.setMemberId(3L);
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L, 3L));
        when(reqRepo.findByMemberIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(blockedIn));
        when(reqRepo.findByRequesterIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(blockedOut));
        when(network.activeCards(anyList())).thenReturn(Map.of());
        assertThat(followReqs.requests(1L)).isEmpty();
        assertThat(followReqs.sent(1L)).isEmpty();
    }

    @Test
    void coversNetworkAboutAndOfferPublisherInsightBranches() {
        // NetworkAboutService: WON mission without startDate skipped; WON mission with null techStack included
        NetworkService network = mock(NetworkService.class);
        NetworkFollowService follows = mock(NetworkFollowService.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        NetworkAboutService aboutService = new NetworkAboutService(network, follows, members, users, freelances, projects);

        NetworkMember alice = new NetworkMember();
        alice.setUserId(1L);
        alice.setShowMissions(true);
        User u = new User();
        u.setId(1L);
        u.setEmail("a@ex.com");
        Freelance fl = new Freelance();
        fl.setId(10L);
        Project wonNoStart = new Project();
        wonNoStart.setStatus(ProjectStatus.WON);
        wonNoStart.setStartDate(null);
        Project wonNullStack = new Project();
        wonNullStack.setStatus(ProjectStatus.WON);
        wonNullStack.setRole("Lead Java");
        wonNullStack.setStartDate(LocalDate.of(2026, 1, 1));
        wonNullStack.setTechStack(null);
        Project nonWon = new Project();
        nonWon.setStatus(ProjectStatus.INTERVIEW);
        nonWon.setStartDate(LocalDate.of(2026, 2, 1));

        when(network.requireMember(1L)).thenReturn(alice);
        when(follows.visible(alice, "alice")).thenReturn(alice);
        when(follows.locked(1L)).thenReturn(Set.of());
        when(users.findById(1L)).thenReturn(Optional.of(u));
        when(freelances.findByEmail("a@ex.com")).thenReturn(Optional.of(fl));
        when(projects.findByFreelanceIdAndStatus(10L, ProjectStatus.WON)).thenReturn(List.of(wonNoStart, wonNullStack, nonWon));
        NetworkDtos.MemberAbout res = aboutService.of(1L, "alice");
        assertThat(res.missions()).singleElement().satisfies(m -> assertThat(m.stack()).isEmpty());

        // OfferPublisherInsightService: future expiry kept, past expiry dropped, FORFAIT excluded from daily rates
        JobOfferRepository offers = mock(JobOfferRepository.class);
        ClientRepository clients = mock(ClientRepository.class);
        OfferPublisherBlockRepository blocks = mock(OfferPublisherBlockRepository.class);
        OfferPublisherInsightService insights = new OfferPublisherInsightService(offers, clients, blocks, CLOCK);

        JobOffer futureForfait = new JobOffer();
        futureForfait.setId(1L);
        futureForfait.setSite(OfferSite.CODEUR);
        futureForfait.setCompany("Acme ESN");
        futureForfait.setPricingKind(OfferPricingKind.FORFAIT);
        futureForfait.setRateMin(500);
        futureForfait.setPublishedAt(NOW.minusSeconds(3600));
        futureForfait.setExpiresAt(NOW.plusSeconds(3600));

        JobOffer expiredRegie = new JobOffer();
        expiredRegie.setId(2L);
        expiredRegie.setSite(OfferSite.FREE_WORK);
        expiredRegie.setCompany("Acme ESN");
        expiredRegie.setPricingKind(OfferPricingKind.REGIE);
        expiredRegie.setPublishedAt(NOW.minusSeconds(7200));
        expiredRegie.setExpiresAt(NOW.minusSeconds(60));

        when(offers.findByCompanyKeyOrderByPublishedAtDesc("acme esn")).thenReturn(List.of(futureForfait, expiredRegie));
        when(clients.findByFreelanceId(10L)).thenReturn(List.of());
        when(blocks.findByFreelanceIdAndPublisherKey(10L, "acme esn")).thenReturn(Optional.empty());

        var dto = insights.insights(10L, "Acme ESN");
        assertThat(dto.openMissions()).isEqualTo(1);
        assertThat(dto.medianRate()).isNull();
    }
}
