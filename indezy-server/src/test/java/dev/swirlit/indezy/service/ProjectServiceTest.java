package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Season;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.RefusedBy;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProjectServiceTest extends ProjectServiceTestSupport {

    @Test
    void findById_WhenProjectExists_ShouldReturnProject() {
        // Given
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        ProjectDto result = projectService.findById(1L);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(1L);
        assertThat(result.getRole()).isEqualTo("Full Stack Developer");
        verify(projectRepository).findById(1L);
        verify(projectMapper).toDto(testProject);
    }

    @Test
    void findById_WhenProjectNotExists_ShouldThrowResourceNotFoundException() {
        // Given
        when(projectRepository.findById(1L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> projectService.findById(1L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Project not found with id: 1");
        
        verify(projectRepository).findById(1L);
        verify(projectMapper, never()).toDto(any());
    }

    @Test
    void findByFreelanceId_ShouldReturnProjectsForFreelance() {
        // Given
        List<Project> projects = Arrays.asList(testProject);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(projects);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        List<ProjectDto> result = projectService.findByFreelanceId(1L);

        // Then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getFreelanceId()).isEqualTo(1L);
        verify(projectRepository).findByFreelanceId(1L);
        verify(projectMapper).toDto(testProject);
    }

    @Test
    void create_WithValidData_ShouldCreateProject() {
        // Given
        when(projectMapper.toEntity(testProjectDto)).thenReturn(testProject);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        when(projectRepository.save(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        ProjectDto result = projectService.create(testProjectDto);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getRole()).isEqualTo("Full Stack Developer");
        verify(projectMapper).toEntity(testProjectDto);
        verify(freelanceRepository).findById(1L);
        verify(clientRepository).findById(1L);
        verify(projectRepository).save(testProject);
        verify(projectMapper).toDto(testProject);
    }

    @Test
    void create_WithInvalidFreelanceId_ShouldThrowResourceNotFoundException() {
        // Given
        when(projectMapper.toEntity(testProjectDto)).thenReturn(testProject);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> projectService.create(testProjectDto))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Freelance not found with id: 1");
        
        verify(freelanceRepository).findById(1L);
        verify(projectRepository, never()).save(any());
    }

    @Test
    void update_FromAVersionChangedMeanwhile_ShouldBeRefusedWithoutSaving() {
        testProject.setVersion(4L);
        testProjectDto.setVersion(3L);
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));

        assertThatThrownBy(() -> projectService.update(1L, testProjectDto))
                .isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
        verify(projectRepository, never()).saveAndFlush(any());
    }

    @Test
    void update_WithValidData_ShouldUpdateProject() {
        // Given
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        ProjectDto result = projectService.update(1L, testProjectDto);

        // Then
        assertThat(result).isNotNull();
        verify(projectRepository).findById(1L);
        verify(projectMapper).updateEntity(testProjectDto, testProject);
        verify(projectRepository).saveAndFlush(testProject);
        verify(projectMapper).toDto(testProject);
    }

    @Test
    void delete_WhenProjectExists_ShouldDeleteNotesAndActivityReportsAndFreeItsOfferThenProject() {
        // Given
        when(projectRepository.existsById(1L)).thenReturn(true);

        // When
        projectService.delete(1L);

        // Then
        InOrder order = inOrder(projectNoteRepository, projectAttachmentRepository, cvShareRepository, cvVersionRepository, activityReportRepository,
            jobOfferStateRepository, projectRepository);
        order.verify(projectNoteRepository).deleteByProjectId(1L);
        order.verify(projectAttachmentRepository).deleteByProjectId(1L);
        // The links sharing its CV versions first, then the versions.
        order.verify(cvShareRepository).deleteByVersionsOfProject(1L);
        order.verify(cvVersionRepository).deleteByProjectId(1L);
        order.verify(activityReportRepository).deleteByProjectId(1L);
        order.verify(jobOfferStateRepository).clearImportedProject(1L);
        order.verify(projectRepository).deleteById(1L);
    }

    @Test
    void delete_WhenProjectNotExists_ShouldThrowResourceNotFoundException() {
        // Given
        when(projectRepository.existsById(1L)).thenReturn(false);

        // When & Then
        assertThatThrownBy(() -> projectService.delete(1L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Project not found with id: 1");
        
        verify(projectRepository).existsById(1L);
        verify(projectRepository, never()).deleteById(any());
    }

    @Test
    void findByClientId_ShouldReturnProjectsForClient() {
        // Given
        when(projectRepository.findByClientIdOrMiddlemanId(1L, 1L)).thenReturn(Arrays.asList(testProject));
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        List<ProjectDto> result = projectService.findByClientId(1L);

        // Then
        assertThat(result).hasSize(1);
        verify(projectRepository).findByClientIdOrMiddlemanId(1L, 1L);
    }

    @Test
    void create_WithMiddlemanAndSource_ShouldResolveAllRelationships() {
        // Given
        Client middleman = new Client();
        middleman.setId(2L);
        Source source = new Source();
        source.setId(3L);
        testProjectDto.setMiddlemanId(2L);
        testProjectDto.setSourceId(3L);

        when(projectMapper.toEntity(testProjectDto)).thenReturn(testProject);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        when(clientRepository.findById(2L)).thenReturn(Optional.of(middleman));
        when(sourceRepository.findById(3L)).thenReturn(Optional.of(source));
        when(projectRepository.save(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        ProjectDto result = projectService.create(testProjectDto);

        // Then
        assertThat(result).isNotNull();
        assertThat(testProject.getMiddleman()).isEqualTo(middleman);
        assertThat(testProject.getSource()).isEqualTo(source);
    }

    @Test
    void create_WithoutStatus_ShouldDefaultToContact() {
        // Given
        testProject.setStatus(null);
        when(projectMapper.toEntity(testProjectDto)).thenReturn(testProject);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        when(projectRepository.save(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        projectService.create(testProjectDto);

        // Then
        assertThat(testProject.getStatus()).isEqualTo(ProjectStatus.CONTACT);
    }

    @Test
    void create_WithoutSeason_ShouldJoinTheRunningSeason() {
        Season running = new Season();
        running.setId(4L);
        when(projectMapper.toEntity(testProjectDto)).thenReturn(testProject);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        when(seasonService.findCurrentSeason(1L)).thenReturn(Optional.of(running));
        when(projectRepository.save(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        projectService.create(testProjectDto);

        assertThat(testProject.getSeason()).isSameAs(running);
    }

    @Test
    void create_WithExplicitSeason_ShouldUseIt() {
        Season chosen = new Season();
        chosen.setId(6L);
        testProjectDto.setSeasonId(6L);
        when(projectMapper.toEntity(testProjectDto)).thenReturn(testProject);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        when(seasonService.getSeasonOfFreelance(6L, 1L)).thenReturn(chosen);
        when(projectRepository.save(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        projectService.create(testProjectDto);

        assertThat(testProject.getSeason()).isSameAs(chosen);
        verify(seasonService, never()).findCurrentSeason(any());
    }

    @Test
    void update_WhenProjectNotExists_ShouldThrowResourceNotFoundException() {
        // Given
        when(projectRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> projectService.update(999L, testProjectDto))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(projectRepository, never()).save(any());
    }

    @Test
    void update_WithNewMiddlemanAndSource_ShouldReassignRelationships() {
        // Given
        Client middleman = new Client();
        middleman.setId(2L);
        Source source = new Source();
        source.setId(3L);
        testProjectDto.setMiddlemanId(2L);
        testProjectDto.setSourceId(3L);

        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(clientRepository.findById(2L)).thenReturn(Optional.of(middleman));
        when(sourceRepository.findById(3L)).thenReturn(Optional.of(source));
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        projectService.update(1L, testProjectDto);

        // Then
        assertThat(testProject.getMiddleman()).isEqualTo(middleman);
        assertThat(testProject.getSource()).isEqualTo(source);
    }

    @Test
    void update_WithoutMiddlemanAndSource_ShouldClearRelationships() {
        // Given
        Client middleman = new Client();
        middleman.setId(2L);
        Source source = new Source();
        source.setId(3L);
        testProject.setMiddleman(middleman);
        testProject.setSource(source);
        testProjectDto.setMiddlemanId(null);
        testProjectDto.setSourceId(null);

        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        projectService.update(1L, testProjectDto);

        // Then
        assertThat(testProject.getMiddleman()).isNull();
        assertThat(testProject.getSource()).isNull();
    }

    @Test
    void update_ToAnotherClientAndSeason_ShouldMoveTheOpportunity() {
        Client other = new Client();
        other.setId(4L);
        Season season = new Season();
        season.setId(6L);
        testProjectDto.setClientId(4L);
        testProjectDto.setSeasonId(6L);
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(clientRepository.findById(4L)).thenReturn(Optional.of(other));
        when(seasonService.getSeasonOfFreelance(6L, 1L)).thenReturn(season);
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        projectService.update(1L, testProjectDto);

        assertThat(testProject.getClient()).isSameAs(other);
        assertThat(testProject.getSeason()).isSameAs(season);

        // The same season again is kept without looking it up; none takes the opportunity out of it.
        clearInvocations(seasonService);
        projectService.update(1L, testProjectDto);
        verifyNoInteractions(seasonService);
        testProjectDto.setSeasonId(null);
        projectService.update(1L, testProjectDto);
        assertThat(testProject.getSeason()).isNull();
    }

    @Test
    void update_ToAMissingClientOrSource_ShouldBeNotFound() {
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        testProjectDto.setClientId(4L);
        when(clientRepository.findById(4L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> projectService.update(1L, testProjectDto))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("4");

        testProjectDto.setClientId(1L);
        testProjectDto.setSourceId(5L);
        when(sourceRepository.findById(5L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> projectService.update(1L, testProjectDto))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("5");
        verify(projectRepository, never()).save(any());
    }

    @Test
    void updateStatus_WhenProjectExists_ShouldUpdateStatus() {
        // Given
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(projectRepository.save(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        ProjectDto result = projectService.updateStatus(1L, ProjectStatus.WON, null, null);

        // Then
        assertThat(result).isNotNull();
        assertThat(testProject.getStatus()).isEqualTo(ProjectStatus.WON);
        assertThat(testProject.getLostReason()).isNull();
        verify(projectRepository).save(testProject);
    }

    @Test
    void updateStatus_WhenLost_ShouldStoreWhoRefusedAndWhy() {
        // Given
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(projectRepository.save(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        projectService.updateStatus(1L, ProjectStatus.WITHDRAWN, null, LostReason.RATE_TOO_LOW);

        // Then: withdrawn says the freelance refused, and the reason stays.
        assertThat(testProject.getStatus()).isEqualTo(ProjectStatus.WITHDRAWN);
        assertThat(testProject.getRefusedBy()).isEqualTo(RefusedBy.FREELANCE);
        assertThat(testProject.getLostReason()).isEqualTo(LostReason.RATE_TOO_LOW);

        // Abandoned says the recruiter did; abandoned by the freelance, as clients sent it before, is withdrawn.
        projectService.updateStatus(1L, ProjectStatus.LOST, null, LostReason.NO_RESPONSE);
        assertThat(testProject.getRefusedBy()).isEqualTo(RefusedBy.RECRUITER);
        projectService.updateStatus(1L, ProjectStatus.LOST, RefusedBy.FREELANCE, null);
        assertThat(testProject.getStatus()).isEqualTo(ProjectStatus.WITHDRAWN);
        projectService.updateStatus(1L, ProjectStatus.OFFER, RefusedBy.FREELANCE, LostReason.OTHER);
        assertThat(testProject.getRefusedBy()).isNull();
        assertThat(testProject.getLostReason()).isNull();
    }

    @Test
    void updateStatus_WhenLostWithoutReason_ShouldStoreWhoRefusedOnly() {
        // Given
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(projectRepository.save(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When the reason is left out, as it is optional
        projectService.updateStatus(1L, ProjectStatus.LOST, RefusedBy.RECRUITER, null);

        // Then
        assertThat(testProject.getRefusedBy()).isEqualTo(RefusedBy.RECRUITER);
        assertThat(testProject.getLostReason()).isNull();
    }

    @Test
    void updateStatus_WhenNotLost_ShouldClearWhoRefusedAndWhy() {
        // Given a project that was previously refused
        testProject.setStatus(ProjectStatus.LOST);
        testProject.setRefusedBy(RefusedBy.RECRUITER);
        testProject.setLostReason(LostReason.NO_RESPONSE);
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(projectRepository.save(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When it moves back into the pipeline
        projectService.updateStatus(1L, ProjectStatus.INTERVIEW, RefusedBy.RECRUITER, LostReason.NO_RESPONSE);

        // Then the stale side and reason are cleared
        assertThat(testProject.getStatus()).isEqualTo(ProjectStatus.INTERVIEW);
        assertThat(testProject.getRefusedBy()).isNull();
        assertThat(testProject.getLostReason()).isNull();
    }

    @Test
    void updateStatus_WhenProjectNotExists_ShouldThrowResourceNotFoundException() {
        // Given
        when(projectRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> projectService.updateStatus(999L, ProjectStatus.WON, null, null))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(projectRepository, never()).save(any());
    }
}
