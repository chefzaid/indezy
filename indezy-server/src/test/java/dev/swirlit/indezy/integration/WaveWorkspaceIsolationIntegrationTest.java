package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.service.FeatureFlagService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies cross-workspace (IDOR) isolation across all Wave 1–5 and Company Reputation endpoints: Bob must never read,
 * modify, export, or delete Alice's resources, and a valid public Mission Portal link for Project A must never serve
 * CRAs or invoices belonging to Project B.
 */
class WaveWorkspaceIsolationIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private FeatureFlagService flags;

    @Test
    @SuppressWarnings("unchecked")
    void bobCannotAccessOrMutateAlicesFinanceAndMissionOpsResources() {
        long projectA = idOf(call(alice, HttpMethod.POST, "/projects", Map.of(
            "role", "Mission A", "dailyRate", 700, "pricingKind", "FORFAIT", "fixedBudget", 30000,
            "status", "WON", "clientId", aliceClientId, "startDate", "2026-01-05", "durationInMonths", 6,
            "freelanceId", alice.freelanceId()), Map.class));
        long projectB = idOf(call(alice, HttpMethod.POST, "/projects", Map.of(
            "role", "Mission B", "dailyRate", 650, "status", "WON", "clientId", aliceClientId,
            "startDate", "2026-01-05", "durationInMonths", 6, "freelanceId", alice.freelanceId()), Map.class));

        // 1. Cashflow & DES & Skill ROI isolation
        ResponseEntity<Map> bobCashflowSim = call(bob, HttpMethod.POST, "/finance/cashflow/simulate",
            Map.of("months", 3, "startingBalance", 0), Map.class);
        assertThat(bobCashflowSim.getStatusCode().is2xxSuccessful()).isTrue();
        ResponseEntity<Map> bobDes = call(bob, HttpMethod.GET, "/invoices/des/2026/10", null, Map.class);
        assertThat(bobDes.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat((List<?>) bobDes.getBody().get("lines")).isEmpty();
        ResponseEntity<Map> bobRoi = call(bob, HttpMethod.GET, "/analytics/skill-roi", null, Map.class);
        assertThat(bobRoi.getStatusCode().is2xxSuccessful()).isTrue();

        // 2. Recurring expenses IDOR
        long recId = idOf(call(alice, HttpMethod.POST, "/expenses/recurring", Map.of(
            "label", "JetBrains", "category", "SOFTWARE", "amountTtc", 25, "vatRate", 20,
            "frequency", "MONTHLY", "dayOfMonth", 5, "active", true), Map.class));
        assertThat(call(bob, HttpMethod.GET, "/expenses/recurring", null, List.class).getBody()).isEmpty();
        assertThat(call(bob, HttpMethod.PUT, "/expenses/recurring/" + recId, Map.of(
            "label", "Hijack", "category", "SOFTWARE", "amountTtc", 10, "vatRate", 20,
            "frequency", "MONTHLY", "dayOfMonth", 5, "active", true), String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/expenses/recurring/" + recId + "/confirm",
            Map.of("month", "2026-06"), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/expenses/recurring/" + recId, null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        // 3. Unavailability IDOR
        long unavailId = idOf(call(alice, HttpMethod.POST, "/calendar/unavailability", Map.of(
            "startDate", "2026-08-01", "endDate", "2026-08-10", "kind", "VACATION", "label", "Holidays",
            "blockBooking", true, "prefillCraAbsence", true), Map.class));
        assertThat(call(bob, HttpMethod.GET, "/calendar/unavailability", null, List.class).getBody()).isEmpty();
        assertThat(call(bob, HttpMethod.PUT, "/calendar/unavailability/" + unavailId, Map.of(
            "startDate", "2026-08-02", "endDate", "2026-08-09", "kind", "PERSONAL", "label", "Hijack"), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 4. Simulator scenarios IDOR
        long scenId = idOf(call(alice, HttpMethod.POST, "/simulators/scenarios", Map.of(
            "name", "Alice SASU", "taxYear", 2026, "favorite", true,
            "input", Map.of("status", "SASU_IS", "tjm", 650, "billedDays", 210)), Map.class));
        assertThat(call(bob, HttpMethod.GET, "/simulators/scenarios", null, List.class).getBody()).isEmpty();
        assertThat(call(bob, HttpMethod.PUT, "/simulators/scenarios/" + scenId, Map.of(
            "name", "Hijack", "taxYear", 2026, "input", Map.of("status", "SASU_IS", "tjm", 500, "billedDays", 200)), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/simulators/scenarios/" + scenId + "/export/pdf", null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/simulators/scenarios/" + scenId + "/export/csv", null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 5. Mission Portal IDOR + Public Portal cross-project IDOR
        Map<String, Object> createdPortal = call(alice, HttpMethod.POST, "/projects/" + projectA + "/portal-links",
            Map.of("label", "Portal A", "showCras", true, "showInvoices", true), Map.class).getBody();
        String tokenA = String.valueOf(createdPortal.get("token"));
        long linkAId = ((Number) ((Map<?, ?>) createdPortal.get("link")).get("id")).longValue();

        assertThat(call(bob, HttpMethod.POST, "/projects/" + projectA + "/portal-links",
            Map.of("label", "Hijack"), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.PATCH, "/projects/" + projectA + "/portal-links/" + linkAId,
            Map.of("label", "Hijack"), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/projects/" + projectA + "/portal-links/" + linkAId + "/rotate",
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/projects/" + projectA + "/portal-links/" + linkAId,
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        long craBId = ((Number) call(alice, HttpMethod.PUT, "/projects/" + projectB + "/activity-reports/2026/6",
            Map.of("days", List.of(Map.of("date", "2026-06-10", "type", "ONSITE", "halfDay", false))), Map.class)
            .getBody().get("id")).longValue();
        long invBId = idOf(call(alice, HttpMethod.POST, "/invoices", Map.of(
            "clientId", aliceClientId, "projectId", projectB, "language", "FR",
            "lines", List.of(Map.of("description", "Secret B", "quantity", 1, "unitPrice", 650, "vatRate", 20))), Map.class));
        assertThat(exchange("/public/mission-portal/" + tokenA + "/cras/" + craBId + "/pdf",
            HttpMethod.GET, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange("/public/mission-portal/" + tokenA + "/invoices/" + invBId + "/pdf",
            HttpMethod.GET, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 6. Mission Log & Transition IDOR
        long logId = idOf(call(alice, HttpMethod.POST, "/projects/" + projectA + "/mission-log", Map.of(
            "weekStart", "2026-06-08", "summary", "Shipped v2", "includeInCra", true), Map.class));
        assertThat(call(bob, HttpMethod.POST, "/projects/" + projectA + "/mission-log", Map.of(
            "weekStart", "2026-06-08", "summary", "Hijack"), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.PUT, "/projects/" + projectA + "/mission-log/" + logId, Map.of(
            "weekStart", "2026-06-08", "summary", "Hijack"), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/projects/" + projectA + "/mission-log/" + logId,
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.PUT, "/projects/" + projectA + "/transition-plan",
            Map.of("stepRenewalDone", true), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @SuppressWarnings("unchecked")
    void bobCannotAccessForfaitSubcontractingProspectionBenchmarksOrReputationResources() {
        flags.set(FeatureFlag.SOCIAL_NETWORK, true);

        long projectA = idOf(call(alice, HttpMethod.POST, "/projects", Map.of(
            "role", "Mission Forfait", "dailyRate", 700, "pricingKind", "FORFAIT", "fixedBudget", 30000,
            "status", "WON", "clientId", aliceClientId, "startDate", "2026-01-05", "durationInMonths", 6,
            "freelanceId", alice.freelanceId()), Map.class));
        long aliceContact = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of(
            "firstName", "AliceContact", "lastName", "Recruiter", "email", "rec@alice.example",
            "clientId", aliceClientId, "freelanceId", alice.freelanceId()), Map.class));
        long bobClient = idOf(call(bob, HttpMethod.POST, "/clients", Map.of(
            "companyName", "Bob Client", "city", "Paris", "isFinal", true,
            "freelanceId", bob.freelanceId()), Map.class));
        long bobContact = idOf(call(bob, HttpMethod.POST, "/contacts", Map.of(
            "firstName", "BobContact", "lastName", "Recruiter", "email", "rec@bob.example",
            "clientId", bobClient, "freelanceId", bob.freelanceId()), Map.class));

        // 7. Forfait Milestones & Time Entries IDOR
        long msId = idOf(call(alice, HttpMethod.POST, "/projects/" + projectA + "/milestones", Map.of(
            "title", "Kickoff", "percentage", 30, "status", "PLANNED"), Map.class));
        long teId = idOf(call(alice, HttpMethod.POST, "/projects/" + projectA + "/time-entries", Map.of(
            "workedOn", "2026-06-10", "days", 1.0, "note", "Arch"), Map.class));
        assertThat(call(bob, HttpMethod.POST, "/projects/" + projectA + "/milestones", Map.of(
            "title", "Hijack", "percentage", 10), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.PUT, "/projects/" + projectA + "/milestones/" + msId, Map.of(
            "title", "Hijack", "percentage", 10), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/projects/" + projectA + "/milestones/" + msId + "/invoice",
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/projects/" + projectA + "/milestones/" + msId,
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.GET, "/projects/" + projectA + "/time-entries",
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/projects/" + projectA + "/time-entries", Map.of(
            "workedOn", "2026-06-11", "days", 1.0), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/projects/" + projectA + "/time-entries/" + teId,
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 8. Subcontracting IDOR + foreign contactId check + Contract Analysis apply IDOR
        assertThat(call(alice, HttpMethod.POST, "/projects/" + projectA + "/subcontractors", Map.of(
            "partnerName", "Bad Link", "contactId", bobContact, "dailyCostHt", 400), String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        long subId = idOf(call(alice, HttpMethod.POST, "/projects/" + projectA + "/subcontractors", Map.of(
            "partnerName", "Good Partner", "contactId", aliceContact, "dailyCostHt", 400), Map.class));
        long subEntryId = idOf(call(alice, HttpMethod.POST, "/projects/" + projectA + "/subcontractors/" + subId + "/entries",
            Map.of("month", "2026-06", "days", 5, "linkToExpense", false), Map.class));
        assertThat(call(bob, HttpMethod.POST, "/projects/" + projectA + "/subcontractors", Map.of(
            "partnerName", "Hijack", "dailyCostHt", 400), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.PUT, "/projects/" + projectA + "/subcontractors/" + subId, Map.of(
            "partnerName", "Hijack", "dailyCostHt", 400), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/projects/" + projectA + "/subcontractors/" + subId,
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/projects/" + projectA + "/subcontractors/" + subId + "/entries",
            Map.of("month", "2026-06", "days", 1), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/projects/" + projectA + "/subcontractors/" + subId + "/entries/" + subEntryId,
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/projects/" + projectA + "/contract-analysis/apply",
            Map.of("applyPurchaseOrder", false, "applyNonSolicitation", true, "nonSolicitationMonths", 12,
                "applyEndDate", false, "checks", List.of()), String.class).getStatusCode())
            .isIn(HttpStatus.NOT_FOUND, HttpStatus.FORBIDDEN);

        // 9. Prospection sequences, External Benchmarks & Network Reviews / Watchlist IDOR
        ResponseEntity<Map> bobSeqWithAliceContact = call(bob, HttpMethod.POST, "/prospection-sequences", Map.of(
            "campaignName", "Bob Sneak",
            "steps", List.of(Map.of("stepOrder", 1, "delayBusinessDays", 0, "subjectTemplate", "Hi",
                "bodyTemplate", "Body", "includeBookingLink", false)),
            "contactIds", List.of(aliceContact)), Map.class);
        assertThat(bobSeqWithAliceContact.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat((List<?>) bobSeqWithAliceContact.getBody().get("recipients")).isEmpty();

        Map<String, Object> aliceSeq = call(alice, HttpMethod.POST, "/prospection-sequences", Map.of(
            "campaignName", "Alice Drip",
            "steps", List.of(Map.of("stepOrder", 1, "delayBusinessDays", 0, "subjectTemplate", "Hi",
                "bodyTemplate", "Body", "includeBookingLink", false)),
            "contactIds", List.of(aliceContact)), Map.class).getBody();
        long aliceCampaignId = ((Number) aliceSeq.get("campaignId")).longValue();
        long aliceRecId = ((Number) ((Map<?, ?>) ((List<?>) aliceSeq.get("recipients")).getFirst()).get("id")).longValue();
        assertThat(call(bob, HttpMethod.POST, "/prospection-sequences/" + aliceCampaignId + "/recipients/" + aliceRecId + "/pause",
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/prospection-sequences/" + aliceCampaignId + "/recipients/" + aliceRecId + "/resume",
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(call(bob, HttpMethod.PUT, "/clients/" + aliceClientId + "/external-benchmarks/snapshot",
            Map.of("source", "GLASSDOOR", "overallRating", 4.2), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/clients/" + aliceClientId + "/external-benchmarks/snapshot",
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        Map<String, Object> fields = Map.of("photo", true, "headline", true, "stack", true, "location", true,
            "availability", true, "languages", true, "remote", false);
        call(alice, HttpMethod.PUT, "/network/membership", Map.of("handle", "alice_idor", "fields", fields), Map.class);
        call(bob, HttpMethod.PUT, "/network/membership", Map.of("handle", "bob_idor", "fields", fields), Map.class);
        assertThat(call(bob, HttpMethod.GET, "/network/reviews/client/" + aliceClientId,
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.PUT, "/network/reviews/client/" + aliceClientId, Map.of(
            "track", "MISSION", "paymentRating", 5, "processRating", 5, "rateRating", 5,
            "text", "Trying to review Alice's client record from Bob's workspace."), String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/network/reviews/client/" + aliceClientId,
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(call(alice, HttpMethod.POST, "/network/companies/watchlist", Map.of(
            "companyKey", "acme-corp", "companyName", "Acme Corp", "kind", "CLIENT"), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.GET, "/network/companies/watchlist", null, List.class).getBody()).isEmpty();
        call(bob, HttpMethod.DELETE, "/network/companies/watchlist/acme-corp", null, String.class);
        assertThat(call(alice, HttpMethod.GET, "/network/companies/watchlist", null, List.class).getBody()).hasSize(1);
    }
}
