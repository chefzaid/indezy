package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.model.AutopilotDraft;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.InboxWatcherService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Daily AI autopilot queue and forwarded-email inbox watcher endpoints under {@code /ai}. */
@RestController
@RequestMapping("/ai")
@RequiredArgsConstructor
@Tag(name = "AI", description = "Features using Claude, through Indezy's key within its limits or the member's own")
public class AiAutopilotController {

    private final AccessGuard accessGuard;
    private final AutopilotService autopilot;
    private final InboxWatcherService inboxWatcher;

    /** Optional edits and delivery flags when sending an autopilot draft through Indezy. */
    public record SendDraftRequest(@Size(max = AutopilotDraft.SUBJECT_MAX) String subject,
                                   @Size(max = AutopilotDraft.BODY_MAX) String body,
                                   Boolean track, Boolean copy, Boolean dossier, DocumentLanguage language) {
        @Override
        public String toString() {
            return "SendDraftRequest[track=" + track + ", copy=" + copy + ", dossier=" + dossier + "]";
        }
    }

    @Operation(summary = "The offers the daily autopilot run triaged in the last day, worth applying to first, and whether it is on")
    @GetMapping("/autopilot")
    public AutopilotService.Queue autopilot() {
        return autopilot.queue(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null));
    }

    @Operation(summary = "The autopilot-prepared application pack for a specific feed offer, or 204 when none exists")
    @GetMapping("/autopilot/packs/by-offer/{offerId}")
    public ResponseEntity<AutopilotService.Pack> autopilotPackForOffer(@PathVariable Long offerId) {
        return autopilot.packForOffer(accessGuard.requireWorkspace(null), offerId)
            .map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "Set aside an application the autopilot prepared")
    @DeleteMapping("/autopilot/packs/{id}")
    public ResponseEntity<Void> dismissPack(@PathVariable Long id) {
        autopilot.dismissPack(accessGuard.requireWorkspace(null), id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Send an autopilot draft (with optional edited subject/body) and mark it SENT")
    @PostMapping("/autopilot/drafts/{id}/send")
    public ContactInteractionDto sendDraft(@PathVariable Long id,
                                           @Valid @RequestBody(required = false) SendDraftRequest request) {
        SendDraftRequest body = request == null ? new SendDraftRequest(null, null, false, false, false, null) : request;
        return autopilot.sendDraft(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), id,
            new AutopilotService.SendDraftOptions(body.subject(), body.body(), Boolean.TRUE.equals(body.track()),
                Boolean.TRUE.equals(body.copy()), Boolean.TRUE.equals(body.dossier()), body.language()));
    }

    @Operation(summary = "Set aside a follow-up the autopilot drafted")
    @DeleteMapping("/autopilot/drafts/{id}")
    public ResponseEntity<Void> dismissDraft(@PathVariable Long id) {
        autopilot.dismiss(accessGuard.requireWorkspace(null), id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "The member's inbox watcher address and the emails forwarded to it lately, with what was done")
    @GetMapping("/inbox-watcher")
    public InboxWatcherService.Watcher inboxWatcher() {
        return inboxWatcher.watcher(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null));
    }

    @Operation(summary = "Give the member a new inbox watcher address; the previous one receives nothing from then on")
    @PostMapping("/inbox-watcher/address")
    public InboxWatcherService.Watcher renewInboxAddress(
            @org.springframework.web.bind.annotation.RequestParam(required = false) Long version) {
        return inboxWatcher.renew(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), version);
    }

    @Operation(summary = "Pause/disable the inbox watcher by clearing its private address")
    @DeleteMapping("/inbox-watcher/address")
    public InboxWatcherService.Watcher disableInboxAddress(
            @org.springframework.web.bind.annotation.RequestParam(required = false) Long version) {
        return inboxWatcher.disable(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), version);
    }
}
