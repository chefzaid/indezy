package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.ProjectSubcontractor;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.service.ContactRetentionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 12 HTTP integration suite verifying GDPR subcontractor PII export & erasure,
 * optimistic locking on {@code Invoice.pay}, {@code Quote.extend}, {@code Quote.decide},
 * {@code Project.archive/favorite}, and {@code CvProfile.reviewed}, plus {@code MissionLog}
 * null-tag safety and {@code Subcontracting} VAT rate validation.
 */
class Pass12FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private ProjectSubcontractorRepository subcontractors;

    private static long versionOf(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Object v = response.getBody().get("version");
        assertThat(v).isInstanceOf(Number.class);
        return ((Number) v).longValue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void gdprContactExportAndEraseScrubsSubcontractorPiiAndValidationRejectsBadPayloads() {
        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "SubCo Client", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        ResponseEntity<Map> contact = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Marc", "lastName", "Moreau", "email", "marc@subco.test",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long contactId = idOf(contact);
        ResponseEntity<Map> project = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Platform Lead", "dailyRate", 800, "status", "WON",
                "clientId", clientId, "freelanceId", alice.freelanceId(), "startDate", "2026-01-05"), Map.class);
        long projectId = idOf(project);

        ResponseEntity<Map> subResp = call(alice, HttpMethod.POST, "/projects/" + projectId + "/subcontractors",
            Map.of("contactId", contactId, "partnerName", "Marc Moreau", "dailyCostHt", 500,
                "role", "DevOps", "notes", "Confidential partner margin notes"), Map.class);
        assertThat(subResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long subId = idOf(subResp);

        // 1) GDPR personal-data export includes subcontracting assignment
        ResponseEntity<Map> exportResp = call(alice, HttpMethod.GET, "/contacts/" + contactId + "/personal-data", null, Map.class);
        assertThat(exportResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> subExport = (List<Map<String, Object>>) exportResp.getBody().get("subcontracting");
        assertThat(subExport).hasSize(1);
        assertThat(subExport.getFirst()).containsEntry("partnerName", "Marc Moreau");

        // 2) Subcontracting entry rejects out-of-range vatRate (> 100)
        ResponseEntity<String> badVat = call(alice, HttpMethod.POST,
            "/projects/" + projectId + "/subcontractors/" + subId + "/entries",
            Map.of("month", "2026-03", "days", 5, "costHt", 2500, "vatRate", 150), String.class);
        assertThat(badVat.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 3) Mission log tolerates null inside impactTags without 500 NPE
        java.util.ArrayList<String> tagsWithNull = new java.util.ArrayList<>();
        tagsWithNull.add(null);
        tagsWithNull.add("perf");
        ResponseEntity<Map> logResp = call(alice, HttpMethod.POST, "/projects/" + projectId + "/mission-log",
            Map.of("weekStart", "2026-03-02", "summary", "Tuned JVM GC", "impactTags", tagsWithNull, "includeInCra", true), Map.class);
        assertThat(logResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // 4) GDPR erase scrubs subcontractor PII and clears contactId
        ResponseEntity<Void> eraseResp = call(alice, HttpMethod.POST, "/contacts/" + contactId + "/erase", null, Void.class);
        assertThat(eraseResp.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        ProjectSubcontractor scrubbed = subcontractors.findById(subId).orElseThrow();
        assertThat(scrubbed.getContactId()).isNull();
        assertThat(scrubbed.getPartnerName()).isEqualTo(ContactRetentionService.PLACEHOLDER);
        assertThat(scrubbed.getNotes()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void financialAndLifecycleMutationsEnforceOptimisticLockVersion() {
        // Complete Alice's billing identity so invoices/quotes can be issued/sent
        Map<String, Object> billing = Map.ofEntries(
            Map.entry("legalName", "Alice Dev SASU"),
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
            Map.of("companyName", "OptLock Client", "city", "Lyon", "address", "1 rue Bellecour, 69002 Lyon",
                "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);

        // 1) Invoice payment @Version
        Map<String, Object> line = Map.of("description", "Consulting", "quantity", 5, "unitPrice", 700, "vatRate", 0);
        ResponseEntity<Map> invDraft = call(alice, HttpMethod.POST, "/invoices",
            Map.of("clientId", clientId, "language", "FR", "lines", List.of(line)), Map.class);
        long invId = idOf(invDraft);
        ResponseEntity<Map> issuedInv = call(alice, HttpMethod.POST, "/invoices/" + invId + "/issue",
            Map.of("issueDate", LocalDate.now().minusDays(2).toString()), Map.class);
        long invVer = versionOf(issuedInv);

        ResponseEntity<String> stalePay = call(alice, HttpMethod.PUT, "/invoices/" + invId + "/payment",
            Map.of("paidOn", LocalDate.now().toString(), "amount", new BigDecimal("1000.00"), "version", invVer + 99), String.class);
        assertThat(stalePay.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Map> okPay = call(alice, HttpMethod.PUT, "/invoices/" + invId + "/payment",
            Map.of("paidOn", LocalDate.now().toString(), "amount", new BigDecimal("1000.00"), "version", invVer), Map.class);
        assertThat(okPay.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(versionOf(okPay)).isGreaterThan(invVer);

        // 2) Quote extend & decide @Version
        ResponseEntity<Map> qDraft = call(alice, HttpMethod.POST, "/quotes",
            Map.of("clientId", clientId, "language", "FR", "validityDays", 30, "lines", List.of(line)), Map.class);
        long qId = idOf(qDraft);
        ResponseEntity<Map> sentQ = call(alice, HttpMethod.POST, "/quotes/" + qId + "/send", Map.of(), Map.class);
        long qVer = versionOf(sentQ);

        assertThat(call(alice, HttpMethod.POST, "/quotes/" + qId + "/extend?validityDays=45&version=" + (qVer + 50), null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> extendedQ = call(alice, HttpMethod.POST, "/quotes/" + qId + "/extend?validityDays=45&version=" + qVer, null, Map.class);
        assertThat(extendedQ.getStatusCode()).isEqualTo(HttpStatus.OK);
        long qVer2 = versionOf(extendedQ);
        assertThat(qVer2).isGreaterThan(qVer);

        assertThat(call(alice, HttpMethod.PUT, "/quotes/" + qId + "/decision",
            Map.of("accepted", true, "version", qVer), String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/quotes/" + qId + "/decision",
            Map.of("accepted", true, "version", qVer2), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 3) Project archive/favorite & CvProfile reviewed @Version
        ResponseEntity<Map> proj = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Backend Lead", "dailyRate", 700, "status", "CONTACT",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long pId = idOf(proj);
        long pVer = versionOf(proj);
        assertThat(call(alice, HttpMethod.PATCH, "/projects/" + pId + "/favorite?version=" + (pVer + 10), null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> favProj = call(alice, HttpMethod.PATCH, "/projects/" + pId + "/favorite?version=" + pVer, null, Map.class);
        assertThat(favProj.getStatusCode()).isEqualTo(HttpStatus.OK);
        long pVer2 = versionOf(favProj);
        assertThat(call(alice, HttpMethod.PATCH, "/projects/" + pId + "/archive?version=" + pVer, null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PATCH, "/projects/" + pId + "/archive?version=" + pVer2, null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> cv = call(alice, HttpMethod.POST, "/users/cv-profiles",
            Map.of("name", "Backend EN", "language", "EN"), Map.class);
        long cvId = idOf(cv);
        long cvVer = versionOf(cv);
        assertThat(call(alice, HttpMethod.PUT, "/users/cv-profiles/" + cvId + "/reviewed?version=" + (cvVer + 5), null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/users/cv-profiles/" + cvId + "/reviewed?version=" + cvVer, null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
