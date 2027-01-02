package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.SubcontractingDtos.EntryView;
import dev.swirlit.indezy.dto.SubcontractingDtos.EntryWrite;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractingSummary;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractorView;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractorWrite;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.SubcontractingService;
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

/** Lightweight mission subcontracting & co-contracting ("Sous-traitance & Groupement") API. */
@RestController
@RequestMapping("/projects/{projectId}/subcontractors")
@RequiredArgsConstructor
@Tag(name = "Subcontracting", description = "Track subcontracted partners, monthly costs and net mission margin")
public class SubcontractingController {

    private final SubcontractingService service;
    private final AccessGuard accessGuard;

    @GetMapping
    @Operation(summary = "Get subcontractors, monthly entries and gross-vs-net mission margin")
    public SubcontractingSummary summary(@PathVariable Long projectId) {
        return service.summary(accessGuard.requireWorkspace(null), projectId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add a subcontracting partner to the mission")
    public SubcontractorView create(@PathVariable Long projectId, @Valid @RequestBody SubcontractorWrite req) {
        return service.createSubcontractor(accessGuard.requireWorkspace(null), projectId, req);
    }

    @PutMapping("/{subId}")
    @Operation(summary = "Update a subcontracting partner")
    public SubcontractorView update(@PathVariable Long projectId, @PathVariable Long subId,
                                    @Valid @RequestBody SubcontractorWrite req) {
        return service.updateSubcontractor(accessGuard.requireWorkspace(null), projectId, subId, req);
    }

    @DeleteMapping("/{subId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a subcontracting partner and its entries")
    public void delete(@PathVariable Long projectId, @PathVariable Long subId, @RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        if (version != null) {
            service.deleteSubcontractor(freelanceId, projectId, subId, version);
        } else {
            service.deleteSubcontractor(freelanceId, projectId, subId);
        }
    }

    @PostMapping("/{subId}/entries")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add a monthly partner cost entry, optionally recording an Expense (FEES)")
    public EntryView addEntry(@PathVariable Long projectId, @PathVariable Long subId,
                              @Valid @RequestBody EntryWrite req) {
        return service.addEntry(accessGuard.requireWorkspace(null), projectId, subId, req);
    }

    @DeleteMapping("/{subId}/entries/{entryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a partner cost entry")
    public void deleteEntry(@PathVariable Long projectId, @PathVariable Long subId, @PathVariable Long entryId,
                            @RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        if (version != null) {
            service.deleteEntry(freelanceId, projectId, subId, entryId, version);
        } else {
            service.deleteEntry(freelanceId, projectId, subId, entryId);
        }
    }
}
