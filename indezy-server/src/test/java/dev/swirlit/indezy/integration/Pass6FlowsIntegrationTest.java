package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.ComplianceDtos;
import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.dto.NetworkFileDtos;
import dev.swirlit.indezy.dto.PublicProfileSettingsDto;
import dev.swirlit.indezy.dto.SupportDtos;
import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.dto.WebhookDtos;
import dev.swirlit.indezy.model.SupportRequest;
import dev.swirlit.indezy.model.WebhookDelivery;
import dev.swirlit.indezy.model.enums.WebhookDeliveryStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.WebhookDeliveryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 6 HTTP integration tests covering previously untested endpoints:
 * public compliance pack ZIP + in-place file replacement, public profile CV PDF download,
 * signed public network file serving, support multi-turn lifecycle + admin close/reopen,
 * webhook secret rotation + version + delivery retry, simulator advanced endpoints (optimize/reverse/are-arce/staff-roi/holding),
 * SSO restore CSRF header guard, and testimonial import + renew.
 */
@TestPropertySource(properties = "indezy.admin.emails=" + AdminIntegrationTest.CHIEF)
class Pass6FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    private static final byte[] MINIMAL_PDF_V1 = "%PDF-1.4\n%v1-payload\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] MINIMAL_PDF_V2 = "%PDF-1.4\n%v2-updated-payload\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    @Autowired
    private WebhookDeliveryRepository webhookDeliveries;

    private HttpEntity<MultiValueMap<String, Object>> multipartPdf(Account account, String fieldName, String fileName,
                                                                   byte[] bytes, Map<String, String> extras) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add(fieldName, new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return fileName;
            }
        });
        extras.forEach(body::add);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(account.token());
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return new HttpEntity<>(body, headers);
    }

    private byte[] tinyPng() throws Exception {
        BufferedImage img = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private Account adminAccount() {
        LoginRequest req = new LoginRequest();
        req.setEmail(AdminIntegrationTest.CHIEF);
        req.setPassword(PASSWORD);
        ResponseEntity<Map> login = post("/auth/login", req);
        if (login.getStatusCode() != HttpStatus.OK) {
            registerAs(AdminIntegrationTest.CHIEF);
            login = post("/auth/login", req);
        }
        Map<?, ?> user = (Map<?, ?>) login.getBody().get("user");
        return new Account((String) login.getBody().get("token"), ((Number) user.get("id")).longValue());
    }

    @Test
    void compliancePackZipReflectsInPlaceFileReplacementAndRevocation() throws Exception {
        ResponseEntity<ComplianceDtos.Document> uploaded = exchange("/compliance-documents", HttpMethod.POST,
            multipartPdf(alice, "file", "urssaf-v1.pdf", MINIMAL_PDF_V1, Map.of("type", "URSSAF_VIGILANCE", "label", "URSSAF Q4")),
            ComplianceDtos.Document.class);
        assertThat(uploaded.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long docId = uploaded.getBody().id();

        ComplianceDtos.PackRequest packReq = new ComplianceDtos.PackRequest("Big ESN", List.of(docId), 14);
        ResponseEntity<ComplianceDtos.CreatedPack> createdPack = call(alice, HttpMethod.POST, "/compliance-packs",
            packReq, ComplianceDtos.CreatedPack.class);
        assertThat(createdPack.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String token = createdPack.getBody().token();
        Long packId = createdPack.getBody().pack().id();

        HttpHeaders packHeaders = new HttpHeaders();
        packHeaders.set("X-Pack-Token", token);

        // 1. Download ZIP via public token and verify v1 bytes inside archive
        ResponseEntity<byte[]> zipV1 = exchange("/public/compliance-packs/zip", HttpMethod.GET,
            new HttpEntity<>(packHeaders), byte[].class);
        assertThat(zipV1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(zipV1.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(firstZipEntryContent(zipV1.getBody())).contains("%v1-payload");

        // 2. Replace document file in place without changing pack link
        ResponseEntity<ComplianceDtos.Document> replaced = exchange("/compliance-documents/" + docId + "/file", HttpMethod.PUT,
            multipartPdf(alice, "file", "urssaf-v2.pdf", MINIMAL_PDF_V2, Map.of()),
            ComplianceDtos.Document.class);
        assertThat(replaced.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 3. Same pack token now serves updated v2 bytes in ZIP
        ResponseEntity<byte[]> zipV2 = exchange("/public/compliance-packs/zip", HttpMethod.GET,
            new HttpEntity<>(packHeaders), byte[].class);
        assertThat(zipV2.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(firstZipEntryContent(zipV2.getBody())).contains("%v2-updated-payload");

        // 4. Revoke link -> 404
        assertThat(call(alice, HttpMethod.POST, "/compliance-packs/" + packId + "/revoke", "{}", ComplianceDtos.Pack.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> revoked = exchange("/public/compliance-packs/zip", HttpMethod.GET,
            new HttpEntity<>(packHeaders), String.class);
        assertThat(revoked.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private String firstZipEntryContent(byte[] zipBytes) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry = zis.getNextEntry();
            assertThat(entry).isNotNull();
            return new String(zis.readAllBytes(), StandardCharsets.US_ASCII);
        }
    }

    @Test
    void publicProfileCvDownloadRespectsEnabledFlagAndSetsSecurityHeaders() {
        String slug = "pub-cv-" + UUID.randomUUID().toString().substring(0, 8);
        // Disabled / unknown slug returns 404
        assertThat(exchange("/public/profiles/" + slug + "/cv.pdf", HttpMethod.GET, HttpEntity.EMPTY, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Upload a kept CV and enable public profile with useKeptCv=true
        assertThat(exchange("/users/cv", HttpMethod.POST,
            multipartPdf(alice, "file", "alice-cv.pdf", MINIMAL_PDF_V1, Map.of()), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        PublicProfileSettingsDto settings = new PublicProfileSettingsDto(true, slug, null, true);
        assertThat(call(alice, HttpMethod.PUT, "/users/public-profile", settings, PublicProfileSettingsDto.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<byte[]> pdf = exchange("/public/profiles/" + slug + "/cv.pdf", HttpMethod.GET, HttpEntity.EMPTY, byte[].class);
        assertThat(pdf.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pdf.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(pdf.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(pdf.getHeaders().getFirst("Content-Security-Policy")).contains("sandbox");
        assertThat(new String(pdf.getBody(), 0, 4, StandardCharsets.US_ASCII)).isEqualTo("%PDF");

        // Turning public profile off returns 404
        assertThat(call(alice, HttpMethod.PUT, "/users/public-profile",
            new PublicProfileSettingsDto(false, slug, null, false), PublicProfileSettingsDto.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(exchange("/public/profiles/" + slug + "/cv.pdf", HttpMethod.GET, HttpEntity.EMPTY, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void signedPublicNetworkFileServesValidSignatureAndRejectsTampering() throws Exception {
        // Alice joins network and uploads a PNG image
        String handle = "al" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        Map<String, Boolean> fields = Map.of("photo", true, "headline", true, "stack", true,
            "location", true, "availability", true, "languages", true, "remote", false);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership", Map.of("handle", handle, "fields", fields), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<NetworkFileDtos.Uploaded> uploaded = exchange("/network/files", HttpMethod.POST,
            multipartPdf(alice, "file", "shot.png", tinyPng(), Map.of()), NetworkFileDtos.Uploaded.class);
        assertThat(uploaded.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String signedPath = uploaded.getBody().file().url();
        assertThat(signedPath).startsWith("/public/network-files/");
        ResponseEntity<byte[]> ok = exchange(signedPath, HttpMethod.GET, HttpEntity.EMPTY, byte[].class);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ok.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(ok.getHeaders().getFirst("Content-Security-Policy")).contains("sandbox");
        assertThat(ok.getHeaders().getFirst("Cross-Origin-Resource-Policy")).isEqualTo("same-site");

        // Tampered signature -> 404
        String tampered = signedPath.substring(0, signedPath.lastIndexOf('=') + 1) + "forged-sig";
        assertThat(exchange(tampered, HttpMethod.GET, HttpEntity.EMPTY, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void supportMultiTurnLifecycleAdminCloseReopenAndCrossUserIsolation() {
        Account admin = adminAccount();

        // Alice creates a support request
        SupportDtos.NewRequest createdReq = new SupportDtos.NewRequest(
            SupportRequest.Kind.PROBLEM, "Export timeout", "Large export took long", null);
        ResponseEntity<SupportDtos.Request> created = call(alice, HttpMethod.POST, "/support/requests",
            createdReq, SupportDtos.Request.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long reqId = created.getBody().id();

        // Bob cannot reply or resolve Alice's request (404)
        assertThat(call(bob, HttpMethod.POST, "/support/requests/" + reqId + "/reply",
            new SupportDtos.Reply("Trying IDOR"), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/support/requests/" + reqId + "/resolve",
            "{}", String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Admin answers without closing -> ANSWERED
        ResponseEntity<SupportDtos.Request> answered = call(admin, HttpMethod.PUT, "/admin/support/requests/" + reqId,
            new SupportDtos.Answer("Can you share the export size?", false), SupportDtos.Request.class);
        assertThat(answered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(answered.getBody().status()).isEqualTo(SupportRequest.Status.ANSWERED);

        // Alice replies -> reopens to OPEN
        ResponseEntity<SupportDtos.Request> replied = call(alice, HttpMethod.POST, "/support/requests/" + reqId + "/reply",
            new SupportDtos.Reply("Around 8 MB JSON."), SupportDtos.Request.class);
        assertThat(replied.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replied.getBody().status()).isEqualTo(SupportRequest.Status.OPEN);

        // Admin closes without reply -> CLOSED, then reopens -> OPEN
        ResponseEntity<SupportDtos.Request> closed = call(admin, HttpMethod.POST, "/admin/support/requests/" + reqId + "/close",
            "{}", SupportDtos.Request.class);
        assertThat(closed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(closed.getBody().status()).isEqualTo(SupportRequest.Status.CLOSED);

        ResponseEntity<SupportDtos.Request> reopened = call(admin, HttpMethod.POST, "/admin/support/requests/" + reqId + "/reopen",
            "{}", SupportDtos.Request.class);
        assertThat(reopened.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(reopened.getBody().status()).isEqualTo(SupportRequest.Status.OPEN);

        // Alice marks resolved -> CLOSED
        ResponseEntity<SupportDtos.Request> resolved = call(alice, HttpMethod.POST, "/support/requests/" + reqId + "/resolve",
            "{}", SupportDtos.Request.class);
        assertThat(resolved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resolved.getBody().status()).isEqualTo(SupportRequest.Status.CLOSED);
    }

    @Test
    void webhookSecretRotationExposesVersionAndRetriesFailedDelivery() {
        WebhookDtos.Write write = new WebhookDtos.Write("https://example.com/hook", Set.of(WebhookEvent.INVOICE_PAID), true);
        ResponseEntity<WebhookDtos.Created> created = call(alice, HttpMethod.POST, "/users/webhooks",
            write, WebhookDtos.Created.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long webhookId = created.getBody().webhook().id();
        String initialSecret = created.getBody().secret();
        assertThat(created.getBody().webhook().version()).isNotNull();

        // Rotate secret -> new secret & incremented version
        ResponseEntity<WebhookDtos.Created> rotated = call(alice, HttpMethod.POST,
            "/users/webhooks/" + webhookId + "/rotate-secret", "{}", WebhookDtos.Created.class);
        assertThat(rotated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rotated.getBody().secret()).hasSize(64).isNotEqualTo(initialSecret);
        assertThat(rotated.getBody().webhook().version()).isGreaterThan(created.getBody().webhook().version());

        // Create a failed delivery and retry it over HTTP -> resets to PENDING
        WebhookDelivery failed = new WebhookDelivery();
        failed.setWebhookId(webhookId);
        failed.setEvent(WebhookEvent.INVOICE_PAID);
        failed.setPayload("{\"id\":1}");
        failed.setStatus(WebhookDeliveryStatus.FAILED);
        failed.setAttempts(5);
        failed.setNextAttemptAt(Instant.now());
        Long deliveryId = webhookDeliveries.saveAndFlush(failed).getId();

        ResponseEntity<WebhookDtos.Delivery> retried = call(alice, HttpMethod.POST,
            "/users/webhooks/" + webhookId + "/deliveries/" + deliveryId + "/retry", "{}", WebhookDtos.Delivery.class);
        assertThat(retried.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(retried.getBody().status()).isEqualTo(WebhookDeliveryStatus.PENDING);
        assertThat(retried.getBody().attempts()).isZero();
    }

    @Test
    void simulatorAdvancedEndpointsReturnComputationsAndValidateInput() {
        Map<String, Object> baseInput = Map.of(
            "taxYear", 2026,
            "status", "SASU_IS",
            "tjm", 650,
            "billedDays", 210
        );

        assertThat(call(alice, HttpMethod.POST, "/simulators/optimize",
            Map.of("input", baseInput, "objective", "MAX_TOTAL_WEALTH"), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.POST, "/simulators/reverse",
            Map.of("input", baseInput, "targetNetMonthly", 5500), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.POST, "/simulators/are-arce",
            Map.of("input", baseInput, "horizonMonths", 24), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.POST, "/simulators/staff-roi",
            baseInput, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.POST, "/simulators/holding",
            baseInput, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Invalid targetNetMonthly (0) rejected with 400
        assertThat(call(alice, HttpMethod.POST, "/simulators/reverse",
            Map.of("input", baseInput, "targetNetMonthly", 0), Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void ssoRestoreRequiresCustomHeaderAndTestimonialsSupportImportAndRenew() {
        // POST /auth/sso/restore without X-Requested-With is refused with 403
        assertThat(exchange("/auth/sso/restore", HttpMethod.POST, HttpEntity.EMPTY, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Import external testimonial (LinkedIn) -> 201
        TestimonialDtos.ImportRequest imp = new TestimonialDtos.ImportRequest(
            "Claire Martin", "CTO at Acme", "Outstanding Java architecture leadership and crisp delivery across the entire migration.");
        ResponseEntity<TestimonialDtos.Testimonial> imported = call(alice, HttpMethod.POST, "/testimonials/import",
            imp, TestimonialDtos.Testimonial.class);
        assertThat(imported.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(imported.getBody().authorName()).isEqualTo("Claire Martin");

        // Request pending testimonial & renew its token -> 200 with fresh token
        TestimonialDtos.Request req = new TestimonialDtos.Request(null, null, "Marc", "Dupont", "marc@acme.test");
        ResponseEntity<TestimonialDtos.Link> asked = call(alice, HttpMethod.POST, "/testimonials",
            req, TestimonialDtos.Link.class);
        assertThat(asked.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String firstToken = asked.getBody().token();
        Long testimonialId = asked.getBody().testimonial().id();

        ResponseEntity<TestimonialDtos.Link> renewed = call(alice, HttpMethod.POST,
            "/testimonials/" + testimonialId + "/renew", "{}", TestimonialDtos.Link.class);
        assertThat(renewed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(renewed.getBody().token()).isNotBlank().isNotEqualTo(firstToken);
    }
}
