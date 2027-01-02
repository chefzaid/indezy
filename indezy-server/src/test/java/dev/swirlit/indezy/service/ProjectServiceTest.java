package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.KanbanBoardDto;
import dev.swirlit.indezy.dto.OfferMatchDto;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.ResourceInUseException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.ProfileExperience;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.SavedOfferSearch;
import dev.swirlit.indezy.model.Season;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.RefusedBy;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.SkillLevel;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.NetworkMissionTakeRepository;
import dev.swirlit.indezy.repository.ProfileExperienceRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);

        // When
        ProjectDto result = projectService.updateStatus(1L, ProjectStatus.WON, null, null);

        // Then
        assertThat(result).isNotNull();
        assertThat(testProject.getStatus()).isEqualTo(ProjectStatus.WON);
        assertThat(testProject.getLostReason()).isNull();
        verify(projectRepository).saveAndFlush(testProject);
    }

    @Test
    void updateStatus_WhenLost_ShouldStoreWhoRefusedAndWhy() {
        // Given
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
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
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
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
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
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

    @Test
    void match_DelegatesToOfferSearchServiceAndHandlesMissingOrUnwiredCases() {
        when(projectRepository.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> projectService.match(999L)).isInstanceOf(ResourceNotFoundException.class);

        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        assertThat(projectService.match(1L)).isNull();

        OfferSearchService searchService = mock(OfferSearchService.class);
        OfferMatchDto dto = new OfferMatchDto(85, List.of("Java"),
                OfferMatchDto.RateFit.MEETS, OfferMatchDto.PlaceFit.NEAR, OfferMatchDto.AvailabilityFit.READY);
        when(searchService.matchProject(1L, testProject)).thenReturn(dto);
        projectService.setOfferSearchService(searchService);
        assertThat(projectService.match(1L)).isEqualTo(dto);

        testProject.setFreelance(null);
        assertThat(projectService.match(1L)).isNull();
    }

    @Test
    void renameTag_PropagatesAcrossExperiencesUserProfileCvProfilesAndSavedSearches() {
        testProject.setTechStack("JS, Spring");
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject));

        ProfileExperience exp = new ProfileExperience();
        exp.setStack("JS, React, JavaScript");
        ProfileExperienceRepository expRepo = mock(ProfileExperienceRepository.class);
        when(expRepo.findByFreelanceId(1L)).thenReturn(List.of(exp));

        UserRepository userRepo = mock(UserRepository.class);
        testFreelance.setEmail("dev@indezy.test");
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        User user = new User();
        user.setEmail("dev@indezy.test");
        user.setSkills(new ArrayList<>(Arrays.asList("JS", " ", null, "Java", "JavaScript")));
        Map<String, SkillDetail> details = new LinkedHashMap<>();
        details.put("JS", new SkillDetail(SkillLevel.EXPERT, 6));
        details.put("JavaScript", new SkillDetail(null, 4));
        user.setSkillDetails(details);
        when(userRepo.findByEmail("dev@indezy.test")).thenReturn(Optional.of(user));

        CvProfile cvOk = new CvProfile();
        cvOk.setId(10L);
        cvOk.setSkills("[\"JS\", \"Spring\"]");
        CvProfile cvBlank = new CvProfile();
        cvBlank.setId(11L);
        cvBlank.setSkills("  ");
        CvProfile cvBad = new CvProfile();
        cvBad.setId(12L);
        cvBad.setSkills("not-json");
        CvProfileRepository cvRepo = mock(CvProfileRepository.class);
        when(cvRepo.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(cvOk, cvBlank, cvBad));

        SavedOfferSearch searchOk = new SavedOfferSearch();
        searchOk.setId(20L);
        searchOk.setFilters("{\"skills\":[\"JS\",\"Kafka\"]}");
        SavedOfferSearch searchBlank = new SavedOfferSearch();
        searchBlank.setId(21L);
        searchBlank.setFilters("");
        SavedOfferSearch searchBad = new SavedOfferSearch();
        searchBad.setId(22L);
        searchBad.setFilters("{bad");
        SavedOfferSearchRepository searchRepo = mock(SavedOfferSearchRepository.class);
        when(searchRepo.findByFreelanceIdOrderByNameAsc(1L)).thenReturn(List.of(searchOk, searchBlank, searchBad));

        projectService.setSkillRenameRepositories(userRepo, expRepo, cvRepo, searchRepo);

        int count = projectService.renameTag(1L, "JS", "JavaScript");
        assertThat(count).isEqualTo(1);
        assertThat(testProject.getTechStack()).isEqualTo("JavaScript, Spring");
        assertThat(exp.getStack()).isEqualTo("JavaScript, React");
        assertThat(user.getSkills()).containsExactly("JavaScript", "Java");
        assertThat(user.getSkillDetails()).containsKey("JavaScript");
        assertThat(user.getSkillDetails().get("JavaScript").getLevel()).isEqualTo(SkillLevel.EXPERT);
        assertThat(user.getSkillDetails().get("JavaScript").getYears()).isEqualTo(4);
        assertThat(cvOk.getSkills()).contains("JavaScript").doesNotContain("\"JS\"");
        assertThat(searchOk.getFilters()).contains("JavaScript");
        verify(expRepo).saveAllAndFlush(List.of(exp));
        verify(userRepo).saveAndFlush(user);
        verify(cvRepo).saveAllAndFlush(List.of(cvOk));
        verify(searchRepo).saveAllAndFlush(List.of(searchOk));

        // Moving skill detail when target key does not exist yet
        user.setSkills(new ArrayList<>(List.of("K8s")));
        user.setSkillDetails(Map.of("K8s", new SkillDetail(SkillLevel.ADVANCED, 3)));
        projectService.renameTag(1L, "K8s", "Kubernetes");
        assertThat(user.getSkillDetails()).containsKey("Kubernetes");
        assertThat(user.getSkillDetails()).doesNotContainKey("K8s");

        // Merging years into an existing detail that has level but no years
        user.setSkills(new ArrayList<>(List.of("TS", "TypeScript")));
        user.setSkillDetails(Map.of("TS", new SkillDetail(SkillLevel.EXPERT, 5), "TypeScript", new SkillDetail(SkillLevel.ADVANCED, null)));
        projectService.renameTag(1L, "TS", "TypeScript");
        assertThat(user.getSkillDetails().get("TypeScript").getLevel()).isEqualTo(SkillLevel.ADVANCED);
        assertThat(user.getSkillDetails().get("TypeScript").getYears()).isEqualTo(5);

        // Experience stack exceeding 500 chars is refused before saving
        exp.setStack("a".repeat(498) + ", x");
        assertThatThrownBy(() -> projectService.renameTag(1L, "x", "VeryLongSkillName"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void delete_BlocksWhenInvoicesOrQuotesExistAndClearsAllOptionalRepositories() {
        InvoiceRepository invRepo = mock(InvoiceRepository.class);
        QuoteRepository quoteRepo = mock(QuoteRepository.class);
        ExpenseRepository expRepo = mock(ExpenseRepository.class);
        AutopilotDraftRepository draftRepo = mock(AutopilotDraftRepository.class);
        InboxEmailRepository inboxRepo = mock(InboxEmailRepository.class);
        NetworkMissionTakeRepository takeRepo = mock(NetworkMissionTakeRepository.class);
        BookingRepository bookingRepo = mock(BookingRepository.class);
        projectService.setDeletionRepositories(invRepo, quoteRepo, expRepo, draftRepo, inboxRepo, takeRepo);
        projectService.setBookingRepository(bookingRepo);

        when(projectRepository.existsById(1L)).thenReturn(true);
        when(invRepo.existsByProjectId(1L)).thenReturn(true);
        assertThatThrownBy(() -> projectService.delete(1L)).isInstanceOf(ResourceInUseException.class);

        when(invRepo.existsByProjectId(1L)).thenReturn(false);
        when(quoteRepo.existsByProjectId(1L)).thenReturn(true);
        assertThatThrownBy(() -> projectService.delete(1L)).isInstanceOf(ResourceInUseException.class);

        when(quoteRepo.existsByProjectId(1L)).thenReturn(false);
        when(projectReferralRepository.findByProjectId(1L)).thenReturn(Optional.empty());
        projectService.delete(1L);
        verify(expRepo).clearProject(1L);
        verify(draftRepo).deleteByProjectId(1L);
        verify(inboxRepo).clearProject(1L);
        verify(takeRepo).deleteByProjectId(1L);
        verify(bookingRepo).clearProject(1L);
        verify(projectRepository).deleteById(1L);
    }

    @Test
    void getKanbanBoard_FlagsDuplicatesAcrossClientAndMiddlemanAndRestoreImportLifecycleSetsFields() {
        Client esn = new Client();
        esn.setId(9L);
        esn.setCompanyName("ESN");
        Project direct = new Project();
        direct.setId(10L);
        direct.setRole("Lead Java");
        direct.setStatus(ProjectStatus.CONTACT);
        direct.setClient(testClient);
        direct.setMiddleman(esn);
        Project viaEsn = new Project();
        viaEsn.setId(11L);
        viaEsn.setRole("lead java!");
        viaEsn.setStatus(ProjectStatus.INTERVIEW);
        viaEsn.setClient(esn);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(direct, viaEsn));
        when(freelanceRepository.findInactivityDays(1L)).thenReturn(Optional.of(14));

        KanbanBoardDto board = projectService.getKanbanBoard(1L, null);
        assertThat(board.getColumns().get("CONTACT").getFirst().getIsPotentialDuplicate()).isTrue();
        assertThat(board.getColumns().get("INTERVIEW").getFirst().getIsPotentialDuplicate()).isTrue();

        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        LocalDateTime archivedAt = LocalDateTime.of(2026, 5, 1, 10, 0);
        LocalDate endedOn = LocalDate.of(2026, 6, 30);
        projectService.restoreImportLifecycle(1L, archivedAt, endedOn, "  Completed  ");
        assertThat(testProject.getArchivedAt()).isEqualTo(archivedAt);
        assertThat(testProject.getEndedOn()).isEqualTo(endedOn);
        assertThat(testProject.getEndReason()).isEqualTo("Completed");

        projectService.restoreImportLifecycle(1L, null, null, "   ");
        assertThat(testProject.getEndReason()).isEqualTo("Completed");
    }

    @Test
    void endResumeArchiveFavoriteAndReorderCoverGuardAndNoOpBranches() {
        when(projectRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> projectService.endMission(99L, LocalDate.of(2026, 6, 1), "done"))
            .isInstanceOf(ResourceNotFoundException.class);

        testProject.setStatus(ProjectStatus.INTERVIEW);
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        assertThatThrownBy(() -> projectService.endMission(1L, LocalDate.of(2026, 6, 1), "done"))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        testProject.setStatus(ProjectStatus.WON);
        testProject.setStartDate(LocalDate.of(2026, 5, 1));
        assertThatThrownBy(() -> projectService.endMission(1L, LocalDate.of(2026, 4, 1), "early"))
            .isInstanceOf(IllegalArgumentException.class);

        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);
        projectService.endMission(1L, LocalDate.of(2026, 6, 30), "  Ended  ");
        assertThat(testProject.getEndReason()).isEqualTo("Ended");

        projectService.resumeMission(1L);
        assertThat(testProject.getEndedOn()).isNull();
        projectService.resumeMission(1L); // no-op when already active

        projectService.setClock(java.time.Clock.fixed(java.time.Instant.parse("2026-06-01T10:00:00Z"), java.time.ZoneOffset.UTC));
        projectService.setClock(null); // ignored
        projectService.setArchived(1L, false); // no-op when already unarchived
        projectService.setArchived(1L, true);
        assertThat(testProject.getArchivedAt()).isNotNull();
        projectService.setArchived(1L, true); // no-op when already archived
        projectService.setArchived(1L, false);
        assertThat(testProject.getArchivedAt()).isNull();

        projectService.toggleFavorite(1L);
        assertThat(testProject.getIsFavorite()).isTrue();
        projectService.toggleFavorite(1L);
        assertThat(testProject.getIsFavorite()).isFalse();

        // Reorder guards and foreign-freelance filtering
        assertThatThrownBy(() -> projectService.reorderKanbanColumn(1L, null))
            .isInstanceOf(IllegalArgumentException.class);
        List<Long> tooMany = java.util.stream.LongStream.rangeClosed(1, ProjectService.KANBAN_REORDER_MAX + 1).boxed().toList();
        assertThatThrownBy(() -> projectService.reorderKanbanColumn(1L, tooMany))
            .isInstanceOf(IllegalArgumentException.class);

        Project otherFreelance = new Project();
        otherFreelance.setId(2L);
        dev.swirlit.indezy.model.Freelance f2 = new dev.swirlit.indezy.model.Freelance();
        f2.setId(2L);
        otherFreelance.setFreelance(f2);
        Project noFreelance = new Project();
        noFreelance.setId(3L);
        when(projectRepository.findAllById(List.of(1L, 2L, 3L, 99L))).thenReturn(List.of(testProject, otherFreelance, noFreelance));
        projectService.reorderKanbanColumn(1L, Arrays.asList(null, 1L, 2L, 3L, 99L));
        assertThat(testProject.getBoardPosition()).isEqualTo(1);
        assertThat(otherFreelance.getBoardPosition()).isNull();
    }

    @Test
    void createUpdateRenameAndKanbanCoverRemainingEdgeBranches() {
        // create() missing clientId, missing client/middleman/source, noSeason=true
        testProjectDto.setClientId(null);
        assertThatThrownBy(() -> projectService.create(testProjectDto)).isInstanceOf(IllegalArgumentException.class);

        testProjectDto.setClientId(1L);
        when(projectMapper.toEntity(testProjectDto)).thenReturn(testProject);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientRepository.findById(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> projectService.create(testProjectDto)).isInstanceOf(ResourceNotFoundException.class);

        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        testProjectDto.setMiddlemanId(99L);
        when(clientRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> projectService.create(testProjectDto)).isInstanceOf(ResourceNotFoundException.class);

        testProjectDto.setMiddlemanId(null);
        testProjectDto.setSourceId(88L);
        when(sourceRepository.findById(88L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> projectService.create(testProjectDto)).isInstanceOf(ResourceNotFoundException.class);

        testProjectDto.setSourceId(null);
        testProjectDto.setNoSeason(true);
        when(projectRepository.save(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(testProjectDto);
        projectService.create(testProjectDto);
        verify(seasonService, never()).findCurrentSeason(any());

        // update() keeps previous status when mapper clears it; rejects missing middleman
        testProject.setStatus(ProjectStatus.INTERVIEW);
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        doAnswer(inv -> {
            testProject.setStatus(null);
            return null;
        }).when(projectMapper).updateEntity(testProjectDto, testProject);
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
        projectService.update(1L, testProjectDto);
        assertThat(testProject.getStatus()).isEqualTo(ProjectStatus.INTERVIEW);

        testProjectDto.setMiddlemanId(99L);
        assertThatThrownBy(() -> projectService.update(1L, testProjectDto)).isInstanceOf(ResourceNotFoundException.class);

        // renameTag() validation and techStack length guard
        assertThatThrownBy(() -> projectService.renameTag(1L, null, "Java")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> projectService.renameTag(1L, "Java", "  ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> projectService.renameTag(1L, "Java", "A,B")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> projectService.renameTag(1L, "Java", "x".repeat(ProjectService.TAG_MAX + 1)))
            .isInstanceOf(IllegalArgumentException.class);

        testProject.setTechStack("a".repeat(Project.TECH_STACK_MAX - 2) + ",x");
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject));
        assertThatThrownBy(() -> projectService.renameTag(1L, "x", "LongerTag"))
            .isInstanceOf(IllegalArgumentException.class);

        // Kanban board with season filter, archived exclusion, null status, and favorite/position sort
        Project archived = new Project();
        archived.setId(20L);
        archived.setArchivedAt(LocalDateTime.of(2026, 1, 1, 10, 0));
        Project noStatus = new Project();
        noStatus.setId(21L);
        noStatus.setRole("!!!");
        noStatus.setStatus(null);
        noStatus.setIsFavorite(true);
        Project plain = new Project();
        plain.setId(22L);
        plain.setRole(null);
        plain.setStatus(ProjectStatus.CONTACT);
        plain.setBoardPosition(2);
        when(projectRepository.findByFreelanceIdAndSeasonId(1L, 5L)).thenReturn(List.of(archived, plain, noStatus));
        KanbanBoardDto board = projectService.getKanbanBoard(1L, 5L);
        assertThat(board.getColumns().get("CONTACT")).extracting(KanbanBoardDto.ProjectCardDto::getProjectId)
            .containsExactly(21L, 22L);
    }

    @Test
    void updateHandlesNullExistingClientAndEndMissionToleratesNullReason() {
        Project esnOnly = new Project();
        esnOnly.setId(77L);
        esnOnly.setStatus(ProjectStatus.WON);
        esnOnly.setClient(null);
        esnOnly.setFreelance(testFreelance);
        Client assigned = new Client();
        assigned.setId(5L);
        assigned.setCompanyName("Direct Corp");
        ProjectDto dto = new ProjectDto();
        dto.setClientId(5L);
        dto.setStatus(ProjectStatus.WON);

        when(projectRepository.findById(77L)).thenReturn(Optional.of(esnOnly));
        when(clientRepository.findById(5L)).thenReturn(Optional.of(assigned));
        when(projectRepository.saveAndFlush(esnOnly)).thenReturn(esnOnly);
        when(projectMapper.toDto(esnOnly)).thenReturn(dto);

        projectService.update(77L, dto);
        assertThat(esnOnly.getClient()).isSameAs(assigned);

        projectService.endMission(77L, java.time.LocalDate.of(2026, 12, 15), null);
        assertThat(esnOnly.getEndedOn()).isEqualTo(java.time.LocalDate.of(2026, 12, 15));
        assertThat(esnOnly.getEndReason()).isNull();
    }

    @Test
    void coversMatchDeleteReferralUpdateRelationshipTransitionsAndFullKanbanCard() {
        // 1. match(): missing project 404, null offerSearchService, null freelance, and wired delegation
        when(projectRepository.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> projectService.match(404L)).isInstanceOf(ResourceNotFoundException.class);
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        assertThat(projectService.match(1L)).isNull();

        OfferSearchService searchSvc = mock(OfferSearchService.class);
        projectService.setOfferSearchService(searchSvc);
        testProject.setFreelance(null);
        assertThat(projectService.match(1L)).isNull();
        testProject.setFreelance(testFreelance);
        dev.swirlit.indezy.dto.OfferMatchDto matchDto = mock(dev.swirlit.indezy.dto.OfferMatchDto.class);
        when(searchSvc.matchProject(1L, testProject)).thenReturn(matchDto);
        assertThat(projectService.match(1L)).isSameAs(matchDto);

        // 2. delete() deletes existing ProjectReferral
        dev.swirlit.indezy.model.ProjectReferral ref = new dev.swirlit.indezy.model.ProjectReferral();
        when(projectRepository.existsById(1L)).thenReturn(true);
        when(projectReferralRepository.findByProjectId(1L)).thenReturn(Optional.of(ref));
        projectService.delete(1L);
        verify(projectReferralRepository).delete(ref);

        // 3. update(): optimistic lock mismatch, middleman/source/season unchanged vs changed vs cleared, webhook on status change
        WebhookPublisher webhooks = mock(WebhookPublisher.class);
        projectService.setWebhooks(webhooks);
        testProject.setVersion(5L);
        testProject.setStatus(ProjectStatus.CONTACT);
        testProject.setClient(testClient);
        Client esn = new Client();
        esn.setId(20L);
        esn.setCompanyName("ESN");
        dev.swirlit.indezy.model.Source src = new dev.swirlit.indezy.model.Source();
        src.setId(30L);
        src.setName("Malt");
        dev.swirlit.indezy.model.Season season = new dev.swirlit.indezy.model.Season();
        season.setId(40L);
        testProject.setMiddleman(esn);
        testProject.setSource(src);
        testProject.setSeason(season);

        ProjectDto stale = new ProjectDto();
        stale.setVersion(1L);
        assertThatThrownBy(() -> projectService.update(1L, stale))
            .isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);

        ProjectDto sameRefs = new ProjectDto();
        sameRefs.setVersion(5L);
        sameRefs.setClientId(1L);
        sameRefs.setMiddlemanId(20L);
        sameRefs.setSourceId(30L);
        sameRefs.setSeasonId(40L);
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(sameRefs);
        projectService.update(1L, sameRefs);
        verify(webhooks, never()).publish(any(), any(), any());

        // Clearing middleman, source, season + changing status fires webhook
        ProjectDto cleared = new ProjectDto();
        cleared.setVersion(5L);
        doAnswer(inv -> {
            testProject.setStatus(ProjectStatus.OFFER);
            return null;
        }).when(projectMapper).updateEntity(cleared, testProject);
        projectService.update(1L, cleared);
        assertThat(testProject.getMiddleman()).isNull();
        assertThat(testProject.getSource()).isNull();
        assertThat(testProject.getSeason()).isNull();
        verify(webhooks).publish(eq(1L), eq(dev.swirlit.indezy.model.enums.WebhookEvent.OPPORTUNITY_STATUS_CHANGED), any());

        // 4. Kanban card with all optional fields populated + duplicate detection skipping id==null
        Project rich = new Project();
        rich.setId(50L);
        rich.setRole("Staff Java");
        rich.setStatus(ProjectStatus.LOST);
        rich.setClient(testClient);
        rich.setMiddleman(esn);
        rich.setSource(src);
        rich.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE);
        rich.setWorkMode(dev.swirlit.indezy.model.enums.WorkMode.HYBRID);
        rich.setStartDate(LocalDate.of(2026, 6, 1));
        rich.setUpdatedAt(LocalDateTime.of(2026, 5, 1, 10, 0));
        rich.setRefusedBy(dev.swirlit.indezy.model.enums.RefusedBy.RECRUITER);
        rich.setLostReason(dev.swirlit.indezy.model.enums.LostReason.RATE_TOO_LOW);
        Project noId = new Project();
        noId.setRole("No ID");
        noId.setStatus(ProjectStatus.CONTACT);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(rich, noId));
        KanbanBoardDto board = projectService.getKanbanBoard(1L, null);
        assertThat(board.getColumns().get("LOST").getFirst().getSourceName()).isEqualTo("Malt");
        assertThat(board.getColumns().get("LOST").getFirst().getRefusedBy()).isEqualTo("RECRUITER");
    }

    @Test
    void renameTagHandlesMissingUserEmptySkillsUnchangedJsonAndNullSkillFields() {
        testProject.setTechStack("Java, , Spring");
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject));
        UserRepository userRepo = mock(UserRepository.class);
        CvProfileRepository cvRepo = mock(CvProfileRepository.class);
        SavedOfferSearchRepository searchRepo = mock(SavedOfferSearchRepository.class);
        projectService.setSkillRenameRepositories(userRepo, null, cvRepo, searchRepo);

        // Same-case no-op rename does not save project; null freelance / null email / missing user exit cleanly
        when(freelanceRepository.findById(1L)).thenReturn(Optional.empty());
        CvProfile cvNull = new CvProfile();
        cvNull.setSkills(null);
        CvProfile cvNoMatch = new CvProfile();
        cvNoMatch.setSkills("[\"Go\"]");
        when(cvRepo.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(cvNull, cvNoMatch));
        SavedOfferSearch sNull = new SavedOfferSearch();
        sNull.setFilters(null);
        SavedOfferSearch sNoMatch = new SavedOfferSearch();
        sNoMatch.setFilters("{\"skills\":[\"Go\"]}");
        when(searchRepo.findByFreelanceIdOrderByNameAsc(1L)).thenReturn(List.of(sNull, sNoMatch));
        assertThat(projectService.renameTag(1L, "Rust", "RustLang")).isZero();

        dev.swirlit.indezy.model.Freelance noEmail = new dev.swirlit.indezy.model.Freelance();
        noEmail.setId(1L);
        noEmail.setEmail(null);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(noEmail));
        assertThat(projectService.renameTag(1L, "Rust", "RustLang")).isZero();

        noEmail.setEmail("u@x.fr");
        when(userRepo.findByEmail("u@x.fr")).thenReturn(Optional.empty());
        assertThat(projectService.renameTag(1L, "Rust", "RustLang")).isZero();

        User emptyUser = new User();
        emptyUser.setSkills(List.of());
        when(userRepo.findByEmail("u@x.fr")).thenReturn(Optional.of(emptyUser));
        assertThat(projectService.renameTag(1L, "Rust", "RustLang")).isZero();
        verify(userRepo, never()).save(any());
    }

    @Test
    void coversSkillRenameEdgeCasesRestoreImportLifecycleAndCreateUpdateNullBranches() {
        // 1. renameTag: experience stack > EXPERIENCE_STACK_MAX throws; null/blank/dedup skills & skillDetails merge
        UserRepository userRepo = mock(UserRepository.class);
        dev.swirlit.indezy.repository.ProfileExperienceRepository expRepo = mock(dev.swirlit.indezy.repository.ProfileExperienceRepository.class);
        CvProfileRepository cvRepo = mock(CvProfileRepository.class);
        SavedOfferSearchRepository searchRepo = mock(SavedOfferSearchRepository.class);
        projectService.setSkillRenameRepositories(userRepo, expRepo, cvRepo, searchRepo);

        dev.swirlit.indezy.model.ProfileExperience longExp = new dev.swirlit.indezy.model.ProfileExperience();
        longExp.setStack("a".repeat(498) + ",x");
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of());
        when(expRepo.findByFreelanceId(1L)).thenReturn(List.of(longExp));
        assertThatThrownBy(() -> projectService.renameTag(1L, "x", "LongerTag"))
            .isInstanceOf(IllegalArgumentException.class);

        when(expRepo.findByFreelanceId(1L)).thenReturn(List.of());
        User user = new User();
        user.setEmail("u@x.fr");
        user.setSkills(Arrays.asList(null, "  ", "JS", "JavaScript", "Spring"));
        java.util.Map<String, dev.swirlit.indezy.model.SkillDetail> details = new java.util.LinkedHashMap<>();
        dev.swirlit.indezy.model.SkillDetail moved = new dev.swirlit.indezy.model.SkillDetail();
        moved.setLevel(dev.swirlit.indezy.model.enums.SkillLevel.EXPERT);
        moved.setYears(6);
        dev.swirlit.indezy.model.SkillDetail existing = new dev.swirlit.indezy.model.SkillDetail();
        details.put("JS", moved);
        details.put("JavaScript", existing);
        user.setSkillDetails(details);
        dev.swirlit.indezy.model.Freelance fl = new dev.swirlit.indezy.model.Freelance();
        fl.setId(1L);
        fl.setEmail("u@x.fr");
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(fl));
        when(userRepo.findByEmail("u@x.fr")).thenReturn(Optional.of(user));
        // Invalid JSON in cvProfile & savedSearch + blank strings are safely skipped
        CvProfile badJsonCv = new CvProfile();
        badJsonCv.setId(1L);
        badJsonCv.setSkills("{not-json");
        CvProfile blankCv = new CvProfile();
        blankCv.setSkills("   ");
        when(cvRepo.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(badJsonCv, blankCv));
        SavedOfferSearch badJsonSearch = new SavedOfferSearch();
        badJsonSearch.setId(2L);
        badJsonSearch.setFilters("{bad");
        SavedOfferSearch blankSearch = new SavedOfferSearch();
        blankSearch.setFilters("  ");
        when(searchRepo.findByFreelanceIdOrderByNameAsc(1L)).thenReturn(List.of(badJsonSearch, blankSearch));

        assertThat(projectService.renameTag(1L, "JS", "JavaScript")).isZero();
        assertThat(user.getSkills()).containsExactly("JavaScript", "Spring");
        assertThat(user.getSkillDetails().get("JavaScript").getLevel())
            .isEqualTo(dev.swirlit.indezy.model.enums.SkillLevel.EXPERT);
        assertThat(user.getSkillDetails().get("JavaScript").getYears()).isEqualTo(6);

        // 2. Same skillDetail key (matchedKey.equals(toTag)) and already-populated target skillDetail
        java.util.Map<String, dev.swirlit.indezy.model.SkillDetail> details2 = new java.util.LinkedHashMap<>(user.getSkillDetails());
        dev.swirlit.indezy.model.SkillDetail moved2 = new dev.swirlit.indezy.model.SkillDetail();
        moved2.setLevel(null);
        moved2.setYears(null);
        details2.put("js", moved2);
        user.setSkillDetails(details2);
        user.setSkills(List.of("JavaScript"));
        projectService.renameTag(1L, "js", "JavaScript");
        assertThat(user.getSkillDetails().get("JavaScript").getYears()).isEqualTo(6);
    }

    @Test
    void coversNullStatusCreateUpdateRestoreImportLifecycleAndDuplicateDetection() {
        // create() with null status & null freelanceId; update() with null previousStatus -> defaults to CONTACT
        ProjectDto bareDto = new ProjectDto();
        bareDto.setClientId(1L);
        Project bareEntity = new Project();
        bareEntity.setStatus(null);
        when(projectMapper.toEntity(bareDto)).thenReturn(bareEntity);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        when(projectRepository.save(bareEntity)).thenReturn(bareEntity);
        when(projectMapper.toDto(bareEntity)).thenReturn(bareDto);
        projectService.create(bareDto);
        assertThat(bareEntity.getStatus()).isEqualTo(ProjectStatus.CONTACT);

        Project nullStatusExisting = new Project();
        nullStatusExisting.setId(80L);
        nullStatusExisting.setStatus(null);
        nullStatusExisting.setFreelance(null);
        ProjectDto updateSeason = new ProjectDto();
        updateSeason.setSeasonId(9L);
        when(projectRepository.findById(80L)).thenReturn(Optional.of(nullStatusExisting));
        when(seasonService.getSeasonOfFreelance(9L, null)).thenReturn(new dev.swirlit.indezy.model.Season());
        when(projectRepository.saveAndFlush(nullStatusExisting)).thenReturn(nullStatusExisting);
        when(projectMapper.toDto(nullStatusExisting)).thenReturn(updateSeason);
        projectService.update(80L, updateSeason);
        assertThat(nullStatusExisting.getStatus()).isEqualTo(ProjectStatus.CONTACT);

        // 4. restoreImportLifecycle with all-null and all-populated values + duplicate detection with null client/middleman ids
        Project imported = new Project();
        imported.setId(90L);
        when(projectRepository.findById(90L)).thenReturn(Optional.of(imported));
        projectService.restoreImportLifecycle(90L, null, null, "   ");
        assertThat(imported.getArchivedAt()).isNull();
        assertThat(imported.getEndedOn()).isNull();
        assertThat(imported.getEndReason()).isNull();
        LocalDateTime arch = LocalDateTime.of(2026, 4, 1, 9, 0);
        LocalDate end = LocalDate.of(2026, 5, 1);
        projectService.restoreImportLifecycle(90L, arch, end, "  Finished  ");
        assertThat(imported.getArchivedAt()).isEqualTo(arch);
        assertThat(imported.getEndedOn()).isEqualTo(end);
        assertThat(imported.getEndReason()).isEqualTo("Finished");

        // Duplicate detection with client/middleman whose id is null and matching middleman duplicates
        Client noIdClient = new Client();
        Project p1 = new Project();
        p1.setId(101L);
        p1.setRole("Lead Java");
        p1.setStatus(ProjectStatus.CONTACT);
        p1.setClient(noIdClient);
        p1.setMiddleman(testClient);
        Project p2 = new Project();
        p2.setId(102L);
        p2.setRole("Lead Java");
        p2.setStatus(ProjectStatus.CONTACT);
        p2.setMiddleman(testClient);
        Project p3 = new Project();
        p3.setId(103L);
        p3.setRole("Lead Java");
        p3.setStatus(ProjectStatus.CONTACT);
        p3.setMiddleman(noIdClient);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(p1, p2, p3));
        KanbanBoardDto dupBoard = projectService.getKanbanBoard(1L, null);
        assertThat(dupBoard.getColumns().get("CONTACT"))
            .filteredOn(card -> Boolean.TRUE.equals(card.getIsPotentialDuplicate())).hasSize(2);
    }

    @Test
    void coversRemainingTagRenameNoOpsSkillDetailMergesSourceSeasonUpdatesAndNullEndReason() {
        // 1. renameTag rejects null 'to'
        assertThatThrownBy(() -> projectService.renameTag(1L, "Java", null))
            .isInstanceOf(IllegalArgumentException.class);

        // 2. renameTechStack & renameSkillList no-op when renamed equals original ("Java" -> "Java"),
        //    plus matchedKey.equals(toTag), null saved-search skills, and level/years merge branches
        UserRepository userRepo = mock(UserRepository.class);
        SavedOfferSearchRepository searchRepo = mock(SavedOfferSearchRepository.class);
        projectService.setSkillRenameRepositories(userRepo, null, null, searchRepo);
        testProject.setTechStack("Java");
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject));
        dev.swirlit.indezy.model.Freelance fl = new dev.swirlit.indezy.model.Freelance();
        fl.setId(1L);
        fl.setEmail("u@x.fr");
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(fl));
        SavedOfferSearch nullSkillsSearch = new SavedOfferSearch();
        nullSkillsSearch.setFilters("{}");
        when(searchRepo.findByFreelanceIdOrderByNameAsc(1L)).thenReturn(List.of(nullSkillsSearch));

        User user = new User();
        user.setSkills(List.of("Java"));
        dev.swirlit.indezy.model.SkillDetail javaDetail = new dev.swirlit.indezy.model.SkillDetail();
        javaDetail.setYears(5);
        user.setSkillDetails(Map.of("Java", javaDetail));
        when(userRepo.findByEmail("u@x.fr")).thenReturn(Optional.of(user));
        assertThat(projectService.renameTag(1L, "Java", "Java")).isZero();

        // Existing has level only (years==null) and moved has level only (years==null) -> L285 existing.level!=null, L288 moved.years==null
        user.setSkills(List.of("JS", "JavaScript"));
        dev.swirlit.indezy.model.SkillDetail existingLevel = new dev.swirlit.indezy.model.SkillDetail();
        existingLevel.setLevel(dev.swirlit.indezy.model.enums.SkillLevel.ADVANCED);
        dev.swirlit.indezy.model.SkillDetail movedLevel = new dev.swirlit.indezy.model.SkillDetail();
        movedLevel.setLevel(dev.swirlit.indezy.model.enums.SkillLevel.EXPERT);
        user.setSkillDetails(Map.of("JS", movedLevel, "JavaScript", existingLevel));
        assertThat(projectService.renameTag(1L, "JS", "JavaScript")).isZero();
        assertThat(user.getSkillDetails().get("JavaScript").getLevel())
            .isEqualTo(dev.swirlit.indezy.model.enums.SkillLevel.ADVANCED);

        // Existing has years only (level==null) and moved has years only (level==null) -> L285 moved.level==null, L288 existing.years!=null
        user.setSkills(List.of("JS", "JavaScript"));
        dev.swirlit.indezy.model.SkillDetail existingYears = new dev.swirlit.indezy.model.SkillDetail();
        existingYears.setYears(4);
        dev.swirlit.indezy.model.SkillDetail movedYears = new dev.swirlit.indezy.model.SkillDetail();
        movedYears.setYears(9);
        user.setSkillDetails(Map.of("JS", movedYears, "JavaScript", existingYears));
        assertThat(projectService.renameTag(1L, "JS", "JavaScript")).isZero();
        assertThat(user.getSkillDetails().get("JavaScript").getYears()).isEqualTo(4);

        // 3. update() switching to a DIFFERENT non-null sourceId and seasonId
        dev.swirlit.indezy.model.Source oldSrc = new dev.swirlit.indezy.model.Source();
        oldSrc.setId(10L);
        dev.swirlit.indezy.model.Source newSrc = new dev.swirlit.indezy.model.Source();
        newSrc.setId(11L);
        dev.swirlit.indezy.model.Season oldSeason = new dev.swirlit.indezy.model.Season();
        oldSeason.setId(20L);
        dev.swirlit.indezy.model.Season newSeason = new dev.swirlit.indezy.model.Season();
        newSeason.setId(21L);
        testProject.setSource(oldSrc);
        testProject.setSeason(oldSeason);
        testProject.setFreelance(testFreelance);
        ProjectDto changeRefs = new ProjectDto();
        changeRefs.setSourceId(11L);
        changeRefs.setSeasonId(21L);
        when(projectRepository.findById(1L)).thenReturn(Optional.of(testProject));
        when(sourceRepository.findById(11L)).thenReturn(Optional.of(newSrc));
        when(seasonService.getSeasonOfFreelance(21L, 1L)).thenReturn(newSeason);
        when(projectRepository.saveAndFlush(testProject)).thenReturn(testProject);
        when(projectMapper.toDto(testProject)).thenReturn(changeRefs);
        projectService.update(1L, changeRefs);
        assertThat(testProject.getSource()).isSameAs(newSrc);
        assertThat(testProject.getSeason()).isSameAs(newSeason);

        // 4. restoreImportLifecycle with null endReason
        Project p = new Project();
        p.setId(95L);
        when(projectRepository.findById(95L)).thenReturn(Optional.of(p));
        projectService.restoreImportLifecycle(95L, null, null, null);
        assertThat(p.getEndReason()).isNull();
    }
}
