package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ContractChecksRequest;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.KanbanBoardDto;
import dev.swirlit.indezy.dto.MissionEndRequest;
import dev.swirlit.indezy.dto.NonSolicitationDto;
import dev.swirlit.indezy.dto.OfferMatchDto;
import dev.swirlit.indezy.dto.ProjectBulkUpdateRequest;
import dev.swirlit.indezy.dto.ProjectDto;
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
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/projects")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Projects", description = "Opportunities, the Kanban pipeline and the dashboard")
public class ProjectController {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final ProjectService projectService;
    private final ProjectBulkService projectBulkService;
    private final DashboardStatsService dashboardStatsService;
    private final ProjectExportService projectExportService;
    private final AccessGuard accessGuard;
    private final NonSolicitationService nonSolicitationService;
    private final ContractCheckService contractCheckService;
    private Clock clock = Clock.systemUTC();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setClock(Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    @Operation(summary = "List the projects of a workspace")
    @GetMapping("/by-freelance/{freelanceId}")
    public ResponseEntity<List<ProjectDto>> getProjectsByFreelanceId(@PathVariable Long freelanceId,
                                                                     @RequestParam(required = false) @jakarta.validation.constraints.Min(0) Integer page,
                                                                     @RequestParam(required = false) @jakarta.validation.constraints.Min(1)
                                                                     @jakarta.validation.constraints.Max(OptionalPagination.MAX_SIZE) Integer size) {
        accessGuard.requireFreelance(freelanceId);
        return OptionalPagination.slice(projectService.findByFreelanceId(freelanceId), page, size);
    }

    @Operation(summary = "List the projects of a client")
    @GetMapping("/by-client/{clientId}")
    public List<ProjectDto> getProjectsByClientId(@PathVariable Long clientId) {
        accessGuard.requireClient(clientId);
        return projectService.findByClientId(clientId);
    }

    @Operation(summary = "Get a project")
    @GetMapping("/{id}")
    public ProjectDto getProjectById(@PathVariable Long id) {
        accessGuard.requireProject(id);
        return projectService.findById(id);
    }

    @Operation(summary = "Weighted 4-axis profile match for an opportunity (skills, rate, location, availability)",
        description = "204 when the profile has no skills configured")
    @GetMapping("/{id}/match")
    public ResponseEntity<OfferMatchDto> getProjectMatch(@PathVariable Long id) {
        accessGuard.requireProject(id);
        OfferMatchDto match = projectService.match(id);
        return match == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(match);
    }

    @Operation(summary = "Create a project",
        description = "Without a season, the project joins the season running today (if any)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ProjectDto> createProject(@Valid @RequestBody ProjectDto projectDto) {
        projectDto.setFreelanceId(accessGuard.resolveFreelanceId(projectDto.getFreelanceId()));
        accessGuard.requireClient(projectDto.getClientId());
        requireReferences(projectDto);
        return new ResponseEntity<>(projectService.create(projectDto), HttpStatus.CREATED);
    }

    @Operation(summary = "Replace a project")
    @PutMapping("/{id}")
    public ProjectDto updateProject(@PathVariable Long id, @Valid @RequestBody ProjectDto projectDto) {
        accessGuard.requireProject(id);
        accessGuard.requireClientIfPresent(projectDto.getClientId());
        requireReferences(projectDto);
        return projectService.update(id, projectDto);
    }

    @Operation(summary = "Delete a project", description = "Its interview steps and journal notes go with it")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> deleteProject(@PathVariable Long id, @RequestParam(required = false) Long version) {
        accessGuard.requireProject(id);
        if (version != null) {
            projectService.delete(id, version);
        } else {
            projectService.delete(id);
        }
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Move a project to another pipeline stage")
    @PatchMapping("/{id}/status")
    public ProjectDto updateProjectStatus(@PathVariable Long id,
                                          @RequestParam ProjectStatus status,
                                          @RequestParam(required = false) RefusedBy refusedBy,
                                          @RequestParam(required = false) LostReason lostReason,
                                          @RequestParam(required = false) Long version) {
        accessGuard.requireProject(id);
        return projectService.updateStatus(id, status, refusedBy, lostReason, version);
    }

    @Operation(summary = "Change the status, source, season or tags of several opportunities, or archive, restore or delete them, at once")
    @PatchMapping("/bulk")
    public Map<String, Integer> bulkUpdate(@Valid @RequestBody ProjectBulkUpdateRequest request) {
        accessGuard.requireProjects(request.projectIds());
        if (request.action() == ProjectBulkUpdateRequest.Action.SOURCE) {
            accessGuard.requireSourceIfPresent(request.sourceId());
        }
        if (request.action() == ProjectBulkUpdateRequest.Action.SEASON) {
            accessGuard.requireSeasonIfPresent(request.seasonId());
        }
        return Map.of("updated", projectBulkService.apply(request));
    }

    @Operation(summary = "Archive an opportunity: it leaves the Kanban board and keeps its status")
    @PatchMapping("/{id}/archive")
    public ProjectDto archive(@PathVariable Long id, @RequestParam(required = false) Long version) {
        accessGuard.requireProject(id);
        return projectService.setArchived(id, true, version);
    }

    @Operation(summary = "End a won mission on a day, saying why")
    @PatchMapping("/{id}/end")
    public ProjectDto endMission(@PathVariable Long id, @Valid @RequestBody MissionEndRequest request) {
        accessGuard.requireProject(id);
        return projectService.endMission(id, request.endedOn(), request.reason(), request.version());
    }

    @Operation(summary = "Put a mission ended by mistake back in progress")
    @PatchMapping("/{id}/resume")
    public ProjectDto resumeMission(@PathVariable Long id, @RequestParam(required = false) Long version) {
        accessGuard.requireProject(id);
        return projectService.resumeMission(id, version);
    }

    @Operation(summary = "Restore an archived opportunity to its Kanban column")
    @PatchMapping("/{id}/restore")
    public ProjectDto restore(@PathVariable Long id, @RequestParam(required = false) Long version) {
        accessGuard.requireProject(id);
        return projectService.setArchived(id, false, version);
    }

    @Operation(summary = "Pin or unpin a project at the top of its Kanban column")
    @PatchMapping("/{id}/favorite")
    public ProjectDto toggleFavorite(@PathVariable Long id, @RequestParam(required = false) Long version) {
        accessGuard.requireProject(id);
        return projectService.toggleFavorite(id, version);
    }

    @Operation(summary = "Rename a skill tag on every project of a workspace")
    @PutMapping("/by-freelance/{freelanceId}/tags/rename")
    public int renameTag(@PathVariable Long freelanceId, @Valid @RequestBody RenameTagRequest body) {
        accessGuard.requireFreelance(freelanceId);
        return projectService.renameTag(freelanceId, body.from(), body.to());
    }

    @Operation(summary = "Kanban board", description = "Projects grouped by status, optionally for one season")
    @GetMapping("/kanban/{freelanceId}")
    public KanbanBoardDto getKanbanBoard(@PathVariable Long freelanceId,
                                         @RequestParam(required = false) Long seasonId) {
        accessGuard.requireFreelance(freelanceId);
        accessGuard.requireSeasonIfPresent(seasonId);
        return projectService.getKanbanBoard(freelanceId, seasonId);
    }

    @Operation(summary = "Persist the manual order of a Kanban column")
    @PutMapping("/kanban/{freelanceId}/reorder")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> reorderKanbanColumn(@PathVariable Long freelanceId,
                                                    @RequestBody @NotNull @Size(max = ProjectService.KANBAN_REORDER_MAX)
                                                    List<Long> orderedProjectIds) {
        accessGuard.requireFreelance(freelanceId);
        projectService.reorderKanbanColumn(freelanceId, orderedProjectIds);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Dashboard statistics", description = "For all time, or for one season")
    @GetMapping("/stats/dashboard/{freelanceId}")
    public DashboardStatsDto getDashboardStats(@PathVariable Long freelanceId,
                                               @RequestParam(required = false) Long seasonId) {
        accessGuard.requireFreelance(freelanceId);
        accessGuard.requireSeasonIfPresent(seasonId);
        return dashboardStatsService.getDashboardStats(freelanceId, seasonId);
    }

    @Operation(summary = "Replace a mission's contract checklist", description = "Each point at most once, with an optional note")
    @PutMapping("/{id}/contract-checks")
    public ProjectDto replaceContractChecks(@PathVariable Long id, @Valid @RequestBody ContractChecksRequest request) {
        accessGuard.requireProject(id);
        return contractCheckService.replace(id, request.checks(), request.version());
    }

    @Operation(summary = "Opportunities a non-solicitation clause covers",
        description = "Those for the end client of a mission signed through an ESN, offered directly or by another ESN, while the clause runs")
    @GetMapping("/non-solicitation/{freelanceId}")
    public List<NonSolicitationDto> getNonSolicitations(@PathVariable Long freelanceId) {
        accessGuard.requireFreelance(freelanceId);
        return nonSolicitationService.forFreelance(freelanceId, LocalDate.now(clock.withZone(PARIS)));
    }

    @Operation(summary = "Accountant CSV summary", description = "All projects, or those of one year; in French with semicolons, in English with commas")
    @GetMapping("/export/csv/{freelanceId}")
    public ResponseEntity<String> exportYearlySummary(@PathVariable Long freelanceId,
                                                      @RequestParam(required = false) @Min(2000) @Max(2100) Integer year,
                                                      @RequestParam(defaultValue = "FR") DocumentLanguage language) {
        accessGuard.requireFreelance(freelanceId);
        String filename = "indezy-summary-" + (year != null ? year : "all") + ".csv";
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
            .body(projectExportService.buildYearlySummaryCsv(freelanceId, year, language));
    }

    /** Optional references of a project must belong to the caller's workspace. */
    private void requireReferences(ProjectDto projectDto) {
        accessGuard.requireClientIfPresent(projectDto.getMiddlemanId());
        accessGuard.requireSourceIfPresent(projectDto.getSourceId());
        accessGuard.requireSeasonIfPresent(projectDto.getSeasonId());
    }

    public record RenameTagRequest(@NotBlank @Size(max = 60) String from, @NotBlank @Size(max = 60) String to) { }
}
