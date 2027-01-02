package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkMissionTake;
import dev.swirlit.indezy.model.NetworkOpportunityCard;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkPostDetails;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Season;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMissionTakeRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkPipelineServiceTest {

    @Mock
    private NetworkPostService posts;
    @Mock
    private NetworkService network;
    @Mock
    private ProjectService projects;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private NetworkMissionTakeRepository takes;
    @Mock
    private NetworkMemberRepository members;
    @Mock
    private UserRepository users;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private ClientRepository clients;
    @Mock
    private SourceRepository sources;
    @Mock
    private SeasonService seasonService;

    private NetworkPipelineService service;
    private User readerUser;
    private Freelance freelance;

    @BeforeEach
    void setUp() {
        service = new NetworkPipelineService(posts, network, projects, projectRepository, takes, members,
            users, freelances, clients, sources);
        readerUser = new User();
        readerUser.setId(1L);
        readerUser.setEmail("me@example.com");
        freelance = new Freelance();
        freelance.setId(10L);
        freelance.setEmail("me@example.com");
    }

    @Test
    void derivesWorkModeFromWeeklyAndMonthlyRemoteDays() {
        assertThat(NetworkPipelineService.workModeFromWeekly(null)).isNull();
        assertThat(NetworkPipelineService.workModeFromWeekly(0)).isEqualTo(WorkMode.ONSITE);
        assertThat(NetworkPipelineService.workModeFromWeekly(2)).isEqualTo(WorkMode.HYBRID);
        assertThat(NetworkPipelineService.workModeFromWeekly(5)).isEqualTo(WorkMode.REMOTE);

        assertThat(NetworkPipelineService.workModeFromMonthly(null)).isNull();
        assertThat(NetworkPipelineService.workModeFromMonthly(0)).isEqualTo(WorkMode.ONSITE);
        assertThat(NetworkPipelineService.workModeFromMonthly(8)).isEqualTo(WorkMode.HYBRID);
        assertThat(NetworkPipelineService.workModeFromMonthly(20)).isEqualTo(WorkMode.REMOTE);
    }

    @Test
    void cleansCommaSeparatedTechStacks() {
        assertThat(NetworkPipelineService.cleanStack(null)).isNull();
        assertThat(NetworkPipelineService.cleanStack("   ")).isNull();
        assertThat(NetworkPipelineService.cleanStack(" , , ")).isNull();
        assertThat(NetworkPipelineService.cleanStack("Java,  Spring Boot , , Kafka ")).isEqualTo("Java, Spring Boot, Kafka");
    }

    @Test
    void takeValidatesGuardsAndCreatesProjectWithRateClientSourceAndSeason() {
        NetworkPost nonMission = new NetworkPost();
        nonMission.setKind(NetworkPostKind.POST);
        when(posts.readable(1L, 100L)).thenReturn(nonMission);
        assertThatThrownBy(() -> service.take(1L, 100L, true)).isInstanceOf(InvalidStateException.class);

        NetworkPost noDetails = new NetworkPost();
        noDetails.setKind(NetworkPostKind.MISSION);
        when(posts.readable(1L, 101L)).thenReturn(noDetails);
        assertThatThrownBy(() -> service.take(1L, 101L, true)).isInstanceOf(InvalidStateException.class);

        NetworkPost own = new NetworkPost();
        own.setKind(NetworkPostKind.MISSION);
        own.setAuthorId(1L);
        own.setDetails(new NetworkPostDetails());
        when(posts.readable(1L, 102L)).thenReturn(own);
        assertThatThrownBy(() -> service.take(1L, 102L, true)).isInstanceOf(InvalidStateException.class);

        NetworkPost mission = new NetworkPost();
        mission.setId(103L);
        mission.setKind(NetworkPostKind.MISSION);
        mission.setAuthorId(2L);
        mission.setText("Great Java role");
        NetworkPostDetails d = new NetworkPostDetails();
        d.setRole("Lead Java");
        d.setRateMax(750);
        d.setRemoteDays(3);
        d.setCity("Lyon");
        d.setClient("Acme");
        d.setStack("Java, Spring");
        d.setStart(LocalDate.of(2026, 9, 1));
        mission.setDetails(d);
        when(posts.readable(1L, 103L)).thenReturn(mission);

        NetworkMissionTake existing = new NetworkMissionTake();
        existing.setProjectId(50L);
        when(takes.findByPostIdAndUserId(103L, 1L)).thenReturn(Optional.of(existing));
        when(projectRepository.existsById(50L)).thenReturn(true);
        assertThatThrownBy(() -> service.take(1L, 103L, true)).isInstanceOf(InvalidStateException.class);

        // Earlier take whose project was deleted -> re-taken; client/source created; season assigned
        when(projectRepository.existsById(50L)).thenReturn(false);
        when(users.findById(1L)).thenReturn(Optional.of(readerUser));
        when(freelances.findByEmail("me@example.com")).thenReturn(Optional.of(freelance));
        NetworkMember author = new NetworkMember();
        author.setHandle("alice");
        when(members.findByUserId(2L)).thenReturn(Optional.of(author));
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(10L, "Acme")).thenReturn(Optional.empty());
        when(clients.save(any())).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(200L);
            return c;
        });
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(10L, "Indezy @alice")).thenReturn(Optional.empty());
        when(sources.save(any())).thenAnswer(inv -> {
            Source s = inv.getArgument(0);
            s.setId(300L);
            return s;
        });
        Season season = new Season();
        season.setId(7L);
        service.setSeasonService(seasonService);
        when(seasonService.findCurrentSeason(10L)).thenReturn(Optional.of(season));
        ProjectDto createdDto = new ProjectDto();
        createdDto.setId(60L);
        when(projects.create(any())).thenReturn(createdDto);

        ProjectDto res = service.take(1L, 103L, true);
        assertThat(res.getId()).isEqualTo(60L);
        ArgumentCaptor<ProjectDto> cap = ArgumentCaptor.forClass(ProjectDto.class);
        verify(projects).create(cap.capture());
        assertThat(cap.getValue().getDailyRate()).isEqualTo(750);
        assertThat(cap.getValue().getSeasonId()).isEqualTo(7L);
        assertThat(cap.getValue().getWorkMode()).isEqualTo(WorkMode.HYBRID);
        verify(takes).saveAndFlush(existing);

        // Fallback branches: rateMin -> targetDailyRate -> 0, null remoteDays, null client/city, existing client/source
        d.setRateMax(null);
        d.setRateMin(650);
        d.setRemoteDays(null);
        d.setClient(null);
        d.setCity(null);
        when(takes.findByPostIdAndUserId(103L, 1L)).thenReturn(Optional.empty());
        Client conf = new Client();
        conf.setId(201L);
        Source src = new Source();
        src.setId(301L);
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(10L, NetworkPipelineService.CONFIDENTIAL_CLIENT))
            .thenReturn(Optional.of(conf));
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(10L, "Indezy @alice")).thenReturn(Optional.of(src));
        service.take(1L, 103L, false);

        d.setRateMin(null);
        when(freelances.findTargetDailyRate(10L)).thenReturn(Optional.of(700));
        service.take(1L, 103L, false);
    }

    @Test
    void cardTakeCardAndTakersCoverOwnershipFallbacksAndLists() {
        // Missing workspace throws
        when(users.findById(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.card(1L, 1L)).isInstanceOf(InvalidStateException.class);

        when(users.findById(1L)).thenReturn(Optional.of(readerUser));
        when(freelances.findByEmail("me@example.com")).thenReturn(Optional.of(freelance));

        // card: missing project, null freelance, wrong freelance -> 404
        when(projectRepository.findById(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.card(1L, 1L)).isInstanceOf(ResourceNotFoundException.class);
        Project noOwner = new Project();
        when(projectRepository.findById(2L)).thenReturn(Optional.of(noOwner));
        assertThatThrownBy(() -> service.card(1L, 2L)).isInstanceOf(ResourceNotFoundException.class);
        Freelance other = new Freelance();
        other.setId(99L);
        Project wrongOwner = new Project();
        wrongOwner.setFreelance(other);
        when(projectRepository.findById(3L)).thenReturn(Optional.of(wrongOwner));
        assertThatThrownBy(() -> service.card(1L, 3L)).isInstanceOf(ResourceNotFoundException.class);

        // card: workAddress set, then null workAddress with client city, then null client
        Project p = new Project();
        p.setFreelance(freelance);
        p.setRole("Staff");
        p.setDailyRate(720);
        p.setWorkAddress("Paris");
        when(projectRepository.findById(4L)).thenReturn(Optional.of(p));
        assertThat(service.card(1L, 4L).getCity()).isEqualTo("Paris");

        p.setWorkAddress(null);
        Client c = new Client();
        c.setCity("Bordeaux");
        p.setClient(c);
        assertThat(service.card(1L, 4L).getCity()).isEqualTo("Bordeaux");

        p.setClient(null);
        assertThat(service.card(1L, 4L).getCity()).isNull();

        // takeCard: already taken throws; deleted project re-taken; null dailyRate & null city fallback to "France"
        NetworkOpportunityCard opp = new NetworkOpportunityCard();
        opp.setRole("Architect");
        opp.setTakenProjectId(80L);
        when(projectRepository.existsById(80L)).thenReturn(true);
        assertThatThrownBy(() -> service.takeCard(1L, opp, 2L)).isInstanceOf(InvalidStateException.class);

        when(projectRepository.existsById(80L)).thenReturn(false);
        when(members.findByUserId(2L)).thenReturn(Optional.empty());
        when(freelances.findTargetDailyRate(10L)).thenReturn(Optional.empty());
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(10L, NetworkPipelineService.CONFIDENTIAL_CLIENT))
            .thenReturn(Optional.empty());
        when(clients.save(any())).thenAnswer(inv -> {
            Client saved = inv.getArgument(0);
            saved.setId(205L);
            return saved;
        });
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(10L, "Indezy @member")).thenReturn(Optional.empty());
        when(sources.save(any())).thenAnswer(inv -> {
            Source saved = inv.getArgument(0);
            saved.setId(305L);
            return saved;
        });
        ProjectDto taken = new ProjectDto();
        taken.setId(81L);
        when(projects.create(any())).thenReturn(taken);

        assertThat(service.takeCard(1L, opp, 2L).getId()).isEqualTo(81L);
        assertThat(opp.getTakenProjectId()).isEqualTo(81L);

        // takeCard with explicit dailyRate
        opp.setTakenProjectId(null);
        opp.setDailyRate(680);
        assertThat(service.takeCard(1L, opp, 2L).getId()).isEqualTo(81L);

        // takers: non-author throws, empty takers returns empty, active takers returns live cards
        NetworkPost otherPost = new NetworkPost();
        otherPost.setAuthorId(99L);
        when(posts.readable(1L, 500L)).thenReturn(otherPost);
        assertThatThrownBy(() -> service.takers(1L, 500L)).isInstanceOf(ResourceNotFoundException.class);

        NetworkPost myPost = new NetworkPost();
        myPost.setAuthorId(1L);
        when(posts.readable(1L, 501L)).thenReturn(myPost);
        when(takes.findByPostIdAndNamedTrueOrderByCreatedAtAsc(501L)).thenReturn(List.of());
        assertThat(service.takers(1L, 501L)).isEmpty();

        NetworkMissionTake t1 = new NetworkMissionTake();
        t1.setUserId(2L);
        NetworkMissionTake t2 = new NetworkMissionTake();
        t2.setUserId(3L);
        when(takes.findByPostIdAndNamedTrueOrderByCreatedAtAsc(501L)).thenReturn(List.of(t1, t2));
        NetworkMember m2 = new NetworkMember();
        m2.setUserId(2L);
        when(members.findByUserIdInAndActiveTrue(List.of(2L, 3L))).thenReturn(List.of(m2));
        NetworkDtos.MemberCard m2Card = new NetworkDtos.MemberCard("alice", "Alice", "D", null, null, List.of(), null,
            false, null, null, List.of(), false);
        when(network.liveCards(List.of(m2))).thenReturn(Map.of(2L, m2Card));
        assertThat(service.takers(1L, 501L)).containsExactly(m2Card);
    }
}
