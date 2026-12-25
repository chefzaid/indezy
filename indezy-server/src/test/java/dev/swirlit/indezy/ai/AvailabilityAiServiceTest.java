package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AvailabilityAiServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 22);

    private static Project mission(ProjectStatus status, LocalDate start, int months) {
        Project project = new Project();
        project.setStatus(status);
        project.setStartDate(start);
        project.setDurationInMonths(months);
        return project;
    }

    @Test
    void announcesTheDayAfterTheRunningMissionEnds() {
        // Ends on 2027-01-31: available on 2027-02-01; a lost one and a past one do not count.
        assertThat(AvailabilityAiService.availableFrom(List.of(mission(ProjectStatus.WON, LocalDate.of(2026, 11, 1), 3),
            mission(ProjectStatus.LOST, LocalDate.of(2026, 11, 1), 12), mission(ProjectStatus.WON, LocalDate.of(2025, 1, 1), 2)),
            LocalDate.of(2027, 6, 1), TODAY)).isEqualTo(LocalDate.of(2027, 2, 1));
        assertThat(AvailabilityAiService.availableFrom(List.of(), LocalDate.of(2027, 3, 1), TODAY)).isEqualTo(LocalDate.of(2027, 3, 1));
        assertThat(AvailabilityAiService.availableFrom(List.of(), LocalDate.of(2026, 1, 1), TODAY)).isEqualTo(TODAY);
        assertThat(AvailabilityAiService.availableFrom(List.of(), null, TODAY)).isEqualTo(TODAY);
    }

    @Test
    void tellsTheProfile() {
        User user = new User();
        user.setSkills(new ArrayList<>(List.of("Java")));
        user.setPosition("Architecte Java");
        user.setCity("Lyon");
        assertThat(AvailabilityAiService.context(user, LocalDate.of(2027, 2, 1), DocumentLanguage.EN)).contains("Answer in English",
            "Available from: 2027-02-01", "Position: Architecte Java", "Skills: Java", "Based in: Lyon");

        // French context with skill years present and null years, plus archived mission ignored and draft truncation
        dev.swirlit.indezy.model.SkillDetail javaDetail = new dev.swirlit.indezy.model.SkillDetail();
        javaDetail.setYears(10);
        dev.swirlit.indezy.model.SkillDetail noYears = new dev.swirlit.indezy.model.SkillDetail();
        user.setSkills(new ArrayList<>(List.of("Java", "Kafka", "Docker")));
        user.setSkillDetails(java.util.Map.of("Java", javaDetail, "Kafka", noYears));
        assertThat(AvailabilityAiService.context(user, TODAY, DocumentLanguage.FR))
            .contains("Answer in French", "Java (10 years)", "Kafka", "Docker");

        Project archived = mission(ProjectStatus.WON, LocalDate.of(2026, 11, 1), 6);
        archived.setArchivedAt(java.time.LocalDateTime.of(2026, 11, 10, 9, 0));
        assertThat(AvailabilityAiService.availableFrom(List.of(archived), null, TODAY)).isEqualTo(TODAY);

        AiService ai = org.mockito.Mockito.mock(AiService.class);
        dev.swirlit.indezy.repository.UserRepository users = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        dev.swirlit.indezy.repository.FreelanceRepository freelances = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        dev.swirlit.indezy.repository.ProjectRepository projects = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        AvailabilityAiService service = new AvailabilityAiService(ai, dev.swirlit.indezy.service.Transactions.inline(), users, freelances, projects,
            java.time.Clock.fixed(java.time.Instant.parse("2026-11-22T10:00:00Z"), java.time.ZoneOffset.UTC));

        dev.swirlit.indezy.model.Freelance fl = new dev.swirlit.indezy.model.Freelance();
        fl.setId(2L);
        org.mockito.Mockito.when(users.findById(1L)).thenReturn(java.util.Optional.of(user));
        org.mockito.Mockito.when(freelances.findById(2L)).thenReturn(java.util.Optional.of(fl));
        org.mockito.Mockito.when(projects.findByFreelanceId(2L)).thenReturn(List.of());
        org.mockito.Mockito.when(ai.structured(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(AiFeature.MESSAGE),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.eq(AvailabilityAiService.Answer.class),
            org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(
                new AvailabilityAiService.Answer(" LinkedIn post ", "Short network"),
                new AvailabilityAiService.Answer("Post", "x".repeat(AvailabilityAiService.NETWORK_MAX + 100)));

        AvailabilityAiService.Announcement shortAnn = service.draft(1L, 2L, DocumentLanguage.FR);
        assertThat(shortAnn.linkedin()).isEqualTo("LinkedIn post");
        assertThat(shortAnn.network()).isEqualTo("Short network");

        AvailabilityAiService.Announcement longAnn = service.draft(1L, 2L, DocumentLanguage.EN);
        assertThat(longAnn.network()).hasSize(AvailabilityAiService.NETWORK_MAX);
    }
}
