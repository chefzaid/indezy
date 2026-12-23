package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.pdf.InvoicePdfRenderer;
import dev.swirlit.indezy.service.FacturXCheckerService.CheckReport;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class PublicFacturXCheckerIntegrationTest {

    @Autowired private TestRestTemplate rest;
    @Autowired private InvoicePdfRenderer renderer;

    @Test
    void validatesFacturXPdfFlagsPlainPdfAndRejectsCorruptUploads() throws Exception {
        // 1. Valid Indezy Factur-X PDF passes all checks
        byte[] validFacturX = renderSampleFacturX();
        ResponseEntity<CheckReport> passResp = upload(validFacturX, "invoice-facturx.pdf", CheckReport.class);
        assertThat(passResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        CheckReport pass = passResp.getBody();
        assertThat(pass).isNotNull();
        assertThat(pass.overallStatus()).isEqualTo("PASS");
        assertThat(pass.pdfA3()).isTrue();
        assertThat(pass.hasFacturXml()).isTrue();
        assertThat(pass.detectedProfile()).isEqualTo("EN 16931");
        assertThat(pass.extracted().invoiceNumber()).isEqualTo("F2026-0042");

        // 2. Plain PDF without embedded XML returns FAIL with FACTURX_XML item
        ByteArrayOutputStream plainOut = new ByteArrayOutputStream();
        try (PDDocument plainDoc = new PDDocument()) {
            plainDoc.addPage(new PDPage());
            plainDoc.save(plainOut);
        }
        ResponseEntity<CheckReport> plainResp = upload(plainOut.toByteArray(), "plain.pdf", CheckReport.class);
        assertThat(plainResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(plainResp.getBody().hasFacturXml()).isFalse();
        assertThat(plainResp.getBody().overallStatus()).isEqualTo("FAIL");

        // 3. Corrupt / non-PDF bytes rejected with 400
        ResponseEntity<String> badResp = upload("not a pdf".getBytes(StandardCharsets.UTF_8), "fake.pdf", String.class);
        assertThat(badResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private <T> ResponseEntity<T> upload(byte[] bytes, String filename, Class<T> responseType) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        ByteArrayResource resource = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
        body.add("file", resource);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return rest.postForEntity("/public/tools/facturx-check", new HttpEntity<>(body, headers), responseType);
    }

    private byte[] renderSampleFacturX() {
        Invoice inv = new Invoice();
        inv.setStatus(InvoiceStatus.ISSUED);
        inv.setLanguage(DocumentLanguage.FR);
        inv.setNumber("F2026-0042");
        inv.setIssueDate(LocalDate.of(2026, 12, 1));
        inv.setDueDate(LocalDate.of(2026, 12, 31));
        inv.setLines(List.of(new InvoiceLine("Conseil Architecture", new BigDecimal("10"), new BigDecimal("700"), new BigDecimal("20"))));

        InvoiceSeller seller = new InvoiceSeller();
        seller.setName("Indezy Demo SASU");
        seller.setSiret("55210055400012");
        seller.setVatNumber("FR40552100554");
        seller.setVatExempt(false);
        seller.setAddress("10 Rue de la Paix\n75002 Paris");
        seller.setIban("FR7630006000011234567890189");
        seller.setBic("BNPAFRPP");

        InvoiceBuyer buyer = new InvoiceBuyer();
        buyer.setName("Client Exemple SA");
        buyer.setAddress("29 Boulevard Haussmann\n75009 Paris");
        buyer.setSiren("552120222");
        buyer.setVatNumber("FR27552120222");

        return renderer.render(inv, seller, buyer);
    }
}
