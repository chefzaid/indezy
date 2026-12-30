package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.InterviewStepDto;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.CalendarIcsService;
import dev.swirlit.indezy.service.InterviewStepService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/interview-steps")
@RequiredArgsConstructor
@Tag(name = "Interview Steps", description = "Recruitment steps of an opportunity")
public class InterviewStepController {

    private final InterviewStepService interviewStepService;
    private final AccessGuard accessGuard;
    private CalendarIcsService calendarIcs;

    @Autowired(required = false)
    void setCalendarIcs(CalendarIcsService service) {
        this.calendarIcs = service;
    }

    @Operation(summary = "List the interview steps of a workspace", description = "Optionally with one status")
    @GetMapping("/by-freelance/{freelanceId}")
    public List<InterviewStepDto> getInterviewStepsByFreelanceIdAndStatus(
            @PathVariable Long freelanceId,
            @RequestParam(required = false) StepStatus status) {
        accessGuard.requireFreelance(freelanceId);
        return interviewStepService.findByFreelanceIdAndStatus(freelanceId, status);
    }

    @Operation(summary = "List the interview steps of a project, by date")
    @GetMapping("/by-project/{projectId}/ordered")
    public List<InterviewStepDto> getInterviewStepsByProjectIdOrderByDate(@PathVariable Long projectId) {
        accessGuard.requireProject(projectId);
        return interviewStepService.findByProjectIdOrderByDate(projectId);
    }

    @Operation(summary = "Create an interview step")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<InterviewStepDto> createInterviewStep(@Valid @RequestBody InterviewStepDto interviewStepDto) {
        accessGuard.requireProject(interviewStepDto.getProjectId());
        return new ResponseEntity<>(interviewStepService.create(interviewStepDto), HttpStatus.CREATED);
    }

    @Operation(summary = "Update an interview step")
    @PutMapping("/{id}")
    public InterviewStepDto updateInterviewStep(@PathVariable Long id,
                                                @Valid @RequestBody InterviewStepDto interviewStepDto) {
        accessGuard.requireInterviewStep(id);
        return interviewStepService.update(id, interviewStepDto);
    }

    public record ReorderRequest(
        @jakarta.validation.constraints.NotNull
        @jakarta.validation.constraints.Size(max = 200)
        List<@jakarta.validation.constraints.NotNull Long> stepIds) {
        public ReorderRequest {
            stepIds = stepIds == null ? null : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(stepIds));
        }
    }

    @Operation(summary = "Change the status of an interview step")
    @PatchMapping("/{id}/status")
    public InterviewStepDto updateInterviewStepStatus(@PathVariable Long id,
                                                      @RequestParam StepStatus status,
                                                      @RequestParam(required = false) Long version) {
        accessGuard.requireInterviewStep(id);
        return interviewStepService.updateStatus(id, status, version);
    }

    @Operation(summary = "Reorder the interview steps of an opportunity")
    @PatchMapping("/by-project/{projectId}/reorder")
    public List<InterviewStepDto> reorderSteps(@PathVariable Long projectId,
                                               @Valid @RequestBody ReorderRequest request) {
        accessGuard.requireProject(projectId);
        return interviewStepService.reorder(projectId, request.stepIds());
    }

    @Operation(summary = "Download a single interview step as an .ics file")
    @GetMapping("/{id}/ics")
    public ResponseEntity<String> downloadIcs(@PathVariable Long id) {
        accessGuard.requireInterviewStep(id);
        CalendarIcsService service = this.calendarIcs;
        if (service == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("text/calendar; charset=UTF-8"))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("interview-step-" + id + ".ics").build().toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(service.exportStep(id));
    }

    @Operation(summary = "Delete an interview step")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> deleteInterviewStep(@PathVariable Long id) {
        accessGuard.requireInterviewStep(id);
        interviewStepService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
