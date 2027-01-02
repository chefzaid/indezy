package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.UnavailabilityDtos.PeriodView;
import dev.swirlit.indezy.dto.UnavailabilityDtos.PeriodWrite;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.UnavailabilityService;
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

import java.util.List;

/** Global Unavailability / Vacation Planner endpoints. */
@RestController
@RequestMapping("/calendar/unavailability")
@RequiredArgsConstructor
@Tag(name = "Unavailability Planner", description = "Planned vacations, trainings and unavailable periods synced across Indezy")
public class UnavailabilityController {

    private final UnavailabilityService service;
    private final AccessGuard accessGuard;

    @GetMapping
    @Operation(summary = "List planned unavailability periods for the workspace")
    public List<PeriodView> list() {
        return service.list(accessGuard.requireWorkspace(null));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add an unavailability period")
    public PeriodView create(@Valid @RequestBody PeriodWrite body) {
        return service.create(accessGuard.requireWorkspace(null), body);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update an unavailability period")
    public PeriodView update(@PathVariable Long id, @Valid @RequestBody PeriodWrite body) {
        return service.update(accessGuard.requireWorkspace(null), id, body);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete an unavailability period")
    public void delete(@PathVariable Long id, @RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        if (version != null) {
            service.delete(freelanceId, id, version);
        } else {
            service.delete(freelanceId, id);
        }
    }
}
