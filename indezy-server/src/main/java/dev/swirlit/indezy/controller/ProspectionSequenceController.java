package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ProspectionSequenceDtos.CreateSequenceRequest;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.RecipientView;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.SequenceView;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ProspectionSequenceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Multi-step prospection drip sequences API with per-recipient Pause/Resume and auto-stop. */
@RestController
@RequestMapping("/prospection-sequences")
@RequiredArgsConstructor
@Tag(name = "Prospection Sequences", description = "1-to-3 step follow-up sequences with automatic stop on reply or DNC")
public class ProspectionSequenceController {

    private final ProspectionSequenceService service;
    private final AccessGuard accessGuard;

    @GetMapping
    @Operation(summary = "List multi-step prospection sequences")
    public List<SequenceView> list() {
        return service.list(accessGuard.requireWorkspace(null));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a multi-step prospection sequence and enroll contacts")
    public SequenceView create(@Valid @RequestBody CreateSequenceRequest request) {
        return service.create(accessGuard.requireWorkspace(null), request);
    }

    @GetMapping("/{campaignId}")
    @Operation(summary = "Get a sequence's steps and per-recipient live status")
    public SequenceView get(@PathVariable Long campaignId) {
        return service.get(accessGuard.requireWorkspace(null), campaignId);
    }

    @PostMapping("/{campaignId}/recipients/{recipientId}/pause")
    @Operation(summary = "Pause follow-ups for one recipient")
    public RecipientView pause(@PathVariable Long campaignId, @PathVariable Long recipientId,
                               @org.springframework.web.bind.annotation.RequestParam(required = false) Long version) {
        return version == null ?
            service.pauseRecipient(accessGuard.requireWorkspace(null), campaignId, recipientId) :
            service.pauseRecipient(accessGuard.requireWorkspace(null), campaignId, recipientId, version);
    }

    @PostMapping("/{campaignId}/recipients/{recipientId}/resume")
    @Operation(summary = "Resume follow-ups for a paused recipient")
    public RecipientView resume(@PathVariable Long campaignId, @PathVariable Long recipientId,
                                @org.springframework.web.bind.annotation.RequestParam(required = false) Long version) {
        return version == null ?
            service.resumeRecipient(accessGuard.requireWorkspace(null), campaignId, recipientId) :
            service.resumeRecipient(accessGuard.requireWorkspace(null), campaignId, recipientId, version);
    }
}
