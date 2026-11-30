package dev.swirlit.indezy.integration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Alice downloads her dossier de compétences over HTTP, named and anonymized; it holds her missions only. */
@org.springframework.test.context.bean.override.mockito.MockitoSpyBean(types = dev.swirlit.indezy.pdf.DossierPdfRenderer.class)
class DossierIntegrationTest extends TwoAccountsIntegrationTest {

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    @Test
    void downloadsTheDossierNamedOrAnonymized() throws IOException {
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "status", "WON", "clientId", aliceClientId,
            "startDate", "2025-03-01", "techStack", "Java, Kafka"), Map.class);
        call(bob, HttpMethod.POST, "/projects", Map.of("role", "Bob's mission", "dailyRate", 500, "status", "WON"), Map.class);

        ResponseEntity<byte[]> named = call(alice, HttpMethod.GET, "/users/dossier?language=EN", null, byte[].class);
        assertThat(named.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
        assertThat(named.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(named.getHeaders().getContentDisposition().getFilename()).startsWith("skills-profile-");
        assertThat(text(named.getBody())).contains("Lead Java · Alice Corp", "Environment: Java, Kafka").doesNotContain("Bob's mission");

        byte[] anonymous = call(alice, HttpMethod.GET, "/users/dossier?layout=ANONYMOUS", null, byte[].class).getBody();
        assertThat(text(anonymous)).contains("Client communiqué sur demande").doesNotContain("Alice Corp", aliceEmail);

        ResponseEntity<byte[]> word = call(alice, HttpMethod.GET, "/users/dossier?layout=ANONYMOUS&format=DOCX", null, byte[].class);
        assertThat(word.getHeaders().getContentType().toString()).isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(word.getHeaders().getContentDisposition().getFilename()).startsWith("dossier-competences-").endsWith(".docx");
        assertThat(new String(dev.swirlit.indezy.pdf.BillingDocxTest.parts(word.getBody()).get("word/document.xml"),
            java.nio.charset.StandardCharsets.UTF_8)).contains("Client communiqué sur demande").doesNotContain("Alice Corp", aliceEmail);

        assertThat(call(alice, HttpMethod.GET, "/users/dossier?layout=OTHER", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(exchange("/users/dossier", HttpMethod.GET, HttpEntity.EMPTY, String.class).getStatusCode().is4xxClientError()).isTrue();
    }

    @org.springframework.beans.factory.annotation.Autowired
    private dev.swirlit.indezy.pdf.DossierPdfRenderer renderer;

    /**
     * Drawing a dossier takes a moment (a second for a page previewed with a photo): the dossier, a profile's, its preview
     * and a shared link's are read in a short transaction and drawn after it, so no connection is held meanwhile.
     */
    @Test
    @SuppressWarnings("unchecked")
    void drawsDossiersWithNoTransactionOpen() {
        java.util.List<Boolean> inTransaction = new java.util.concurrent.CopyOnWriteArrayList<>();
        org.mockito.Mockito.doAnswer(invocation -> {
            inTransaction.add(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(renderer).render(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(dev.swirlit.indezy.pdf.DossierLook.class));
        long profile = ((Number) call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Lead Java"), Map.class)
            .getBody().get("id")).longValue();
        String token = (String) call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("profileId", profile, "recipient", "ESN Alpha",
            "layout", "ANONYMOUS", "days", 3), Map.class).getBody().get("token");
        HttpHeaders linked = new HttpHeaders();
        linked.set("X-Cv-Token", token);

        assertThat(call(alice, HttpMethod.GET, "/users/dossier", null, byte[].class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/" + profile + "/dossier", null, byte[].class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles/preview", Map.of("name", "Essai", "headline", "Lead Java"), byte[].class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(exchange("/public/cv-shares/dossier", HttpMethod.GET, new HttpEntity<>(linked), byte[].class).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(inTransaction).hasSize(4).containsOnly(false);
    }
}
