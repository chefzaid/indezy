package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.ContractAnalysisDtos;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ContractPoint;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end PDF/DOCX contract & PO extraction and atomic apply integration test. */
class ContractAnalysisIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private FreelanceRepository freelances;

    @Autowired
    private ClientRepository clients;

    @Autowired
    private ProjectRepository projects;

    private static byte[] buildSamplePdf(String... lines) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                cs.beginText();
                cs.newLineAtOffset(50, 740);
                for (String line : lines) {
                    cs.showText(line);
                    cs.newLineAtOffset(0, -16);
                }
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void analyzesFrenchContractPdfDetectsRisksAndAppliesPoAndChecklist() throws Exception {
        Freelance f = freelances.findById(alice.freelanceId()).orElseThrow();
        Client client = new Client();
        client.setFreelance(f);
        client.setCompanyName("Bank Corp");
        client.setCity("Paris");
        client.setIsFinal(true);
        client = clients.save(client);

        Project project = new Project();
        project.setFreelance(f);
        project.setClient(client);
        project.setRole("Java Architect");
        project.setDailyRate(700);
        project.setStatus(ProjectStatus.WON);
        project = projects.save(project);

        byte[] pdf = buildSamplePdf(
            "Bon de commande: BC-2026-8842",
            "Periode du 01/03/2026 au 31/08/2026 - 110 jours - TJM 700 EUR",
            "Delai de paiement : 75 jours date de facture",
            "Clause de non-sollicitation : 18 mois apres la fin de la mission.",
            "Cession de propriete intellectuelle immediate des livrables.",
            "Clause penale et responsabilite illimitee en cas de retard."
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(alice.token());
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        LinkedMultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(pdf) {
            @Override
            public String getFilename() {
                return "contrat-bc.pdf";
            }
        });

        ResponseEntity<ContractAnalysisDtos.AnalysisResult> analyzed = exchange(
            "/projects/" + project.getId() + "/contract-analysis", HttpMethod.POST,
            new HttpEntity<>(body, headers), ContractAnalysisDtos.AnalysisResult.class);
        assertThat(analyzed.getStatusCode()).isEqualTo(HttpStatus.OK);
        ContractAnalysisDtos.AnalysisResult res = analyzed.getBody();
        assertThat(res).isNotNull();
        assertThat(res.purchaseOrder()).isNotNull();
        assertThat(res.purchaseOrder().number()).isEqualTo("BC-2026-8842");
        assertThat(res.purchaseOrder().paymentTermDays()).isEqualTo(75);
        assertThat(res.nonSolicitationMonths()).isEqualTo(18);
        assertThat(res.findings()).extracting(ContractAnalysisDtos.Finding::point)
            .contains(ContractPoint.PAYMENT_TERMS, ContractPoint.NON_SOLICITATION);

        // Apply extracted PO + non-solicitation + checklist
        ContractAnalysisDtos.ApplyRequest applyReq = new ContractAnalysisDtos.ApplyRequest(
            true, res.purchaseOrder(), true, res.nonSolicitationMonths(), true, res.missionEndDate(),
            List.of(new ContractAnalysisDtos.CheckUpdate(ContractPoint.PAYMENT_TERMS, false, "75j hors LME")),
            project.getVersion());
        ResponseEntity<ContractAnalysisDtos.ApplyResponse> applied = call(alice, HttpMethod.POST,
            "/projects/" + project.getId() + "/contract-analysis/apply", applyReq, ContractAnalysisDtos.ApplyResponse.class);
        assertThat(applied.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(applied.getBody()).isNotNull();
        assertThat(applied.getBody().createdPurchaseOrder()).isNotNull();
        assertThat(applied.getBody().createdPurchaseOrder().number()).isEqualTo("BC-2026-8842");
        assertThat(applied.getBody().project().getNonSolicitationMonths()).isEqualTo(18);

        // Bob cannot analyze Alice's project
        HttpHeaders bobHeaders = new HttpHeaders();
        bobHeaders.setBearerAuth(bob.token());
        bobHeaders.setContentType(MediaType.MULTIPART_FORM_DATA);
        assertThat(exchange("/projects/" + project.getId() + "/contract-analysis", HttpMethod.POST,
            new HttpEntity<>(body, bobHeaders), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
