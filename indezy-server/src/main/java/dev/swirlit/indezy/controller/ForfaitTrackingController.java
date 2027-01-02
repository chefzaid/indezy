package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ForfaitTrackingDtos.DraftedMilestoneInvoice;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneSummary;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneView;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneWrite;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeEntryView;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeEntryWrite;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeTrackingSummary;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ForfaitTrackingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Fixed-price (FORFAIT) milestone billing and private effective-TJM time tracking API. */
@RestController
@RequestMapping("/projects/{projectId}")
@RequiredArgsConstructor
@Tag(name = "Forfait Milestones & Effective TJM", description = "Payment milestones, 1-click invoice drafting and private time tracking")
public class ForfaitTrackingController {

    private final ForfaitTrackingService service;
    private final AccessGuard accessGuard;

    @GetMapping("/milestones")
    @Operation(summary = "List project milestones and allocation totals")
    public MilestoneSummary listMilestones(@PathVariable Long projectId) {
        return service.listMilestones(accessGuard.requireWorkspace(null), projectId);
    }

    @PostMapping("/milestones")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a payment milestone")
    public MilestoneView createMilestone(@PathVariable Long projectId, @Valid @RequestBody MilestoneWrite req) {
        return service.createMilestone(accessGuard.requireWorkspace(null), projectId, req);
    }

    @PutMapping("/milestones/{milestoneId}")
    @Operation(summary = "Update a payment milestone")
    public MilestoneView updateMilestone(@PathVariable Long projectId, @PathVariable Long milestoneId,
                                         @Valid @RequestBody MilestoneWrite req) {
        return service.updateMilestone(accessGuard.requireWorkspace(null), projectId, milestoneId, req);
    }

    @DeleteMapping("/milestones/{milestoneId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a payment milestone")
    public void deleteMilestone(@PathVariable Long projectId, @PathVariable Long milestoneId,
                                @RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        if (version != null) {
            service.deleteMilestone(freelanceId, projectId, milestoneId, version);
        } else {
            service.deleteMilestone(freelanceId, projectId, milestoneId);
        }
    }

    @PostMapping("/milestones/{milestoneId}/invoice")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Draft an invoice for a milestone and link it")
    public DraftedMilestoneInvoice draftInvoice(@PathVariable Long projectId, @PathVariable Long milestoneId,
                                                @RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return version == null ? service.draftInvoice(freelanceId, projectId, milestoneId) :
            service.draftInvoice(freelanceId, projectId, milestoneId, version);
    }

    @GetMapping("/time-entries")
    @Operation(summary = "List private time entries and compute real effective daily rate")
    public TimeTrackingSummary listTimeEntries(@PathVariable Long projectId) {
        return service.listTimeEntries(accessGuard.requireWorkspace(null), projectId);
    }

    @PostMapping("/time-entries")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Log private time worked on a fixed-price mission")
    public TimeEntryView addTimeEntry(@PathVariable Long projectId, @Valid @RequestBody TimeEntryWrite req) {
        return service.addTimeEntry(accessGuard.requireWorkspace(null), projectId, req);
    }

    @DeleteMapping("/time-entries/{entryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a private time entry")
    public void deleteTimeEntry(@PathVariable Long projectId, @PathVariable Long entryId,
                                @RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        if (version != null) {
            service.deleteTimeEntry(freelanceId, projectId, entryId, version);
        } else {
            service.deleteTimeEntry(freelanceId, projectId, entryId);
        }
    }
}
