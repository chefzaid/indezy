package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.ForwardedExpenseDraft;
import dev.swirlit.indezy.model.InboxEmail;
import dev.swirlit.indezy.model.NetworkIdea;
import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.InboxEmailAction;
import dev.swirlit.indezy.model.enums.InboxEmailKind;
import dev.swirlit.indezy.model.enums.NetworkIdeaStatus;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ForwardedExpenseDraftRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 14 HTTP integration suite verifying unlinked GDPR PII export/erasure across bookings, testimonials,
 * forwarded expense drafts, inbox emails, and activity-report validators, {@code network_ideas} in user export,
 * optimistic locking on {@code ActivityReport.submit}, {@code ForfaitTracking.draftInvoice},
 * {@code Invoice.reminded}, {@code MissionPortal.{rotate,revoke}}, and {@code Webhook.rotateSecret},
 * foreign {@code cvProfileId} rejection on scheduled emails, and Pass 14 Bean Validation bounds.
 */
class Pass14FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private BookingRepository bookings;

    @Autowired
    private TestimonialRepository testimonials;

    @Autowired
    private ForwardedExpenseDraftRepository forwardedDrafts;

    @Autowired
    private InboxEmailRepository inboxEmails;

    @Autowired
    private ActivityReportRepository activityReports;

    @Autowired
    private NetworkIdeaRepository networkIdeas;

    private static long versionOf(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Object v = response.getBody().get("version");
        assertThat(v).isInstanceOf(Number.class);
        return ((Number) v).longValue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void unlinkedGdprContactExportAndErasureScrubsAllFiveSurfacesAndUserExportIncludesIdeas() {
        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Unlinked Client", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        String email = "Unlinked.Contact@gdpr.test";
        ResponseEntity<Map> contact = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Sophie", "lastName", "Laurent", "email", email,
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long contactId = idOf(contact);

        ResponseEntity<Map> project = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Principal Engineer", "dailyRate", 800, "status", "WON",
                "clientId", clientId, "freelanceId", alice.freelanceId(), "startDate", "2026-01-05"), Map.class);
        long projectId = idOf(project);

        // Unlinked Booking (contactId = null, email matches case-insensitively)
        Booking booking = new Booking();
        booking.setFreelanceId(alice.freelanceId());
        booking.setStartsAt(Instant.now().plusSeconds(7200));
        booking.setEndsAt(Instant.now().plusSeconds(10800));
        booking.setName("Sophie Laurent");
        booking.setEmail("sophie.unlinked@other.test");
        booking.setEmail("unlinked.contact@gdpr.test");
        booking.setCompany("Unlinked Client");
        Booking savedBooking = bookings.saveAndFlush(booking);

        // Unlinked Testimonial (contactId = null, recipientEmail matches)
        Testimonial testimonial = new Testimonial();
        testimonial.setFreelanceId(alice.freelanceId());
        testimonial.setRecipientName("Sophie Laurent");
        testimonial.setRecipientEmail("UNLINKED.CONTACT@GDPR.TEST");
        testimonial.setStatus(TestimonialStatus.APPROVED);
        testimonial.setText("Outstanding work!");
        testimonial.setExpiresAt(Instant.now().plusSeconds(86400));
        Testimonial savedTestimonial = testimonials.saveAndFlush(testimonial);

        // ForwardedExpenseDraft matching senderEmail
        ForwardedExpenseDraft draft = new ForwardedExpenseDraft();
        draft.setFreelanceId(alice.freelanceId());
        draft.setInboundEmailId("p14-gdpr-inbound-1");
        draft.setSenderEmail("unlinked.contact@gdpr.test");
        draft.setSubject("Receipt");
        draft.setSpentOn(LocalDate.of(2026, 5, 2));
        draft.setLabel("Train ticket");
        draft.setCategory(ExpenseCategory.TRAIN);
        draft.setAmountTtc(new BigDecimal("55.00"));
        draft.setVatRate(new BigDecimal("10.0"));
        draft.setStatus(ForwardedExpenseDraft.Status.PENDING_REVIEW);
        ForwardedExpenseDraft savedDraft = forwardedDrafts.saveAndFlush(draft);

        // Unlinked InboxEmail matching sender
        InboxEmail inbox = new InboxEmail();
        inbox.setFreelanceId(alice.freelanceId());
        inbox.setEmailId("p14-inbox-1");
        inbox.setSender("unlinked.contact@gdpr.test");
        inbox.setSubject("Follow-up");
        inbox.setKind(InboxEmailKind.INTERVIEW_INVITE);
        inbox.setAction(InboxEmailAction.NONE);
        InboxEmail savedInbox = inboxEmails.saveAndFlush(inbox);

        // ActivityReport with validatorName matching full name
        assertThat(call(alice, HttpMethod.PUT, "/projects/" + projectId + "/activity-reports/2026/4",
            Map.of("days", List.of(Map.of("date", "2026-04-01", "type", "ONSITE", "halfDay", false))), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        ActivityReport cra = activityReports.findByProjectIdAndReportYearAndReportMonth(projectId, 2026, 4).orElseThrow();
        cra.setValidatorName("Sophie Laurent");
        cra.setDecisionComment("Approved by Sophie");
        activityReports.saveAndFlush(cra);

        // 1) Personal-data export returns all 5 unlinked surfaces
        ResponseEntity<Map> exportResp = call(alice, HttpMethod.GET, "/contacts/" + contactId + "/personal-data", null, Map.class);
        assertThat(exportResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) exportResp.getBody().get("bookings")).hasSize(1);
        assertThat((List<?>) exportResp.getBody().get("testimonials")).hasSize(1);
        assertThat((List<?>) exportResp.getBody().get("forwardedExpenseDrafts")).hasSize(1);
        assertThat((List<?>) exportResp.getBody().get("inboxEmails")).hasSize(1);
        assertThat((List<?>) exportResp.getBody().get("validatedActivityReports")).hasSize(1);

        // 2) GDPR erase scrubs all 5 surfaces
        assertThat(call(alice, HttpMethod.POST, "/contacts/" + contactId + "/erase", null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(bookings.findById(savedBooking.getId()).orElseThrow().getEmail()).isEmpty();
        assertThat(testimonials.findById(savedTestimonial.getId())).isEmpty();
        assertThat(forwardedDrafts.findById(savedDraft.getId()).orElseThrow().getSenderEmail()).isNull();
        assertThat(inboxEmails.findById(savedInbox.getId()).orElseThrow().getSender()).isNull();
        ActivityReport scrubbedCra = activityReports.findById(cra.getId()).orElseThrow();
        assertThat(scrubbedCra.getValidatorName()).doesNotContain("Sophie");
        assertThat(scrubbedCra.getDecisionComment()).isNull();

        // 3) User GDPR export includes authored network ideas
        Map<String, Object> fields = Map.of(
            "photo", false, "headline", false, "stack", false, "location", false,
            "availability", false, "languages", false, "remote", false);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "alicep14", "fields", fields), Map.class).getStatusCode())
            .isIn(HttpStatus.OK, HttpStatus.CREATED);
        long aliceUserId = ((Number) call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody().get("id")).longValue();
        NetworkIdea idea = new NetworkIdea();
        idea.setAuthorId(aliceUserId);
        idea.setTitle("Export authored ideas in GDPR dump");
        idea.setDescription("Include user-authored ideas.");
        idea.setStatus(NetworkIdeaStatus.OPEN);
        networkIdeas.saveAndFlush(idea);

        ResponseEntity<byte[]> userExport = call(alice, HttpMethod.GET, "/users/export", null, byte[].class);
        assertThat(userExport.getStatusCode()).isEqualTo(HttpStatus.OK);
        String exportJson = new String(userExport.getBody(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(exportJson).contains("\"ideasAuthored\"").contains("Export authored ideas in GDPR dump");
    }

    @Test
    @SuppressWarnings("unchecked")
    void versionedFinancialAndSecurityEndpointsAndValidationBounds() {
        Map<String, Object> billing = Map.ofEntries(
            Map.entry("legalName", "Alice P14 SASU"),
            Map.entry("legalForm", "SASU"),
            Map.entry("siret", "73282932000074"),
            Map.entry("vatExempt", true),
            Map.entry("address", "10 rue de la Paix, 75002 Paris"),
            Map.entry("iban", "FR7630006000011234567890189"),
            Map.entry("bic", "BNPAFRPPXXX"),
            Map.entry("paymentTermDays", 30)
        );
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", billing, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Forfait Client", "city", "Paris", "address", "1 rue de Rivoli, 75001 Paris",
                "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        ResponseEntity<Map> project = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Forfait Lead", "dailyRate", 750, "billingMode", "FORFAIT", "fixedPrice", 15000,
                "status", "WON", "clientId", clientId, "freelanceId", alice.freelanceId(), "startDate", "2026-01-05"), Map.class);
        long projectId = idOf(project);

        // 1) ForfaitTracking.draftInvoice enforces @Version
        ResponseEntity<Map> ms = call(alice, HttpMethod.POST, "/projects/" + projectId + "/milestones",
            Map.of("title", "Phase 1 Delivery", "amountHt", 5000, "status", "READY"), Map.class);
        assertThat(ms.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long msId = idOf(ms);
        long msVer = versionOf(ms);
        assertThat(call(alice, HttpMethod.POST, "/projects/" + projectId + "/milestones/" + msId + "/invoice?version=" + (msVer + 9),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> drafted = call(alice, HttpMethod.POST, "/projects/" + projectId + "/milestones/" + msId + "/invoice?version=" + msVer,
            null, Map.class);
        assertThat(drafted.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // 2) Invoice.reminded enforces @Version
        long invId = ((Number) ((Map<String, Object>) drafted.getBody().get("invoice")).get("id")).longValue();
        ResponseEntity<Map> issued = call(alice, HttpMethod.POST, "/invoices/" + invId + "/issue",
            Map.of("issueDate", LocalDate.now().minusDays(45).toString()), Map.class);
        assertThat(issued.getStatusCode()).isEqualTo(HttpStatus.OK);
        long invVer = versionOf(issued);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + invId + "/reminded?version=" + (invVer + 5),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + invId + "/reminded?version=" + invVer,
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 3) MissionPortal rotate & revoke enforce @Version
        ResponseEntity<Map> portal = call(alice, HttpMethod.POST, "/projects/" + projectId + "/portal-links",
            Map.of("label", "P14 Portal", "showCras", true), Map.class);
        Map<String, Object> portalLink = (Map<String, Object>) portal.getBody().get("link");
        long portalId = ((Number) portalLink.get("id")).longValue();
        long portalVer = ((Number) portalLink.get("version")).longValue();
        assertThat(call(alice, HttpMethod.POST, "/projects/" + projectId + "/portal-links/" + portalId + "/rotate?version=" + (portalVer + 9),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> rotated = call(alice, HttpMethod.POST, "/projects/" + projectId + "/portal-links/" + portalId + "/rotate?version=" + portalVer,
            null, Map.class);
        assertThat(rotated.getStatusCode()).isEqualTo(HttpStatus.OK);
        long rotatedVer = ((Number) ((Map<String, Object>) rotated.getBody().get("link")).get("version")).longValue();
        assertThat(call(alice, HttpMethod.DELETE, "/projects/" + projectId + "/portal-links/" + portalId + "?version=" + (rotatedVer + 9),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/projects/" + projectId + "/portal-links/" + portalId + "?version=" + rotatedVer,
            null, Void.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // 4) Webhook.rotateSecret enforces @Version
        ResponseEntity<Map> hook = call(alice, HttpMethod.POST, "/users/webhooks",
            Map.of("url", "https://hooks.example.com/p14", "events", List.of("INVOICE_ISSUED")), Map.class);
        assertThat(hook.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map<String, Object> webhookObj = (Map<String, Object>) hook.getBody().get("webhook");
        long hookId = ((Number) webhookObj.get("id")).longValue();
        long hookVer = ((Number) webhookObj.get("version")).longValue();
        assertThat(call(alice, HttpMethod.POST, "/users/webhooks/" + hookId + "/rotate-secret?version=" + (hookVer + 5),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/users/webhooks/" + hookId + "/rotate-secret?version=" + hookVer,
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 5) ActivityReport.submit enforces @Version
        ResponseEntity<Map> cra = call(alice, HttpMethod.PUT, "/projects/" + projectId + "/activity-reports/2026/5",
            Map.of("days", List.of(Map.of("date", "2026-05-04", "type", "ONSITE", "halfDay", false))), Map.class);
        long craVer = versionOf(cra);
        assertThat(call(alice, HttpMethod.POST, "/projects/" + projectId + "/activity-reports/2026/5/submit",
            Map.of("validatorEmail", "val@client.test", "validatorName", "Val", "version", craVer + 7), String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        // 6) ContactEmailSchedule rejects foreign cvProfileId with 404
        ResponseEntity<Map> bobCv = call(bob, HttpMethod.POST, "/users/cv-profiles",
            Map.of("name", "Bob Private CV"), Map.class);
        long bobCvId = idOf(bobCv);
        ResponseEntity<Map> aliceContact = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Marc", "lastName", "Test", "email", "marc@forfait.test",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long aliceContactId = idOf(aliceContact);
        ResponseEntity<String> foreignSchedule = call(alice, HttpMethod.POST, "/contacts/emails/scheduled",
            Map.of("emails", List.of(Map.of("contactId", aliceContactId, "subject", "Hi", "body", "Hello")),
                "dossier", true, "days", 2, "dailyMax", 5, "cvProfileId", bobCvId), String.class);
        assertThat(foreignSchedule.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 7) Pass 14 Bean Validation bounds return 400 cleanly
        List<Long> oversizedReorder = java.util.stream.LongStream.rangeClosed(1,
            dev.swirlit.indezy.service.ProjectService.KANBAN_REORDER_MAX + 1L).boxed().toList();
        assertThat(call(alice, HttpMethod.PUT, "/projects/kanban/" + alice.freelanceId() + "/reorder",
            oversizedReorder, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        Map<String, Object> nullTaskModelMap = new HashMap<>();
        nullTaskModelMap.put("CHAT", null);
        assertThat(call(alice, HttpMethod.PUT, "/ai/key/models",
            Map.of("models", nullTaskModelMap), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(call(alice, HttpMethod.POST, "/seasons",
            Map.of("name", "Overpriced", "startDate", "2026-06-01", "targetDailyRate", 500_000,
                "freelanceId", alice.freelanceId()), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(call(alice, HttpMethod.POST, "/interview-steps",
            Map.of("title", "Invalid Pos", "status", "TO_PLAN", "position", 9999, "projectId", projectId),
            String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
