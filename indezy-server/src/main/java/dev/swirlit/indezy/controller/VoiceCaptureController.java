package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.ai.VoiceCaptureAiService;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.CommitRequest;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.CommitResponse;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.ParseRequest;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.ParseResponse;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints for Voice-to-CRM Quick Capture parsing and atomic CRM commit. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Voice Capture", description = "Parse dictated or pasted recruiter notes into CRM records")
public class VoiceCaptureController {

    private final VoiceCaptureAiService service;
    private final AccessGuard accessGuard;

    @PostMapping("/ai/capture-note")
    @Operation(summary = "Parse a dictated or pasted call note into structured CRM proposals")
    public ResponseEntity<ParseResponse> parse(@Valid @RequestBody ParseRequest request) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return ResponseEntity.ok(service.parse(SecurityUtils.getCurrentUserId(), freelanceId, request));
    }

    @PostMapping("/crm/capture-commit")
    @Operation(summary = "Save user-approved CRM records from a voice capture in one atomic transaction")
    public ResponseEntity<CommitResponse> commit(@Valid @RequestBody CommitRequest request,
                                                 @org.springframework.web.bind.annotation.RequestParam(required = false) Long projectVersion) {
        return ResponseEntity.ok(service.commit(accessGuard.requireWorkspace(null), request, projectVersion));
    }
}
