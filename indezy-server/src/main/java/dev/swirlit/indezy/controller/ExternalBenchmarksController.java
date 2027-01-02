package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ExternalBenchmarksDtos;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ExternalBenchmarksService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * External Public Benchmarks (French open-data + smart deep links + private Glassdoor snapshots), strictly kept
 * separate from Indezy freelancer reviews.
 */
@RestController
@RequestMapping("/clients/{clientId}/external-benchmarks")
@RequiredArgsConstructor
@Validated
@Tag(name = "External company benchmarks", description = "French open data, smart deep links, and private Glassdoor snapshots")
public class ExternalBenchmarksController {

    private final ExternalBenchmarksService service;
    private final AccessGuard accessGuard;

    @Operation(summary = "Read French open-data signals, deep links, private snapshot, and CDI vs. Freelance gap")
    @GetMapping
    public ExternalBenchmarksDtos.Benchmarks get(@PathVariable Long clientId) {
        return service.getBenchmarks(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), clientId);
    }

    @Operation(summary = "Save or update the workspace's private Glassdoor/external benchmark snapshot for this client")
    @PutMapping("/snapshot")
    public ExternalBenchmarksDtos.Benchmarks saveSnapshot(@PathVariable Long clientId,
                                                          @Valid @RequestBody ExternalBenchmarksDtos.SnapshotRequest request) {
        return service.saveSnapshot(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), clientId, request);
    }

    @Operation(summary = "Delete the workspace's private Glassdoor/external benchmark snapshot for this client")
    @DeleteMapping("/snapshot")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSnapshot(@PathVariable Long clientId,
                               @RequestParam(defaultValue = "GLASSDOOR") @Size(max = 40) String source) {
        service.deleteSnapshot(accessGuard.requireWorkspace(null), clientId, source);
    }
}
