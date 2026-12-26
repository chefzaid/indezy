package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.RateRegion;
import dev.swirlit.indezy.model.enums.Seniority;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RateBenchmarkServiceTest {

    @Test
    void placesAMissionByItsWorkModeAndPostalCode() {
        Project project = new Project();
        project.setWorkMode(WorkMode.REMOTE);
        assertThat(RateBenchmarkService.region(project)).isEqualTo(RateRegion.REMOTE);
        project.setWorkMode(WorkMode.HYBRID);
        project.setWorkAddress("Tour First, 92400 Courbevoie");
        assertThat(RateBenchmarkService.region(project)).isEqualTo(RateRegion.ILE_DE_FRANCE);
        project.setWorkAddress("12 quai de Saône 69002 Lyon");
        assertThat(RateBenchmarkService.region(project)).isEqualTo(RateRegion.REGIONS);
        project.setWorkAddress(null);
        Client client = new Client();
        client.setCity("Paris");
        project.setClient(client);
        assertThat(RateBenchmarkService.region(project)).isEqualTo(RateRegion.ILE_DE_FRANCE);
        client.setCity("Nantes");
        assertThat(RateBenchmarkService.region(project)).isNull();
    }

    @Test
    void readsTheSeniorityOnASkillFromItsYears() {
        User user = new User();
        SkillDetail java = new SkillDetail();
        java.setYears(9);
        SkillDetail go = new SkillDetail();
        go.setYears(1);
        user.setSkills(List.of("Java", "Go"));
        user.setSkillDetails(Map.of("Java", java, "Go", go));
        assertThat(RateBenchmarkService.seniority(user, "java")).isEqualTo(Seniority.SENIOR);
        assertThat(RateBenchmarkService.seniority(user, "Go")).isEqualTo(Seniority.JUNIOR);
        assertThat(RateBenchmarkService.seniority(user, "Rust")).isNull();
    }

    @Test
    void takesTheNearestRankPercentiles() {
        List<Integer> rates = List.of(500, 600, 650, 700, 800);
        assertThat(RateBenchmarkService.percentile(rates, 0.5)).isEqualTo(650);
        assertThat(RateBenchmarkService.percentile(rates, 0.25)).isEqualTo(600);
        assertThat(RateBenchmarkService.percentile(rates, 0.75)).isEqualTo(700);
    }

    private static User sharing(long id) {
        User user = new User();
        user.setId(id);
        user.setEmail("member" + id + "@example.com");
        return user;
    }

    @Test
    void keepsTheMembersRatesAWhileButLeavesOutAtOnceOneWhoStoppedSharing() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        RateBenchmarkService service = new RateBenchmarkService(mock(NetworkService.class), users, freelances, projects,
            Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC));
        User alice = sharing(1);
        User bob = sharing(2);
        when(users.findByShareRatesTrue()).thenReturn(List.of(alice, bob));
        when(users.sharingRates()).thenReturn(List.of(1L, 2L));
        Freelance aliceWs = new Freelance();
        aliceWs.setId(10L);
        aliceWs.setEmail(alice.getEmail());
        Freelance bobWs = new Freelance();
        bobWs.setId(20L);
        bobWs.setEmail(bob.getEmail());
        when(freelances.findByEmailIn(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(List.of(aliceWs, bobWs));
        Project wonAlice = new Project();
        wonAlice.setFreelance(aliceWs);
        wonAlice.setStatus(ProjectStatus.WON);
        wonAlice.setDailyRate(650);
        wonAlice.setStartDate(LocalDate.of(2026, 3, 1));
        wonAlice.setTechStack("Java, Kafka");
        Project wonBob = new Project();
        wonBob.setFreelance(bobWs);
        wonBob.setStatus(ProjectStatus.WON);
        wonBob.setDailyRate(650);
        wonBob.setStartDate(LocalDate.of(2026, 3, 1));
        wonBob.setTechStack("Java, Kafka");
        when(projects.findByFreelanceIdInAndStatus(org.mockito.ArgumentMatchers.anyCollection(),
            org.mockito.ArgumentMatchers.eq(ProjectStatus.WON))).thenReturn(List.of(wonAlice, wonBob));

        assertThat(service.points()).extracting(RateBenchmarkService.Point::userId).containsExactlyInAnyOrder(1L, 1L, 2L, 2L);
        // Bob stops sharing: out at once, though the missions are not read again.
        when(users.sharingRates()).thenReturn(List.of(1L));
        assertThat(service.points()).extracting(RateBenchmarkService.Point::userId).containsOnly(1L);
        verify(projects, times(1)).findByFreelanceIdInAndStatus(org.mockito.ArgumentMatchers.anyCollection(),
            org.mockito.ArgumentMatchers.eq(ProjectStatus.WON));
    }

    @Test
    void coversFigureSkillsThresholdsSeniorityBandsEmptySharingAndInvalidProjectFilters() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        RateBenchmarkService emptyService = new RateBenchmarkService(mock(NetworkService.class), users, freelances, projects,
            Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC));

        // Confirmed & Expert seniority bands
        User expertUser = sharing(99);
        SkillDetail confirmed = new SkillDetail();
        confirmed.setYears(5);
        SkillDetail expert = new SkillDetail();
        expert.setYears(16);
        expertUser.setSkills(List.of("Kotlin", "Rust"));
        expertUser.setSkillDetails(Map.of("Kotlin", confirmed, "Rust", expert));
        assertThat(RateBenchmarkService.seniority(expertUser, "Kotlin")).isEqualTo(Seniority.CONFIRMED);
        assertThat(RateBenchmarkService.seniority(expertUser, "Rust")).isEqualTo(Seniority.EXPERT);

        // No active sharing users -> empty points
        when(users.findByShareRatesTrue()).thenReturn(List.of());
        when(users.sharingRates()).thenReturn(List.of());
        assertThat(emptyService.points()).isEmpty();
        assertThat(emptyService.figure(1L, "Java", null, null).median()).isNull();
        assertThat(emptyService.skills(1L).skills()).isEmpty();

        // Active sharing users with no matching freelances -> empty points
        RateBenchmarkService noWs = new RateBenchmarkService(mock(NetworkService.class), users, freelances, projects,
            Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC));
        User u1 = sharing(1);
        when(users.findByShareRatesTrue()).thenReturn(List.of(u1));
        when(freelances.findByEmailIn(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(List.of());
        assertThat(noWs.points()).isEmpty();
    }

    @Test
    void computesThresholdSkillsAndFiguresWhileSkippingMalformedOrStaleProjects() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        SkillDetail confirmed = new SkillDetail();
        confirmed.setYears(5);

        // Full 5-freelancer benchmark hitting threshold + filters + merge latest + skipped malformed projects
        RateBenchmarkService full = new RateBenchmarkService(mock(NetworkService.class), users, freelances, projects,
            Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC));
        List<User> fiveUsers = List.of(sharing(1), sharing(2), sharing(3), sharing(4), sharing(5), sharing(6));
        fiveUsers.get(0).setSkills(List.of("Java"));
        fiveUsers.get(0).setSkillDetails(Map.of("Java", confirmed));
        when(users.findByShareRatesTrue()).thenReturn(fiveUsers);
        when(users.sharingRates()).thenReturn(List.of(1L, 2L, 3L, 4L, 5L));
        when(users.findById(1L)).thenReturn(java.util.Optional.of(fiveUsers.get(0)));
        List<Freelance> fiveWs = new java.util.ArrayList<>();
        List<Project> wonList = new java.util.ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            Freelance ws = new Freelance();
            ws.setId((long) i * 10);
            ws.setEmail("member" + i + "@example.com");
            fiveWs.add(ws);
            Project older = new Project();
            older.setFreelance(ws);
            older.setStatus(ProjectStatus.WON);
            older.setDailyRate(500);
            older.setStartDate(LocalDate.of(2025, 6, 1));
            older.setTechStack("Java, , ");
            older.setWorkMode(WorkMode.REMOTE);
            Project newer = new Project();
            newer.setFreelance(ws);
            newer.setStatus(ProjectStatus.WON);
            newer.setDailyRate(600 + i * 20);
            newer.setCreatedAt(java.time.LocalDateTime.of(2026, 6, 1, 9, 0));
            newer.setTechStack(i == 1 ? "Java, Rust" : "Java");
            newer.setWorkMode(WorkMode.REMOTE);
            wonList.add(older);
            wonList.add(newer);
        }
        // Extra skipped projects: null freelance, non-WON, null/zero rate, null date, stale date, null techStack
        Project nullFl = new Project();
        Project notWon = new Project();
        notWon.setFreelance(fiveWs.get(0));
        notWon.setStatus(ProjectStatus.LOST);
        Project nullRate = new Project();
        nullRate.setFreelance(fiveWs.get(0));
        nullRate.setStatus(ProjectStatus.WON);
        nullRate.setDailyRate(null);
        Project zeroRate = new Project();
        zeroRate.setFreelance(fiveWs.get(0));
        zeroRate.setStatus(ProjectStatus.WON);
        zeroRate.setDailyRate(0);
        Project noDate = new Project();
        noDate.setFreelance(fiveWs.get(0));
        noDate.setStatus(ProjectStatus.WON);
        noDate.setDailyRate(600);
        Project stale = new Project();
        stale.setFreelance(fiveWs.get(0));
        stale.setStatus(ProjectStatus.WON);
        stale.setDailyRate(600);
        stale.setStartDate(LocalDate.of(2020, 1, 1));
        Project noStack = new Project();
        noStack.setFreelance(fiveWs.get(0));
        noStack.setStatus(ProjectStatus.WON);
        noStack.setDailyRate(600);
        noStack.setStartDate(LocalDate.of(2026, 5, 1));
        wonList.addAll(List.of(nullFl, notWon, nullRate, zeroRate, noDate, stale, noStack));

        when(freelances.findByEmailIn(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(fiveWs);
        when(projects.findByFreelanceIdInAndStatus(org.mockito.ArgumentMatchers.anyCollection(),
            org.mockito.ArgumentMatchers.eq(ProjectStatus.WON))).thenReturn(wonList);

        assertThat(full.skills(1L).skills()).singleElement().satisfies(s -> assertThat(s.freelancers()).isEqualTo(5));
        assertThat(full.figure(1L, "Java", null, RateRegion.REMOTE).median()).isEqualTo(660);
        assertThat(full.figure(1L, "Java", Seniority.CONFIRMED, RateRegion.REMOTE).freelancers()).isEqualTo(1);
    }
}
