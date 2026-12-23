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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.LocalDate;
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
}
