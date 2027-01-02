package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.SourceDto;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.SourceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/sources")
@RequiredArgsConstructor
@Tag(name = "Sources", description = "Where opportunities come from")
public class SourceController {

    private final SourceService sourceService;
    private final AccessGuard accessGuard;

    public record BulkDeleteRequest(@NotEmpty @Size(max = 500) List<@NotNull Long> ids) {
        public BulkDeleteRequest {
            ids = ids == null ? List.of() : List.copyOf(ids);
        }
    }

    public record MergeRequest(@NotNull Long targetId) {
    }

    @Operation(summary = "List the sources of a workspace")
    @GetMapping("/by-freelance/{freelanceId}")
    public List<SourceDto> getSourcesByFreelanceId(@PathVariable Long freelanceId) {
        accessGuard.requireFreelance(freelanceId);
        return sourceService.findByFreelanceId(freelanceId);
    }

    @Operation(summary = "Get a source")
    @GetMapping("/{id}")
    public SourceDto getSourceById(@PathVariable Long id) {
        accessGuard.requireSource(id);
        return sourceService.findById(id);
    }

    @Operation(summary = "Create a source")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<SourceDto> createSource(@Valid @RequestBody SourceDto sourceDto) {
        sourceDto.setFreelanceId(accessGuard.resolveFreelanceId(sourceDto.getFreelanceId()));
        return new ResponseEntity<>(sourceService.create(sourceDto), HttpStatus.CREATED);
    }

    @Operation(summary = "Update a source")
    @PutMapping("/{id}")
    public SourceDto updateSource(@PathVariable Long id, @Valid @RequestBody SourceDto sourceDto) {
        accessGuard.requireSource(id);
        sourceDto.setFreelanceId(accessGuard.resolveFreelanceId(sourceDto.getFreelanceId()));
        return sourceService.update(id, sourceDto);
    }

    @Operation(summary = "Delete a source", description = "Its opportunities are kept, without a source")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> deleteSource(@PathVariable Long id, @RequestParam(required = false) Long version) {
        accessGuard.requireSource(id);
        if (version != null) {
            sourceService.delete(id, version);
        } else {
            sourceService.delete(id);
        }
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Delete sources in bulk", description = "Their opportunities are kept, without a source")
    @PostMapping("/bulk-delete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> bulkDeleteSources(@Valid @RequestBody BulkDeleteRequest request) {
        request.ids().forEach(accessGuard::requireSource);
        sourceService.deleteAll(request.ids());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Merge a source into another",
        description = "Reassigns every opportunity from the source to the target source, then deletes the source")
    @PostMapping("/{id}/merge")
    public SourceDto mergeSource(@PathVariable Long id, @Valid @RequestBody MergeRequest request) {
        accessGuard.requireSource(id);
        accessGuard.requireSource(request.targetId());
        return sourceService.merge(id, request.targetId());
    }
}
