package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ContactEmailScheduleService;
import dev.swirlit.indezy.service.ContactEmailService;
import dev.swirlit.indezy.service.InboundEmailService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Base64;
import java.util.List;

/** Emails sent to contacts through Indezy, and the image that tells when a tracked one is opened. */
@RestController
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Contact emails", description = "Emails to contacts sent through Indezy, with open tracking on request")
public class ContactEmailController {

    /** A transparent one-pixel GIF. */
    private static final byte[] PIXEL = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7");
    /** Cap inbound Resend webhook payloads at 256 KB before HMAC verification and JSON parsing. */
    static final int MAX_INBOUND_WEBHOOK_BYTES = 256 * 1024;

    private final ContactEmailService emails;
    private final ContactEmailScheduleService schedule;
    private final dev.swirlit.indezy.service.ProspectionCampaignService campaigns;
    private final AccessGuard accessGuard;
    private final InboundEmailService inbound;

    /** An email to a contact. */
    public record SendRequest(Long projectId, @NotBlank @Size(max = ContactEmailService.SUBJECT_MAX) String subject,
                              @NotBlank @Size(max = ContactEmailService.BODY_MAX) String body, Boolean track, Boolean copy,
                              DocumentLanguage language, Boolean dossier, Long campaignId, Long cvProfileId, Long cvVersionId,
                              DossierLayout cvLayout, DossierFormat cvFormat, Boolean useKeptCv) {

        // Spring MVC logs bodies through toString at DEBUG: never the subject or the message.
        @Override
        public String toString() {
            return "SendRequest[projectId=" + projectId + ", track=" + track + "]";
        }
    }

    @Operation(summary = "Whether email can go from Indezy, and how many went for the workspace in the last 24 hours")
    @GetMapping("/contacts/emails/status")
    public ContactEmailService.Status status() {
        return emails.status(accessGuard.requireWorkspace(null));
    }

    @Operation(summary = "Email a contact through Indezy", description = "Recorded as an exchange from the freelancer; tracked on request")
    @PostMapping("/contacts/{contactId}/emails")
    public ContactInteractionDto send(@PathVariable Long contactId, @Valid @RequestBody SendRequest request) {
        accessGuard.requireContact(contactId);
        accessGuard.requireProjectIfPresent(request.projectId());
        Long workspace = accessGuard.requireWorkspace(null);
        Long campaign = request.campaignId() == null ? null : campaigns.require(workspace, request.campaignId());
        return emails.send(SecurityUtils.getCurrentUserId(), workspace, contactId, new ContactEmailService.Message(
            request.projectId(), request.subject(), request.body(), Boolean.TRUE.equals(request.track()), Boolean.TRUE.equals(request.copy()),
            request.language(), Boolean.TRUE.equals(request.dossier()), campaign, request.cvProfileId(), request.cvVersionId(),
            request.cvLayout(), request.cvFormat(), Boolean.TRUE.equals(request.useKeptCv())));
    }

    /** The CV profile an email would carry, when there is one. */
    public record AttachedCv(Long profileId, String name) {
    }

    @Operation(summary = "The CV profile an email to the contact would carry, closest to what their company asks for",
        description = "About the opportunity when one is given; 204 without a CV profile")
    @GetMapping("/contacts/{contactId}/emails/cv-profile")
    public ResponseEntity<AttachedCv> cvProfile(@PathVariable Long contactId, @RequestParam(required = false) Long projectId) {
        accessGuard.requireContact(contactId);
        accessGuard.requireProjectIfPresent(projectId);
        return emails.cvProfileFor(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), contactId, projectId)
            .map(profile -> ResponseEntity.ok(new AttachedCv(profile.id(), profile.name()))).orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** The CV profile an email to a contact would carry. */
    public record TargetCv(Long contactId, Long id, String name) {
    }

    @Operation(summary = "The CV profile an email to each contact would carry, closest to what their company asks for",
        description = "100 contacts at most; a contact without a profile to carry is left out")
    @GetMapping("/contacts/emails/cv-profiles")
    public List<TargetCv> cvProfiles(@RequestParam @Size(max = 100) List<@NotNull Long> contactIds) {
        accessGuard.requireContacts(contactIds);
        return emails.cvProfilesFor(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), contactIds).entrySet().stream()
            .map(entry -> new TargetCv(entry.getKey(), entry.getValue().id(), entry.getValue().name())).toList();
    }

    /** A campaign to start: what it is called (the emails' subject). */
    public record CampaignRequest(@Size(max = dev.swirlit.indezy.model.ProspectionCampaign.NAME_MAX) String name) {
    }

    @Operation(summary = "Start a prospection campaign, its emails then sent or planned with its id")
    @PostMapping("/contacts/emails/campaigns")
    public dev.swirlit.indezy.service.ProspectionCampaignService.Campaign startCampaign(@Valid @RequestBody CampaignRequest request) {
        return campaigns.start(accessGuard.requireWorkspace(null), request.name());
    }

    @Operation(summary = "The workspace's latest campaigns and what came of them",
        description = "Emails sent and waiting, contacts who answered since, opportunities opened since with their companies, missions won")
    @GetMapping("/contacts/emails/campaigns")
    public List<dev.swirlit.indezy.service.ProspectionCampaignService.Campaign> campaigns() {
        return campaigns.list(accessGuard.requireWorkspace(null));
    }

    @Operation(summary = "The contacts of the ESNs the workspace worked with, who have an address",
        description = "Whom to tell of an availability, by company then name")
    @GetMapping("/contacts/emails/availability-recipients")
    public List<ContactEmailService.Recipient> availabilityRecipients() {
        return emails.availabilityRecipients(accessGuard.requireWorkspace(null));
    }

    /** One email of a plan, written for its contact. */
    public record ScheduledDraft(@NotNull Long contactId, @NotBlank @Size(max = ContactEmailService.SUBJECT_MAX) String subject,
                                 @NotBlank @Size(max = ContactEmailService.BODY_MAX) String body, Long cvProfileId) {

        // Spring MVC logs bodies through toString at DEBUG: never the subject or the message.
        @Override
        public String toString() {
            return "ScheduledDraft[contactId=" + contactId + "]";
        }
    }

    /** Emails to send later, spread over working days. */
    public record ScheduleRequest(@NotEmpty @Size(max = 100) List<@Valid @NotNull ScheduledDraft> emails, Boolean dossier, DocumentLanguage language,
                                  @Min(1) @Max(10) int days, @Min(1) @Max(ContactEmailService.DAILY_MAX) int dailyMax, Long campaignId,
                                  Long cvProfileId) {

        public ScheduleRequest {
            emails = emails == null ? null : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(emails));
        }

        @Override
        public String toString() {
            return "ScheduleRequest[count=" + (emails == null ? 0 : emails.size()) + ", days=" + days + ", dailyMax=" + dailyMax + "]";
        }
    }

    @Operation(summary = "Send emails to contacts later, spread over working days",
        description = "Monday to Friday but public holidays, 9:00 to 17:00 in Paris, at most dailyMax a day; each recorded when it goes")
    @PostMapping("/contacts/emails/scheduled")
    public List<ContactEmailScheduleService.Waiting> schedule(@Valid @RequestBody ScheduleRequest request) {
        accessGuard.requireContacts(request.emails().stream().map(ScheduledDraft::contactId).toList());
        Long workspace = accessGuard.requireWorkspace(null);
        Long campaign = request.campaignId() == null ? null : campaigns.require(workspace, request.campaignId());
        return schedule.schedule(SecurityUtils.getCurrentUserId(), workspace, new ContactEmailScheduleService.Plan(
            request.emails().stream().map(email -> new ContactEmailScheduleService.Draft(email.contactId(), email.subject(), email.body(), email.cvProfileId()))
                .toList(),
            Boolean.TRUE.equals(request.dossier()), request.language(), request.days(), request.dailyMax(), campaign, request.cvProfileId()));
    }

    /** A campaign's reminders, one per contact, written for each. */
    public record ReminderRequest(@NotNull Long campaignId, @NotEmpty @Size(max = 100) List<@Valid @NotNull ScheduledDraft> emails,
                                  DocumentLanguage language) {

        public ReminderRequest {
            emails = emails == null ? null : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(emails));
        }

        @Override
        public String toString() {
            return "ReminderRequest[campaignId=" + campaignId + ", count=" + (emails == null ? 0 : emails.size()) + "]";
        }
    }

    @Operation(summary = "Remind a campaign's contacts who did not answer, 5 working days after its first email to each",
        description = "Each goes only if the first email went and the contact was not in touch otherwise since; cancelled like any waiting email")
    @PostMapping("/contacts/emails/reminders")
    public List<ContactEmailScheduleService.Waiting> remind(@Valid @RequestBody ReminderRequest request) {
        accessGuard.requireContacts(request.emails().stream().map(ScheduledDraft::contactId).toList());
        Long workspace = accessGuard.requireWorkspace(null);
        Long campaign = campaigns.require(workspace, request.campaignId());
        return schedule.remind(SecurityUtils.getCurrentUserId(), workspace, campaign,
            request.emails().stream().map(email -> new ContactEmailScheduleService.Draft(email.contactId(), email.subject(), email.body())).toList(),
            request.language() == null ? DocumentLanguage.FR : request.language());
    }

    @Operation(summary = "The workspace's emails waiting to go, the soonest first")
    @GetMapping("/contacts/emails/scheduled")
    public List<ContactEmailScheduleService.Waiting> waiting() {
        return schedule.waiting(accessGuard.requireWorkspace(null));
    }

    @Operation(summary = "Cancel or dismiss a scheduled/failed email")
    @DeleteMapping("/contacts/emails/scheduled/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable Long id) {
        schedule.cancel(accessGuard.requireWorkspace(null), id);
    }

    @Operation(summary = "Bulk cancel scheduled/failed emails (by ids, or all waiting when ids is omitted)")
    @DeleteMapping("/contacts/emails/scheduled")
    public java.util.Map<String, Integer> cancelBulk(@RequestParam(required = false) @Size(max = 200) List<@NotNull Long> ids) {
        return java.util.Map.of("cancelled", schedule.cancelBulk(accessGuard.requireWorkspace(null), ids));
    }

    @Operation(summary = "Cancel all waiting scheduled emails of a prospection campaign")
    @DeleteMapping("/contacts/emails/scheduled/campaign/{campaignId}")
    public java.util.Map<String, Integer> cancelCampaign(@PathVariable Long campaignId) {
        return java.util.Map.of("cancelled", schedule.cancelCampaign(accessGuard.requireWorkspace(null), campaignId));
    }

    @Operation(summary = "Retry a failed scheduled email")
    @PostMapping("/contacts/emails/scheduled/{id}/retry")
    public ContactEmailScheduleService.Waiting retryScheduled(@PathVariable Long id,
                                                              @RequestParam(required = false) Long version) {
        return version == null ?
            schedule.retryFailed(accessGuard.requireWorkspace(null), id) :
            schedule.retryFailed(accessGuard.requireWorkspace(null), id, version);
    }

    @Operation(summary = "Resend's webhook for an answer to an email sent from Indezy",
        description = "Signed by Resend (Svix headers); an answer to a reply address marks the email answered and is forwarded to the member")
    @PostMapping(value = "/public/emails/inbound", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> inbound(@RequestHeader(value = "svix-id", required = false) @jakarta.validation.constraints.Size(max = 200) String id,
            @RequestHeader(value = "svix-timestamp", required = false) @jakarta.validation.constraints.Size(max = 200) String timestamp,
            @RequestHeader(value = "svix-signature", required = false) @jakarta.validation.constraints.Size(max = 1024) String signature,
            @RequestBody String body) throws InterruptedException {
        if (body != null && body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_INBOUND_WEBHOOK_BYTES) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        InboundEmailService.Outcome outcome = inbound.receive(new InboundEmailService.Delivery(id, timestamp, signature, body));
        return outcome == InboundEmailService.Outcome.REFUSED ? ResponseEntity.status(HttpStatus.UNAUTHORIZED).build() :
            ResponseEntity.noContent().build();
    }

    @Operation(summary = "The page of a prospecting email's objection link, asking to confirm", description = "Changes nothing by itself")
    @GetMapping(value = "/public/emails/object/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> objectionPage(@PathVariable @Size(max = 160) String token) {
        java.util.Optional<ContactEmailService.Objection> objection = validToken(token) ? emails.objection(token) : java.util.Optional.empty();
        if (objection.isEmpty()) {
            return objectionAnswer(HttpStatus.NOT_FOUND, "Lien inconnu", "Ce lien n'existe pas ou plus.", "This link does not exist.", null);
        }
        String sender = ContactEmailPages.escape(objection.get().senderName());
        return objectionAnswer(HttpStatus.OK, "Ne plus être contacté", "Ne plus recevoir d'e-mail de " + sender + " ?",
            "Stop receiving emails from " + sender + "?", token);
    }

    @Operation(summary = "Object to being contacted again through a prospecting email's link",
        description = "Marks the contact as asking not to be contacted; the same answer when objected already")
    @org.springframework.web.bind.annotation.PostMapping(value = "/public/emails/object/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> object(@PathVariable @Size(max = 160) String token) {
        if (!validToken(token) || !emails.object(token)) {
            return objectionAnswer(HttpStatus.NOT_FOUND, "Lien inconnu", "Ce lien n'existe pas ou plus.", "This link does not exist.", null);
        }
        return objectionAnswer(HttpStatus.OK, "C'est noté", "Vous ne serez plus contacté.", "You will not be contacted again.", null);
    }

    private static boolean validToken(String token) {
        return token.length() == 43 && token.matches("[A-Za-z0-9_-]+");
    }

    private static ResponseEntity<String> objectionAnswer(HttpStatus status, String title, String french, String english, String formToken) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).contentType(MediaType.TEXT_HTML)
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'")
            .header("X-Robots-Tag", "noindex").body(ContactEmailPages.page(title, french, english, formToken));
    }

    @Operation(summary = "The tracking image of an email sent through Indezy", description = "Counts an open; the same image for any token")
    @GetMapping(value = "/public/emails/{token}.gif", produces = MediaType.IMAGE_GIF_VALUE)
    public ResponseEntity<byte[]> pixel(@PathVariable @Size(max = 160) String token) {
        if (token.length() == 43 && token.matches("[A-Za-z0-9_-]+")) {
            emails.opened(token);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_GIF).body(PIXEL.clone());
    }
}
