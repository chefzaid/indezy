package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.MissionLogDtos.EntryView;
import dev.swirlit.indezy.dto.MissionLogDtos.EntryWrite;
import dev.swirlit.indezy.dto.MissionLogDtos.SynthesisResponse;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.MissionLogService;
import dev.swirlit.indezy.util.SecurityUtils;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Weekly Mission Log ("Journal de mission") CRUD and impact synthesis API. */
@RestController
@RequestMapping("/projects/{projectId}/mission-log")
@RequiredArgsConstructor
@Tag(name = "Mission Log", description = "Weekly mission accomplishments for CRA summaries, renewals and CV updates")
public class MissionLogController {

    private final MissionLogService service;
    private final AccessGuard accessGuard;

    @GetMapping
    @Operation(summary = "List weekly mission log entries")
    public List<EntryView> list(@PathVariable Long projectId) {
        return service.list(accessGuard.requireWorkspace(null), projectId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add a weekly mission log entry")
    public EntryView create(@PathVariable Long projectId, @Valid @RequestBody EntryWrite request) {
        return service.create(accessGuard.requireWorkspace(null), projectId, request);
    }

    @PutMapping("/{entryId}")
    @Operation(summary = "Update a weekly mission log entry")
    public EntryView update(@PathVariable Long projectId, @PathVariable Long entryId,
                            @Valid @RequestBody EntryWrite request) {
        return service.update(accessGuard.requireWorkspace(null), projectId, entryId, request);
    }

    @DeleteMapping("/{entryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a weekly mission log entry")
    public void delete(@PathVariable Long projectId, @PathVariable Long entryId) {
        service.delete(accessGuard.requireWorkspace(null), projectId, entryId);
    }

    @PostMapping("/synthesize")
    @Operation(summary = "Synthesize logged weeks into 3-5 impact bullets for renewal or CV updates")
    public SynthesisResponse synthesize(@PathVariable Long projectId) {
        return service.synthesize(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), projectId);
    }
}
