package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ProjectBulkUpdateRequest;
import dev.swirlit.indezy.dto.ProjectBulkUpdateRequest.Action;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Season;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.RefusedBy;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SeasonRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProjectBulkServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-16T10:00:00Z");

    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private SourceRepository sourceRepository;
    @Mock
    private ProjectService projectService;
    @Mock
    private SeasonRepository seasonRepository;

    private ProjectBulkService service;

    @BeforeEach
    void setUp() {
        service = new ProjectBulkService(projectRepository, sourceRepository, projectService);
        service.setClock(null);
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static Project project(Long id, ProjectStatus status, String stack, LocalDateTime archivedAt) {
        Project p = new Project();
        p.setId(id);
        p.setStatus(status);
        p.setTechStack(stack);
        p.setArchivedAt(archivedAt);
        return p;
    }

    @Test
    void validatesRequiredArgumentsAndDeletesEachUniqueId() {
        assertThatThrownBy(() -> service.apply(new ProjectBulkUpdateRequest(List.of(1L), Action.STATUS, null, null, null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.apply(new ProjectBulkUpdateRequest(List.of(1L), Action.SOURCE, null, null, null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.apply(new ProjectBulkUpdateRequest(List.of(1L), Action.TAG, null, null, null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.apply(new ProjectBulkUpdateRequest(List.of(1L), Action.TAG, null, null, null, null, "  ", null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.apply(new ProjectBulkUpdateRequest(List.of(1L), Action.TAG, null, null, null, null, "Java,Go", null)))
            .isInstanceOf(IllegalArgumentException.class);

        assertThat(service.apply(new ProjectBulkUpdateRequest(List.of(1L, 2L, 1L), Action.DELETE, null, null, null, null, null, null)))
            .isEqualTo(2);
        verify(projectService).delete(1L);
        verify(projectService).delete(2L);
    }

    @Test
    void appliesStatusSourceSeasonArchiveAndRestore() {
        Project p1 = project(1L, ProjectStatus.CONTACT, "Java", null);
        Project p2 = project(2L, ProjectStatus.INTERVIEW, "Spring", LocalDateTime.of(2026, 1, 1, 10, 0));
        when(projectRepository.findAllById(List.of(1L, 2L))).thenReturn(List.of(p1, p2));

        // STATUS
        assertThat(service.apply(new ProjectBulkUpdateRequest(
            List.of(1L, 2L), Action.STATUS, ProjectStatus.LOST, RefusedBy.RECRUITER, LostReason.RATE_TOO_LOW, null, null, null))).isEqualTo(2);
        assertThat(p1.getStatus()).isEqualTo(ProjectStatus.LOST);
        assertThat(p1.getLostReason()).isEqualTo(LostReason.RATE_TOO_LOW);
        verify(projectService).publishStatusChange(p1, ProjectStatus.CONTACT);

        // SOURCE: missing throws, present updates
        when(sourceRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.apply(new ProjectBulkUpdateRequest(
            List.of(1L), Action.SOURCE, null, null, null, 99L, null, null))).isInstanceOf(ResourceNotFoundException.class);
        Source src = new Source();
        src.setId(5L);
        when(sourceRepository.findById(5L)).thenReturn(Optional.of(src));
        service.apply(new ProjectBulkUpdateRequest(List.of(1L, 2L), Action.SOURCE, null, null, null, 5L, null, null));
        assertThat(p1.getSource()).isSameAs(src);

        // SEASON: seasonRepository == null sets null; null seasonId clears; missing throws; present assigns
        service.apply(new ProjectBulkUpdateRequest(List.of(1L, 2L), Action.SEASON, null, null, null, null, null, 7L));
        assertThat(p1.getSeason()).isNull();
        service.setSeasonRepository(seasonRepository);
        when(seasonRepository.findById(88L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.apply(new ProjectBulkUpdateRequest(
            List.of(1L), Action.SEASON, null, null, null, null, null, 88L))).isInstanceOf(ResourceNotFoundException.class);
        Season season = new Season();
        season.setId(7L);
        when(seasonRepository.findById(7L)).thenReturn(Optional.of(season));
        service.apply(new ProjectBulkUpdateRequest(List.of(1L, 2L), Action.SEASON, null, null, null, null, null, 7L));
        assertThat(p1.getSeason()).isSameAs(season);
        service.apply(new ProjectBulkUpdateRequest(List.of(1L, 2L), Action.SEASON, null, null, null, null, null, null));
        assertThat(p1.getSeason()).isNull();

        // ARCHIVE preserves existing archivedAt, sets null ones; RESTORE clears both
        LocalDateTime originalArchived = p2.getArchivedAt();
        service.apply(new ProjectBulkUpdateRequest(List.of(1L, 2L), Action.ARCHIVE, null, null, null, null, null, null));
        assertThat(p1.getArchivedAt()).isNotNull();
        assertThat(p2.getArchivedAt()).isEqualTo(originalArchived);
        service.apply(new ProjectBulkUpdateRequest(List.of(1L, 2L), Action.RESTORE, null, null, null, null, null, null));
        assertThat(p1.getArchivedAt()).isNull();
        assertThat(p2.getArchivedAt()).isNull();
    }

    @Test
    void addsTagSkippingAliasesAndOversizedStacks() {
        Project empty = project(1L, ProjectStatus.CONTACT, null, null);
        Project hasAlias = project(2L, ProjectStatus.CONTACT, "Kubernetes, Java", null);
        Project tooLong = project(3L, ProjectStatus.CONTACT, "a".repeat(Project.TECH_STACK_MAX - 1), null);
        when(projectRepository.findAllById(any())).thenReturn(List.of(empty, hasAlias, tooLong));

        assertThat(service.apply(new ProjectBulkUpdateRequest(
            List.of(1L, 2L, 3L), Action.TAG, null, null, null, null, " k8s ", null))).isEqualTo(1);
        assertThat(empty.getTechStack()).isEqualTo("k8s");
        assertThat(hasAlias.getTechStack()).isEqualTo("Kubernetes, Java");
        assertThat(tooLong.getTechStack()).hasSize(Project.TECH_STACK_MAX - 1);
        assertThat(ProjectBulkService.withTag("Java, , Spring", "Kafka")).isEqualTo("Java, Spring, Kafka");
    }
}
