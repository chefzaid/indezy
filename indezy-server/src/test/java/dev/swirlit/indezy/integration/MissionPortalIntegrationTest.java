package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.MissionPortalDtos;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.ComplianceDocument;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.ComplianceDocumentType;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end Unified Client / ESN Mission Portal security, live docs, CRA decision, rotation/revocation & GDPR test. */
class MissionPortalIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private FreelanceRepository freelances;

    @Autowired
    private ClientRepository clients;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ActivityReportRepository reports;

    @Autowired
    private PurchaseOrderRepository purchaseOrders;

    @Autowired
    private ComplianceDocumentRepository complianceDocs;

    @Autowired
    private UserRepository users;

    private ComplianceDocument saveDoc(String label, String fileName, LocalDate expiresOn) {
        ComplianceDocument doc = new ComplianceDocument();
        doc.setFreelanceId(alice.freelanceId());
        doc.setType(ComplianceDocumentType.URSSAF_VIGILANCE);
        doc.setLabel(label);
        doc.setFileName(fileName);
        doc.setContentType("application/pdf");
        doc.setContent("%PDF-1.4 sample".getBytes());
        doc.setSizeBytes(15);
        doc.setExpiresOn(expiresOn);
        return complianceDocs.save(doc);
    }

    @Test
    void createsPortalLinkRespectsPrivacyDefaultsValidatesCraRotatesAndRevokes() {
        Freelance f = freelances.findById(alice.freelanceId()).orElseThrow();

        Client endClient = new Client();
        endClient.setFreelance(f);
        endClient.setCompanyName("Big Bank");
        endClient.setCity("Paris");
        endClient.setIsFinal(true);
        endClient = clients.save(endClient);

        Client esn = new Client();
        esn.setFreelance(f);
        esn.setCompanyName("ESN Partner");
        esn.setCity("Paris");
        esn.setIsFinal(false);
        esn = clients.save(esn);

        Project project = new Project();
        project.setFreelance(f);
        project.setClient(endClient);
        project.setMiddleman(esn);
        project.setRole("Lead Cloud Architect");
        project.setDailyRate(750);
        project.setStatus(ProjectStatus.WON);
        project = projects.save(project);

        ActivityReport cra = new ActivityReport();
        cra.setProject(project);
        cra.setReportYear(2026);
        cra.setReportMonth(11);
        cra.setStatus(ActivityReportStatus.SUBMITTED);
        cra.setDays(List.of(new ActivityDay(LocalDate.of(2026, 11, 2), ActivityDayType.REMOTE, false)));
        cra = reports.save(cra);

        PurchaseOrder po = new PurchaseOrder();
        po.setProject(project);
        po.setNumber("PO-2026-99");
        po.setPeriodStart(LocalDate.of(2026, 1, 1));
        po.setDayCeiling(new BigDecimal("60.00"));
        po.setNotes("INTERNAL PRIVATE NOTE NEVER SHOWN");
        purchaseOrders.save(po);

        ComplianceDocument activeDoc = saveDoc("URSSAF 2026", "urssaf.pdf", LocalDate.now().plusMonths(3));
        saveDoc("Old Kbis", "old-kbis.pdf", LocalDate.now().minusDays(5));

        // Create portal link without explicit showInvoices -> defaults FALSE because project has an ESN middleman
        MissionPortalDtos.CreateRequest createReq = new MissionPortalDtos.CreateRequest(
            "End-Client Portal", null, null, true, null, true, true, true, false);
        ResponseEntity<MissionPortalDtos.CreatedLink> created = call(alice, HttpMethod.POST,
            "/projects/" + project.getId() + "/portal-links", createReq, MissionPortalDtos.CreatedLink.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isNotNull();
        assertThat(created.getBody().link().showInvoices()).isFalse();
        String token = created.getBody().token();
        long linkId = created.getBody().link().id();

        // Bob cannot list Alice's portal links
        assertThat(call(bob, HttpMethod.GET, "/projects/" + project.getId() + "/portal-links", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        // Open public portal without auth header
        ResponseEntity<MissionPortalDtos.PublicPortal> opened = exchange(
            "/public/mission-portal/" + token, HttpMethod.GET, HttpEntity.EMPTY, MissionPortalDtos.PublicPortal.class);
        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(opened.getBody()).isNotNull();
        assertThat(opened.getBody().missionRole()).isEqualTo("Lead Cloud Architect");
        assertThat(opened.getBody().cras()).hasSize(1);
        assertThat(opened.getBody().purchaseOrders()).hasSize(1);
        assertThat(opened.getBody().complianceDocuments()).hasSize(1);
        assertThat(opened.getBody().complianceDocuments().getFirst().label()).isEqualTo("URSSAF 2026");

        // Validate CRA directly through portal
        ResponseEntity<MissionPortalDtos.PortalCra> decided = exchange(
            "/public/mission-portal/" + token + "/cras/" + cra.getId() + "/decision", HttpMethod.POST,
            new HttpEntity<>(new MissionPortalDtos.CraDecisionRequest(true, "Claire Manager", "RAS")),
            MissionPortalDtos.PortalCra.class);
        assertThat(decided.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(decided.getBody()).isNotNull();
        assertThat(decided.getBody().status()).isEqualTo(ActivityReportStatus.VALIDATED);

        // Download active compliance doc via portal
        ResponseEntity<byte[]> docDownload = exchange(
            "/public/mission-portal/" + token + "/compliance/" + activeDoc.getId(), HttpMethod.GET, HttpEntity.EMPTY, byte[].class);
        assertThat(docDownload.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(docDownload.getBody()).startsWith("%PDF".getBytes());

        // GDPR export contains missionPortalLinks
        ResponseEntity<String> gdpr = call(alice, HttpMethod.GET, "/users/export", null, String.class);
        assertThat(gdpr.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(gdpr.getBody()).contains("missionPortalLinks").contains("End-Client Portal");

        // Rotate token -> old token stops working immediately, new token opens
        ResponseEntity<MissionPortalDtos.CreatedLink> rotated = call(alice, HttpMethod.POST,
            "/projects/" + project.getId() + "/portal-links/" + linkId + "/rotate", null, MissionPortalDtos.CreatedLink.class);
        assertThat(rotated.getStatusCode()).isEqualTo(HttpStatus.OK);
        String newToken = rotated.getBody().token();
        assertThat(exchange("/public/mission-portal/" + token, HttpMethod.GET, HttpEntity.EMPTY, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange("/public/mission-portal/" + newToken, HttpMethod.GET, HttpEntity.EMPTY, MissionPortalDtos.PublicPortal.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);

        // Revoke -> 404
        assertThat(call(alice, HttpMethod.DELETE, "/projects/" + project.getId() + "/portal-links/" + linkId, null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(exchange("/public/mission-portal/" + newToken, HttpMethod.GET, HttpEntity.EMPTY, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void enforcesExpiryVisibilityGatingInactiveOwnerIdorRejectionReasonAndOptimisticLock() {
        Freelance f = freelances.findById(alice.freelanceId()).orElseThrow();
        Client client = clients.findById(aliceClientId).orElseThrow();

        Project p1 = new Project();
        p1.setFreelance(f);
        p1.setClient(client);
        p1.setRole("Mission Alpha");
        p1.setDailyRate(700);
        p1.setStatus(ProjectStatus.WON);
        p1 = projects.save(p1);

        Project p2 = new Project();
        p2.setFreelance(f);
        p2.setClient(client);
        p2.setRole("Mission Beta");
        p2.setDailyRate(700);
        p2.setStatus(ProjectStatus.WON);
        p2 = projects.save(p2);

        ActivityReport cra1 = new ActivityReport();
        cra1.setProject(p1);
        cra1.setReportYear(2026);
        cra1.setReportMonth(10);
        cra1.setStatus(ActivityReportStatus.SUBMITTED);
        cra1.setDays(List.of(new ActivityDay(LocalDate.of(2026, 10, 5), ActivityDayType.REMOTE, false)));
        cra1 = reports.save(cra1);

        ActivityReport cra2 = new ActivityReport();
        cra2.setProject(p2);
        cra2.setReportYear(2026);
        cra2.setReportMonth(10);
        cra2.setStatus(ActivityReportStatus.SUBMITTED);
        cra2.setDays(List.of(new ActivityDay(LocalDate.of(2026, 10, 6), ActivityDayType.REMOTE, false)));
        cra2 = reports.save(cra2);

        ComplianceDocument doc = saveDoc("KBIS 2026", "kbis.pdf", LocalDate.now().plusMonths(3));

        ResponseEntity<MissionPortalDtos.CreatedLink> created = call(alice, HttpMethod.POST,
            "/projects/" + p1.getId() + "/portal-links",
            new MissionPortalDtos.CreateRequest("Alpha Portal", null, null, true, false, true, true, false, false),
            MissionPortalDtos.CreatedLink.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String token = created.getBody().token();
        long linkId = created.getBody().link().id();
        long initialVersion = created.getBody().link().version();

        // Cross-project CRA IDOR -> 404
        assertThat(exchange("/public/mission-portal/" + token + "/cras/" + cra2.getId() + "/decision", HttpMethod.POST,
            new HttpEntity<>(new MissionPortalDtos.CraDecisionRequest(true, "Mallory", null)), String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        // CRA rejection requires non-blank comment (400) -> valid comment succeeds (200 REJECTED)
        assertThat(exchange("/public/mission-portal/" + token + "/cras/" + cra1.getId() + "/decision", HttpMethod.POST,
            new HttpEntity<>(new MissionPortalDtos.CraDecisionRequest(false, "Manager", "   ")), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<MissionPortalDtos.PortalCra> rejected = exchange(
            "/public/mission-portal/" + token + "/cras/" + cra1.getId() + "/decision", HttpMethod.POST,
            new HttpEntity<>(new MissionPortalDtos.CraDecisionRequest(false, "Manager", "Wrong day count")),
            MissionPortalDtos.PortalCra.class);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rejected.getBody().status()).isEqualTo(ActivityReportStatus.REJECTED);

        // Patch visibility gating (hide CRAs & compliance) increments version; stale version returns 409
        ResponseEntity<MissionPortalDtos.LinkDto> patched = call(alice, HttpMethod.PATCH,
            "/projects/" + p1.getId() + "/portal-links/" + linkId,
            new MissionPortalDtos.PatchRequest("Updated", null, null, null, false, false, false, false, false, initialVersion),
            MissionPortalDtos.LinkDto.class);
        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patched.getBody().version()).isGreaterThan(initialVersion);

        ResponseEntity<String> stalePatch = call(alice, HttpMethod.PATCH,
            "/projects/" + p1.getId() + "/portal-links/" + linkId,
            new MissionPortalDtos.PatchRequest("Stale", null, null, null, true, null, null, null, null, initialVersion),
            String.class);
        assertThat(stalePatch.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Hidden sections return empty lists and compliance download is 404
        ResponseEntity<MissionPortalDtos.PublicPortal> gated = exchange(
            "/public/mission-portal/" + token, HttpMethod.GET, HttpEntity.EMPTY, MissionPortalDtos.PublicPortal.class);
        assertThat(gated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(gated.getBody().cras()).isEmpty();
        assertThat(gated.getBody().complianceDocuments()).isEmpty();
        assertThat(exchange("/public/mission-portal/" + token + "/compliance/" + doc.getId(),
            HttpMethod.GET, HttpEntity.EMPTY, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Expired link -> 404 (update via SQL to avoid Hibernate version race with openCount increment)
        jdbcTemplate.update("UPDATE mission_portal_links SET expires_at = ? WHERE id = ?",
            java.sql.Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS)), linkId);
        assertThat(exchange("/public/mission-portal/" + token, HttpMethod.GET, HttpEntity.EMPTY, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        // Restore expiry, disable owner -> 404
        jdbcTemplate.update("UPDATE mission_portal_links SET expires_at = NULL WHERE id = ?", linkId);
        var owner = users.findByEmail(aliceEmail).orElseThrow();
        owner.setDisabledAt(LocalDateTime.now().minusMinutes(5));
        users.saveAndFlush(owner);
        assertThat(exchange("/public/mission-portal/" + token, HttpMethod.GET, HttpEntity.EMPTY, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
