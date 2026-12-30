package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A member's About section and the missions they won, as their page shows them to another member. */
class NetworkAboutServiceTest {

    private final NetworkService network = mock(NetworkService.class);
    private final NetworkFollowService follows = mock(NetworkFollowService.class);
    private final NetworkMemberRepository members = mock(NetworkMemberRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final NetworkAboutService service = new NetworkAboutService(network, follows, members, users, freelances, projects);
    private final NetworkMember viewer = member(1L);
    private final NetworkMember alice = member(2L);

    private static NetworkMember member(Long userId) {
        NetworkMember member = new NetworkMember();
        member.setUserId(userId);
        return member;
    }

    private static Project won(String role, String stack, LocalDate start) {
        Project project = new Project();
        project.setStatus(ProjectStatus.WON);
        project.setRole(role);
        project.setTechStack(stack);
        project.setStartDate(start);
        project.setDurationInMonths(6);
        return project;
    }

    @BeforeEach
    void setUp() {
        when(network.requireMember(1L)).thenReturn(viewer);
        when(network.requireMember(2L)).thenReturn(alice);
        when(follows.visible(viewer, "alice")).thenReturn(alice);
        when(follows.locked(1L)).thenReturn(Set.of());
        User user = new User();
        user.setEmail("alice@example.com");
        when(users.findById(2L)).thenReturn(Optional.of(user));
        Freelance workspace = new Freelance();
        workspace.setId(20L);
        when(freelances.findByEmail("alice@example.com")).thenReturn(Optional.of(workspace));
    }

    @Test
    void savesTheAboutSectionABlankOneCleared() {
        when(members.saveAndFlush(alice)).thenReturn(alice);
        service.save(2L, new NetworkDtos.About("  Lead Java à Lyon  ", true));
        assertThat(alice.getAbout()).isEqualTo("Lead Java à Lyon");
        assertThat(service.mine(2L)).isEqualTo(new NetworkDtos.About("Lead Java à Lyon", true));

        service.save(2L, new NetworkDtos.About("   ", false));
        assertThat(alice.getAbout()).isNull();
        service.save(2L, new NetworkDtos.About(null, false));
        assertThat(service.mine(2L)).isEqualTo(new NetworkDtos.About(null, false));
        verify(members, times(3)).saveAndFlush(alice);
    }

    @Test
    void listsTheTenLatestWonMissionsWithTheirStackWhenShown() {
        alice.setAbout("Lead Java");
        alice.setShowMissions(true);
        List<Project> won = new ArrayList<>();
        for (int month = 1; month <= 12; month++) {
            won.add(won("Mission " + month, "Java, Kafka", LocalDate.of(2025, month, 1)));
        }
        won.add(won("Sans date", "Java", null));
        won.add(won("Lead Kafka", " Java ; Kafka,Java, , Spring, AWS, Docker, K8s, Go, Rust, Scala", LocalDate.of(2026, 3, 2)));
        when(projects.findByFreelanceIdAndStatus(20L, ProjectStatus.WON)).thenReturn(won);

        NetworkDtos.MemberAbout about = service.of(1L, "alice");

        assertThat(about.about()).isEqualTo("Lead Java");
        // The latest first, ten at most, those without a start left out.
        assertThat(about.missions()).hasSize(10).extracting(NetworkDtos.PastMission::role).startsWith("Lead Kafka", "Mission 12")
            .doesNotContain("Sans date", "Mission 1", "Mission 2");
        // Each skill once, eight at most, split on commas and semicolons.
        assertThat(about.missions().get(0).stack()).containsExactly("Java", "Kafka", "Spring", "AWS", "Docker", "K8s", "Go", "Rust");
        assertThat(about.missions().get(0).end()).isEqualTo(LocalDate.of(2026, 9, 1));
    }

    @Test
    void showsNoMissionWhenHiddenOrWithoutAWorkspaceAndNothingOfALockedCard() {
        alice.setAbout("Lead Java");
        assertThat(service.of(1L, "alice")).isEqualTo(new NetworkDtos.MemberAbout("Lead Java", List.of()));

        alice.setShowMissions(true);
        when(freelances.findByEmail(any())).thenReturn(Optional.empty());
        assertThat(service.of(1L, "alice").missions()).isEmpty();

        when(follows.locked(1L)).thenReturn(Set.of(2L));
        assertThat(service.of(1L, "alice")).isEqualTo(new NetworkDtos.MemberAbout(null, List.of()));
    }
}
