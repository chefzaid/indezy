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
}
