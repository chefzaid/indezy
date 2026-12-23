package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.MissionTransitionDtos.PlanUpdate;
import dev.swirlit.indezy.dto.MissionTransitionDtos.PlanView;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.MissionTransitionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Intercontrat Countdown Playbook (T-60 / T-30 days) API. */
@RestController
@RequestMapping("/projects")
@RequiredArgsConstructor
@Tag(name = "Mission Transition Playbook", description = "T-60 / T-30 intercontrat readiness checklist and auto-clear logic")
public class MissionTransitionController {

    private final MissionTransitionService service;
    private final AccessGuard accessGuard;

    @GetMapping("/transition-plans/active")
    @Operation(summary = "List active triggered intercontrat playbooks for the workspace")
    public List<PlanView> active() {
        return service.activePlans(accessGuard.requireWorkspace(null));
    }

    @GetMapping("/{projectId}/transition-plan")
    @Operation(summary = "Get the transition playbook status and checklist for a mission")
    public PlanView get(@PathVariable Long projectId) {
        return service.get(accessGuard.requireWorkspace(null), projectId);
    }

    @PutMapping("/{projectId}/transition-plan")
    @Operation(summary = "Update checklist progress, scheduled availability flip date, or dismiss state")
    public PlanView update(@PathVariable Long projectId, @Valid @RequestBody PlanUpdate req) {
        return service.update(accessGuard.requireWorkspace(null), projectId, req);
    }
}
