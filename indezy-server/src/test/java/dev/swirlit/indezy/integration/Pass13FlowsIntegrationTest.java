package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.ForwardedExpenseDraft;
import dev.swirlit.indezy.model.MissionPortalLink;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.ForwardedExpenseDraftRepository;
import dev.swirlit.indezy.repository.MissionPortalLinkRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 13 HTTP integration suite verifying GDPR {@code mission_portal_links} & {@code campaign_recipients}
 * export/erasure scrubbing, optimistic locking on {@code Invoice.issue}, {@code Quote.send},
 * {@code ActivityReport.reopen}, and {@code RecurringExpense} confirm/dismiss, {@code KanbanBoardDto.version},
 * and Bean Validation bounds on {@code SimulatorDtos} & {@code InterviewStepController.ReorderRequest}.
 */
class Pass13FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private MissionPortalLinkRepository portalLinks;

    @Autowired
    private CampaignRecipientRepository campaignRecipients;

    @Autowired
    private ForwardedExpenseDraftRepository forwardedDrafts;

    private static long versionOf(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Object v = response.getBody().get("version");
        assertThat(v).isInstanceOf(Number.class);
        return ((Number) v).longValue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void gdprContactExportAndEraseScrubsMissionPortalRecipientEmailAndIncludesSequenceEnrollments() {
        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Portal Client", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        ResponseEntity<Map> contact = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Claire", "lastName", "Dupont", "email", "Claire.Dupont@portal.test",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long contactId = idOf(contact);
        ResponseEntity<Map> project = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Lead Architect", "dailyRate", 750, "status", "WON",
                "clientId", clientId, "freelanceId", alice.freelanceId(), "startDate", "2026-02-01"), Map.class);
        long projectId = idOf(project);

        ResponseEntity<Map> linkResp = call(alice, HttpMethod.POST, "/projects/" + projectId + "/portal-links",
            Map.of("label", "Sponsor Portal", "recipientEmail", "claire.dupont@portal.test",
                "showCras", true, "showInvoices", true), Map.class);
        assertThat(linkResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long linkId = ((Number) ((Map<String, Object>) linkResp.getBody().get("link")).get("id")).longValue();

        CampaignRecipient enrollment = new CampaignRecipient();
        enrollment.setCampaignId(9001L);
        enrollment.setFreelanceId(alice.freelanceId());
        enrollment.setContactId(contactId);
        enrollment.setStatus(CampaignRecipientStatus.ACTIVE);
        enrollment.setCurrentStep(1);
        enrollment.setNextSendAt(Instant.now().plusSeconds(3600));
        campaignRecipients.saveAndFlush(enrollment);

        // 1) GDPR personal-data export includes mission portal links & sequence enrollments
        ResponseEntity<Map> exportResp = call(alice, HttpMethod.GET, "/contacts/" + contactId + "/personal-data", null, Map.class);
        assertThat(exportResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> exportedLinks = (List<Map<String, Object>>) exportResp.getBody().get("missionPortalLinks");
        assertThat(exportedLinks).hasSize(1);
        assertThat(exportedLinks.getFirst()).containsEntry("label", "Sponsor Portal");
        List<Map<String, Object>> exportedSeq = (List<Map<String, Object>>) exportResp.getBody().get("sequenceEnrollments");
        assertThat(exportedSeq).hasSize(1);
        assertThat(exportedSeq.getFirst()).containsEntry("status", "ACTIVE");

        // 2) GDPR erase scrubs mission_portal_links.recipient_email
        ResponseEntity<Void> eraseResp = call(alice, HttpMethod.POST, "/contacts/" + contactId + "/erase", null, Void.class);
        assertThat(eraseResp.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        MissionPortalLink scrubbed = portalLinks.findById(linkId).orElseThrow();
        assertThat(scrubbed.getRecipientEmail()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void financialIssuanceReopenRecurringExpensesKanbanVersionAndValidationBounds() {
        Map<String, Object> billing = Map.ofEntries(
            Map.entry("legalName", "Alice Consulting SASU"),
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
            Map.of("companyName", "Versioned Client", "city", "Lyon", "address", "1 rue Bellecour, 69002 Lyon",
                "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);

        // 1) Invoice.issue rejects stale version (409) and succeeds with current version
        Map<String, Object> line = Map.of("description", "Development", "quantity", 4, "unitPrice", 700, "vatRate", 0);
        ResponseEntity<Map> invDraft = call(alice, HttpMethod.POST, "/invoices",
            Map.of("clientId", clientId, "language", "FR", "lines", List.of(line)), Map.class);
        long invId = idOf(invDraft);
        long invVer = versionOf(invDraft);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + invId + "/issue",
            Map.of("issueDate", LocalDate.now().toString(), "version", invVer + 42), String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + invId + "/issue",
            Map.of("issueDate", LocalDate.now().toString(), "version", invVer), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);

        // 2) Quote.send rejects stale version (409) and succeeds with current version
        ResponseEntity<Map> quoteDraft = call(alice, HttpMethod.POST, "/quotes",
            Map.of("clientId", clientId, "language", "FR", "validityDays", 30, "lines", List.of(line)), Map.class);
        long quoteId = idOf(quoteDraft);
        long quoteVer = versionOf(quoteDraft);
        assertThat(call(alice, HttpMethod.POST, "/quotes/" + quoteId + "/send",
            Map.of("issueDate", LocalDate.now().toString(), "version", quoteVer + 42), String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/quotes/" + quoteId + "/send",
            Map.of("issueDate", LocalDate.now().toString(), "version", quoteVer), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);

        // 3) ActivityReport.reopen rejects stale version (409) and succeeds with current version
        ResponseEntity<Map> project = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Staff Java", "dailyRate", 700, "status", "WON",
                "clientId", clientId, "freelanceId", alice.freelanceId(), "startDate", "2026-01-05"), Map.class);
        long projectId = idOf(project);
        ResponseEntity<Map> savedCra = call(alice, HttpMethod.PUT, "/projects/" + projectId + "/activity-reports/2026/3",
            Map.of("days", List.of(Map.of("date", "2026-03-02", "type", "ONSITE", "halfDay", false))), Map.class);
        assertThat(savedCra.getStatusCode()).isEqualTo(HttpStatus.OK);
        long craVer = versionOf(savedCra);
        assertThat(call(alice, HttpMethod.POST, "/projects/" + projectId + "/activity-reports/2026/3/reopen?version=" + (craVer + 9),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/projects/" + projectId + "/activity-reports/2026/3/reopen?version=" + craVer,
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 4) Kanban board cards expose version
        ResponseEntity<Map> kanban = call(alice, HttpMethod.GET, "/projects/kanban/" + alice.freelanceId(), null, Map.class);
        assertThat(kanban.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, List<Map<String, Object>>> cols = (Map<String, List<Map<String, Object>>>) kanban.getBody().get("columns");
        assertThat(cols.get("WON")).anySatisfy(card -> {
            assertThat(((Number) card.get("projectId")).longValue()).isEqualTo(projectId);
            assertThat(card.get("version")).isInstanceOf(Number.class);
        });

        // 5) RecurringExpense confirm & ForwardedExpenseDraft dismiss enforce @Version
        ResponseEntity<Map> rec = call(alice, HttpMethod.POST, "/expenses/recurring",
            Map.of("label", "JetBrains", "category", "SOFTWARE", "amountTtc", 24.00, "vatRate", 20, "frequency", "MONTHLY", "dayOfMonth", 5),
            Map.class);
        long recId = idOf(rec);
        long recVer = versionOf(rec);
        assertThat(call(alice, HttpMethod.POST, "/expenses/recurring/" + recId + "/confirm",
            Map.of("month", "2026-04", "version", recVer + 7), String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/expenses/recurring/" + recId + "/confirm",
            Map.of("month", "2026-04", "version", recVer), Map.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ForwardedExpenseDraft draft = new ForwardedExpenseDraft();
        draft.setFreelanceId(alice.freelanceId());
        draft.setInboundEmailId("p13-inbound-1");
        draft.setSpentOn(LocalDate.of(2026, 4, 10));
        draft.setLabel("SNCF Receipt");
        draft.setCategory(ExpenseCategory.TRAIN);
        draft.setAmountTtc(new BigDecimal("49.00"));
        draft.setVatRate(new BigDecimal("10.0"));
        draft.setStatus(ForwardedExpenseDraft.Status.PENDING_REVIEW);
        ForwardedExpenseDraft savedDraft = forwardedDrafts.saveAndFlush(draft);
        assertThat(call(alice, HttpMethod.POST, "/expenses/forwarded/" + savedDraft.getId() + "/dismiss?version=" + (savedDraft.getVersion() + 5),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/expenses/forwarded/" + savedDraft.getId() + "/dismiss?version=" + savedDraft.getVersion(),
            null, Void.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // 6) SimulatorDtos rejects negative nested monetary input & ReorderRequest rejects null stepId cleanly (400)
        ResponseEntity<String> badSim = call(alice, HttpMethod.POST, "/simulators/simulate",
            Map.of("taxYear", 2026, "status", "SASU_IS", "tjm", 650, "billedDays", 210,
                "household", Map.of("spouseTaxableIncome", -500)), String.class);
        assertThat(badSim.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        java.util.ArrayList<Long> nullStepIds = new java.util.ArrayList<>();
        nullStepIds.add(1L);
        nullStepIds.add(null);
        ResponseEntity<String> badReorder = call(alice, HttpMethod.PATCH, "/interview-steps/by-project/" + projectId + "/reorder",
            Map.of("stepIds", nullStepIds), String.class);
        assertThat(badReorder.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
