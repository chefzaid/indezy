package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ContractChecksRequest;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.KanbanBoardDto;
import dev.swirlit.indezy.dto.MissionEndRequest;
import dev.swirlit.indezy.dto.NonSolicitationDto;
import dev.swirlit.indezy.dto.OfferMatchDto;
import dev.swirlit.indezy.dto.ProjectBulkUpdateRequest;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.RefusedBy;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ContractCheckService;
import dev.swirlit.indezy.service.DashboardStatsService;
import dev.swirlit.indezy.service.NonSolicitationService;
import dev.swirlit.indezy.service.ProjectBulkService;
import dev.swirlit.indezy.service.ProjectExportService;
import dev.swirlit.indezy.service.ProjectService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProjectControllerUnitTest {

    @Mock
    private ProjectService projectService;
    @Mock
    private ProjectBulkService projectBulkService;
    @Mock
    private DashboardStatsService dashboardStatsService;
    @Mock
    private ProjectExportService projectExportService;
    @Mock
    private AccessGuard accessGuard;
    @Mock
    private NonSolicitationService nonSolicitationService;
    @Mock
    private ContractCheckService contractCheckService;

    private ProjectController controller;

    @BeforeEach
    void setUp() {
        controller = new ProjectController(projectService, projectBulkService, dashboardStatsService,
            projectExportService, accessGuard, nonSolicitationService, contractCheckService);
    }

    @Test
    void coversAllEndpointsClockInjectionMatchBulkActionsAndCsvExport() {
        controller.setClock(null);
        controller.setClock(Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC));

        ProjectDto dto = new ProjectDto();
        dto.setId(1L);
        dto.setClientId(2L);
        dto.setMiddlemanId(3L);
        dto.setSourceId(4L);
        dto.setSeasonId(5L);

        when(projectService.findByClientId(2L)).thenReturn(List.of(dto));
        assertThat(controller.getProjectsByClientId(2L)).containsExactly(dto);

        when(projectService.match(1L)).thenReturn(null);
        assertThat(controller.getProjectMatch(1L).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        OfferMatchDto match = mock(OfferMatchDto.class);
        when(projectService.match(1L)).thenReturn(match);
        assertThat(controller.getProjectMatch(1L).getBody()).isSameAs(match);

        when(projectService.updateStatus(1L, ProjectStatus.LOST, RefusedBy.RECRUITER, LostReason.RATE_TOO_LOW, null)).thenReturn(dto);
        assertThat(controller.updateProjectStatus(1L, ProjectStatus.LOST, RefusedBy.RECRUITER, LostReason.RATE_TOO_LOW, null)).isSameAs(dto);

        // Bulk updates: SOURCE, SEASON, and ARCHIVE (neither SOURCE nor SEASON)
        ProjectBulkUpdateRequest srcReq = new ProjectBulkUpdateRequest(
            List.of(1L), ProjectBulkUpdateRequest.Action.SOURCE, null, null, null, 4L, null, null);
        when(projectBulkService.apply(srcReq)).thenReturn(1);
        assertThat(controller.bulkUpdate(srcReq)).isEqualTo(Map.of("updated", 1));
        verify(accessGuard).requireSourceIfPresent(4L);

        ProjectBulkUpdateRequest seasonReq = new ProjectBulkUpdateRequest(
            List.of(1L), ProjectBulkUpdateRequest.Action.SEASON, null, null, null, null, null, 5L);
        when(projectBulkService.apply(seasonReq)).thenReturn(1);
        assertThat(controller.bulkUpdate(seasonReq)).isEqualTo(Map.of("updated", 1));
        verify(accessGuard).requireSeasonIfPresent(5L);

        ProjectBulkUpdateRequest archiveReq = new ProjectBulkUpdateRequest(
            List.of(1L), ProjectBulkUpdateRequest.Action.ARCHIVE, null, null, null, null, null, null);
        when(projectBulkService.apply(archiveReq)).thenReturn(1);
        assertThat(controller.bulkUpdate(archiveReq)).isEqualTo(Map.of("updated", 1));

        when(projectService.setArchived(1L, true, null)).thenReturn(dto);
        assertThat(controller.archive(1L, null)).isSameAs(dto);
        when(projectService.setArchived(1L, false, null)).thenReturn(dto);
        assertThat(controller.restore(1L, null)).isSameAs(dto);

        LocalDate end = LocalDate.of(2026, 6, 30);
        when(projectService.endMission(1L, end, "Contract ended", null)).thenReturn(dto);
        assertThat(controller.endMission(1L, new MissionEndRequest(end, "Contract ended"))).isSameAs(dto);

        when(projectService.resumeMission(1L, null)).thenReturn(dto);
        assertThat(controller.resumeMission(1L, null)).isSameAs(dto);

        when(projectService.toggleFavorite(1L, null)).thenReturn(dto);
        assertThat(controller.toggleFavorite(1L, null)).isSameAs(dto);

        when(projectService.renameTag(10L, "Java", "Java 25")).thenReturn(3);
        assertThat(controller.renameTag(10L, new ProjectController.RenameTagRequest("Java", "Java 25"))).isEqualTo(3);

        KanbanBoardDto board = new KanbanBoardDto();
        when(projectService.getKanbanBoard(10L, 5L)).thenReturn(board);
        assertThat(controller.getKanbanBoard(10L, 5L)).isSameAs(board);

        assertThat(controller.reorderKanbanColumn(10L, List.of(1L, 2L)).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(projectService).reorderKanbanColumn(10L, List.of(1L, 2L));

        DashboardStatsDto stats = new DashboardStatsDto();
        when(dashboardStatsService.getDashboardStats(10L, 5L)).thenReturn(stats);
        assertThat(controller.getDashboardStats(10L, 5L)).isSameAs(stats);

        ContractChecksRequest checksReq = new ContractChecksRequest(List.of());
        when(contractCheckService.replace(1L, List.of(), null)).thenReturn(dto);
        assertThat(controller.replaceContractChecks(1L, checksReq)).isSameAs(dto);

        NonSolicitationDto ns = mock(NonSolicitationDto.class);
        when(nonSolicitationService.forFreelance(10L, LocalDate.of(2026, 6, 15))).thenReturn(List.of(ns));
        assertThat(controller.getNonSolicitations(10L)).containsExactly(ns);

        when(projectExportService.buildYearlySummaryCsv(10L, 2026, DocumentLanguage.FR)).thenReturn("a;b\n");
        ResponseEntity<String> csvYear = controller.exportYearlySummary(10L, 2026, DocumentLanguage.FR);
        assertThat(csvYear.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("indezy-summary-2026.csv");
        assertThat(csvYear.getBody()).isEqualTo("a;b\n");

        when(projectExportService.buildYearlySummaryCsv(10L, null, DocumentLanguage.EN)).thenReturn("a,b\n");
        ResponseEntity<String> csvAll = controller.exportYearlySummary(10L, null, DocumentLanguage.EN);
        assertThat(csvAll.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("indezy-summary-all.csv");
    }
}
