package dev.swirlit.indezy.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Each workspace's seller identity and its clients' billing identifiers, over HTTP. */
class BillingIdentityIntegrationTest extends TwoAccountsIntegrationTest {

    @Test
    @SuppressWarnings("unchecked")
    void keepsEachWorkspacesIdentityAndChecksIt() throws java.io.IOException {
        Map<String, Object> defaults = call(alice, HttpMethod.GET, "/users/billing", null, Map.class).getBody();
        assertThat(defaults).containsEntry("legalName", "alice Test").containsEntry("vatExempt", true).containsEntry("vatRate", 20.0)
            .containsEntry("paymentTermDays", 30).containsEntry("invoicePrefix", "F").containsEntry("latePaymentRate", null)
            .containsEntry("complete", false);

        Map<String, Object> identity = new HashMap<>(Map.of("legalName", "Alice Martin", "legalForm", "MICRO_ENTREPRISE",
            "siret", "123 456 789 00012", "vatExempt", true, "address", "18 rue du Sentier\n75002 Paris",
            "iban", "fr76 3000 6000 0112 3456 7890 189", "bic", "bnpafrpp", "paymentTermDays", 45, "latePaymentRate", 12.15));
        Map<String, Object> saved = call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody();
        assertThat(saved).containsEntry("siret", "12345678900012").containsEntry("iban", "FR7630006000011234567890189")
            .containsEntry("bic", "BNPAFRPP").containsEntry("paymentTermDays", 45).containsEntry("latePaymentRate", 12.15)
            .containsEntry("complete", true);
        assertThat(call(bob, HttpMethod.GET, "/users/billing", null, Map.class).getBody()).containsEntry("siret", null);
        // The terms and conditions printed after each quote, kept as written; too long ones refused.
        identity.put("quoteTerms", "  Article 1 — Objet\nToute prestation.  ");
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody())
            .containsEntry("quoteTerms", "Article 1 — Objet\nToute prestation.");
        Map<String, Object> tooLong = new HashMap<>(identity);
        tooLong.put("quoteTerms", "x".repeat(20_001));
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", tooLong, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        identity.remove("quoteTerms");
        // An accent colour dark enough to read; a pale one is refused.
        identity.put("accentColor", "#1f4e79");
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody()).containsEntry("accentColor", "#1F4E79")
            .doesNotContainKey("accentReadable");
        Map<String, Object> pale = new HashMap<>(identity);
        pale.put("accentColor", "#FFEE88");
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", pale, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        pale.put("accentColor", "#1f4e79");
        pale.put("quoteAccentColor", "#FFEE88");
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", pale, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/users/billing", null, Map.class).getBody()).containsEntry("logoPlacement", "LEFT")
            .containsEntry("logoSize", "MEDIUM");
        identity.put("logoPlacement", "RIGHT");
        identity.put("logoSize", "SMALL");
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody()).containsEntry("logoPlacement", "RIGHT")
            .containsEntry("logoSize", "SMALL");
        identity.put("font", "SERIF");
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody()).containsEntry("font", "SERIF");
        identity.remove("font");
        identity.put("header", "  Architecte   Java  ");
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody()).containsEntry("header", "Architecte Java");
        identity.remove("header");
        identity.put("footer", "  alice.dev  ");
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody()).containsEntry("footer", "alice.dev");
        identity.remove("footer");
        identity.remove("accentColor");
        // A logo, drawn anew; another workspace cannot read it, and taking it off keeps it for what was issued with it.
        java.awt.image.BufferedImage picture = new java.awt.image.BufferedImage(1200, 400, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        try {
            javax.imageio.ImageIO.write(picture, "png", png);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        org.springframework.util.LinkedMultiValueMap<String, Object> form = new org.springframework.util.LinkedMultiValueMap<>();
        form.add("file", new org.springframework.core.io.ByteArrayResource(png.toByteArray()) {
            @Override
            public String getFilename() {
                return "logo.png";
            }
        });
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.setBearerAuth(alice.token());
        headers.setContentType(org.springframework.http.MediaType.MULTIPART_FORM_DATA);
        Map<String, Object> withLogo = exchange("/users/billing/logo", HttpMethod.POST, new org.springframework.http.HttpEntity<>(form, headers),
            Map.class).getBody();
        long logo = ((Number) withLogo.get("logoId")).longValue();
        assertThat(call(alice, HttpMethod.GET, "/users/billing/logos/" + logo, null, byte[].class).getHeaders().getContentType())
            .hasToString("image/jpeg");
        assertThat(call(bob, HttpMethod.GET, "/users/billing/logos/" + logo, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        // Saving the identity keeps the logo; removing an unreferenced logo reclaims its blob.
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody()).containsEntry("logoId", (int) logo);
        assertThat(call(alice, HttpMethod.DELETE, "/users/billing/logo", null, Map.class).getBody()).containsEntry("logoId", null);
        assertThat(call(alice, HttpMethod.GET, "/users/billing/logos/" + logo, null, byte[].class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Terms and conditions as a PDF, appended after the quotes; anything else refused.
        org.springframework.util.LinkedMultiValueMap<String, Object> cgv = new org.springframework.util.LinkedMultiValueMap<>();
        cgv.add("file", new org.springframework.core.io.ByteArrayResource(dev.swirlit.indezy.ai.PostingPdfTextTest.pdf(false, "Article 1")) {
            @Override
            public String getFilename() {
                return "cgv.pdf";
            }
        });
        Map<String, Object> withTerms = exchange("/users/billing/quote-terms-file", HttpMethod.POST,
            new org.springframework.http.HttpEntity<>(cgv, headers), Map.class).getBody();
        long termsFile = ((Number) withTerms.get("quoteTermsFileId")).longValue();
        assertThat(call(alice, HttpMethod.GET, "/users/billing/quote-terms-files/" + termsFile, null, byte[].class).getHeaders().getContentType())
            .hasToString("application/pdf");
        assertThat(call(bob, HttpMethod.GET, "/users/billing/quote-terms-files/" + termsFile, null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody()).containsEntry("quoteTermsFileId", (int) termsFile);
        org.springframework.util.LinkedMultiValueMap<String, Object> notPdf = new org.springframework.util.LinkedMultiValueMap<>();
        notPdf.add("file", new org.springframework.core.io.ByteArrayResource(png.toByteArray()) {
            @Override
            public String getFilename() {
                return "cgv.png";
            }
        });
        assertThat(exchange("/users/billing/quote-terms-file", HttpMethod.POST, new org.springframework.http.HttpEntity<>(notPdf, headers),
            String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.DELETE, "/users/billing/quote-terms-file", null, Map.class).getBody())
            .containsEntry("quoteTermsFileId", null);

        // A wrong IBAN, SIRET or payment term is refused, and the saved identity kept.
        for (Map.Entry<String, Object> wrong : Map.<String, Object>of("iban", "FR7630006000011234567890188", "siret", "1234",
            "paymentTermDays", 90, "latePaymentRate", 101).entrySet()) {
            Map<String, Object> request = new HashMap<>(identity);
            request.put(wrong.getKey(), wrong.getValue());
            assertThat(call(alice, HttpMethod.PUT, "/users/billing", request, String.class).getStatusCode()).as(wrong.getKey())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        // Subject to VAT without a VAT number: not complete.
        identity.put("vatExempt", false);
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody()).containsEntry("complete", false);

        Map<String, Object> client = call(alice, HttpMethod.GET, "/clients/" + aliceClientId, null, Map.class).getBody();
        client.put("siren", "552 100 554");
        client.put("vatNumber", "fr 40 552100554");
        assertThat(call(alice, HttpMethod.PUT, "/clients/" + aliceClientId, client, Map.class).getBody())
            .containsEntry("siren", "552100554").containsEntry("vatNumber", "FR40552100554");
        client.put("siren", "55210");
        assertThat(call(alice, HttpMethod.PUT, "/clients/" + aliceClientId, client, String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsTheUrssafSettingsAndEstimatesTheContributionsFromThem() {
        Map<String, Object> identity = new HashMap<>(Map.of("legalName", "Alice Martin", "legalForm", "MICRO_ENTREPRISE"));
        // Read with their defaults, saved, and followed by the estimate.
        assertThat(call(alice, HttpMethod.GET, "/users/billing", null, Map.class).getBody()).containsEntry("microActivity", "BNC_SSI")
            .containsEntry("incomeTaxDischarge", false).containsEntry("declarationFrequency", "MONTHLY").containsEntry("ownContributionRate", null);
        identity.put("microActivity", "BIC_SERVICES");
        identity.put("incomeTaxDischarge", true);
        identity.put("declarationFrequency", "QUARTERLY");
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, Map.class).getBody()).containsEntry("microActivity", "BIC_SERVICES")
            .containsEntry("incomeTaxDischarge", true).containsEntry("declarationFrequency", "QUARTERLY");
        assertThat(call(alice, HttpMethod.GET, "/invoices/contributions?year=2026", null, Map.class).getBody()).containsEntry("rate", 22.9)
            .containsEntry("officialRate", true).containsEntry("frequency", "QUARTERLY");
        identity.put("ownContributionRate", 101);
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", identity, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
