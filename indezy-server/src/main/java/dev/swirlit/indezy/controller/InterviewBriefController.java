package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.InterviewBriefDtos.InterviewBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.NotesPatch;
import dev.swirlit.indezy.dto.InterviewBriefDtos.StepBrief;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.InterviewBriefService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Composite briefing and live notes endpoints for the Interview Cheat Sheet focus view. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Interview Cheat Sheet", description = "Single-payload interview preparation brief and live notes persistence")
public class InterviewBriefController {

    private final InterviewBriefService service;
    private final AccessGuard accessGuard;

    @GetMapping("/projects/{projectId}/interview-brief/{stepId}")
    @Operation(summary = "Load composite interview cheat sheet payload for an opportunity step")
    public InterviewBrief getBrief(@PathVariable Long projectId, @PathVariable Long stepId) {
        return service.getBrief(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), projectId, stepId);
    }

    @PatchMapping("/interview-steps/{stepId}/notes")
    @Operation(summary = "Quick-save live interview notes on an interview step")
    public StepBrief patchNotes(@PathVariable Long stepId, @Valid @RequestBody NotesPatch body) {
        return service.patchNotes(accessGuard.requireWorkspace(null), stepId, body);
    }
}
