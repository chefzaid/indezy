package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.MissionPortalDtos;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.MissionPortalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Owner management of unified per-mission client/ESN portal magic links. */
@RestController
@RequestMapping("/projects/{projectId}/portal-links")
@RequiredArgsConstructor
@Tag(name = "Mission Portal Links", description = "Create, configure, rotate and revoke client/ESN mission portal magic links")
public class MissionPortalController {

    private final MissionPortalService service;
    private final AccessGuard accessGuard;

    @Operation(summary = "List portal links for a mission")
    @GetMapping
    public List<MissionPortalDtos.LinkDto> list(@PathVariable Long projectId) {
        return service.list(accessGuard.requireWorkspace(null), projectId);
    }

    @Operation(summary = "Create a new mission portal magic link (raw token returned once)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MissionPortalDtos.CreatedLink create(@PathVariable Long projectId,
                                                @Valid @RequestBody MissionPortalDtos.CreateRequest request) {
        return service.create(accessGuard.requireWorkspace(null), projectId, request);
    }

    @Operation(summary = "Toggle visible portal modules or update link metadata")
    @PatchMapping("/{id}")
    public MissionPortalDtos.LinkDto patch(@PathVariable Long projectId, @PathVariable Long id,
                                           @Valid @RequestBody MissionPortalDtos.PatchRequest request) {
        return service.patch(accessGuard.requireWorkspace(null), projectId, id, request);
    }

    @Operation(summary = "Rotate a mission portal link's token (invalidates the previous link)")
    @PostMapping("/{id}/rotate")
    public MissionPortalDtos.CreatedLink rotate(@PathVariable Long projectId, @PathVariable Long id,
                                                @RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return version == null ? service.rotate(freelanceId, projectId, id) : service.rotate(freelanceId, projectId, id, version);
    }

    @Operation(summary = "Revoke a mission portal link")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable Long projectId, @PathVariable Long id,
                       @RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        if (version == null) {
            service.revoke(freelanceId, projectId, id);
        } else {
            service.revoke(freelanceId, projectId, id, version);
        }
    }
}
