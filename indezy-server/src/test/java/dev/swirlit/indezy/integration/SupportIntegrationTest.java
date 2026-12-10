package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.media.MalwareScanner;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.util.LinkedMultiValueMap;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.MULTIPART_FORM_DATA;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Alice writes to support from the app, a visitor from the Contact page; an administrator answers, which emails them; Bob sees neither. */
@TestPropertySource(properties = {"indezy.admin.emails=" + AdminIntegrationTest.CHIEF, "indezy.mail.resend-api-key=re_test"})
class SupportIntegrationTest extends TwoAccountsIntegrationTest {

    @MockitoBean
    private ResendMailer mailer;

    @MockitoBean
    private MalwareScanner scanner;

    private Account chief() {
        LoginRequest request = new LoginRequest();
        request.setEmail(AdminIntegrationTest.CHIEF);
        request.setPassword(PASSWORD);
        ResponseEntity<Map> signedIn = post("/auth/login", request);
        if (signedIn.getStatusCode() != HttpStatus.OK) {
            registerAs(AdminIntegrationTest.CHIEF);
            signedIn = post("/auth/login", request);
        }
        Map<?, ?> user = (Map<?, ?>) signedIn.getBody().get("user");
        return new Account((String) signedIn.getBody().get("token"), ((Number) user.get("id")).longValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void answersAMembersRequestAndTellsThem() throws Exception {
        when(mailer.configured()).thenReturn(true);
        // Resend is called once the answer is saved, outside any transaction.
        when(mailer.send(any())).thenAnswer(invocation -> {
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("Emailed inside a transaction");
            }
            return "e-1";
        });
        assertThat(call(alice, HttpMethod.POST, "/support/requests", Map.of("kind", "PROBLEM", "subject", " "), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<Map> sent = call(alice, HttpMethod.POST, "/support/requests", Map.of("kind", "PROBLEM", "subject", " Invoice PDF empty ",
            "description", "The PDF of F2026-0003 is blank.", "context", "Page: /invoices · Chrome 153 · 1280×900 · en"), Map.class);
        assertThat(sent.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(sent.getBody()).containsEntry("subject", "Invoice PDF empty").containsEntry("status", "OPEN").containsEntry("answer", null);
        long id = ((Number) sent.getBody().get("id")).longValue();

        assertThat(call(bob, HttpMethod.GET, "/support/requests", null, List.class).getBody()).isEmpty();
        assertThat(call(bob, HttpMethod.GET, "/admin/support/requests", null, String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        Account chief = chief();
        List<Map<String, Object>> received = call(chief, HttpMethod.GET, "/admin/support/requests", null, List.class).getBody();
        Map<String, Object> mine = received.stream().filter(entry -> ((Number) ((Map<String, Object>) entry.get("request")).get("id")).longValue() == id)
            .findFirst().orElseThrow();
        assertThat(mine).containsEntry("email", aliceEmail);
        assertThat(call(bob, HttpMethod.PUT, "/admin/support/requests/" + id, Map.of("answer", "x", "close", false), String.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(chief, HttpMethod.PUT, "/admin/support/requests/" + id, Map.of("answer", "Fixed in today's release.", "close", true),
            Map.class).getBody()).containsEntry("status", "CLOSED").containsEntry("answer", "Fixed in today's release.");

        List<Map<String, Object>> list = call(alice, HttpMethod.GET, "/support/requests", null, List.class).getBody();
        assertThat(list).hasSize(1);
        assertThat(list.getFirst()).containsEntry("answer", "Fixed in today's release.").containsEntry("context",
            "Page: /invoices · Chrome 153 · 1280×900 · en");
        ArgumentCaptor<Email> email = ArgumentCaptor.forClass(Email.class);
        verify(mailer).send(email.capture());
        assertThat(email.getValue().to()).isEqualTo(aliceEmail);
        assertThat(email.getValue().text()).contains("Invoice PDF empty", "/support").doesNotContain("Fixed in today's release.");
    }

    @Test
    void takesTenRequestsADayAtMost() {
        for (int index = 0; index < 10; index++) {
            call(alice, HttpMethod.POST, "/support/requests", Map.of("kind", "QUESTION", "subject", "Q" + index, "description", "?"), Map.class);
        }
        assertThat(call(alice, HttpMethod.POST, "/support/requests", Map.of("kind", "QUESTION", "subject", "Q", "description", "?"), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void takesScreenshotsAndPdfsWithARequestJustSent() throws IOException {
        long id = idOf(call(alice, HttpMethod.POST, "/support/requests", Map.of("kind", "PROBLEM", "subject", "Blank page", "description", "See."),
            Map.class));
        String files = "/support/requests/" + id + "/attachments";
        BufferedImage picture = new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(picture, "png", png);

        ResponseEntity<Map> screenshot = upload(alice, files, png.toByteArray(), "C:\\Users\\a\\capture.png");
        assertThat(screenshot.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        // Drawn anew, as the network's images: an opaque screenshot becomes a JPEG.
        assertThat(screenshot.getBody()).containsEntry("fileName", "capture.jpg").containsEntry("contentType", "image/jpeg");
        assertThat(upload(alice, files, dev.swirlit.indezy.ai.PostingPdfTextTest.pdf(false, "Trace"), "trace.pdf").getBody())
            .containsEntry("contentType", "application/pdf");
        // Neither another file kind, nor Bob, nor a fourth file.
        assertThat(upload(alice, files, "hello".getBytes(StandardCharsets.UTF_8), "notes.txt").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(upload(bob, files, png.toByteArray(), "x.png").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        upload(alice, files, png.toByteArray(), "third.png");
        assertThat(upload(alice, files, png.toByteArray(), "fourth.png").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        List<Map<String, Object>> mine = call(alice, HttpMethod.GET, "/support/requests", null, List.class).getBody();
        List<Map<String, Object>> attached = (List<Map<String, Object>>) mine.getFirst().get("attachments");
        assertThat(attached).extracting(file -> file.get("fileName")).containsExactly("capture.jpg", "trace.pdf", "third.jpg");
        String first = files + "/" + attached.getFirst().get("id");
        ResponseEntity<byte[]> served = call(alice, HttpMethod.GET, first, null, byte[].class);
        assertThat(served.getHeaders().getContentType()).hasToString("image/jpeg");
        assertThat(served.getHeaders().getFirst("Content-Security-Policy")).isEqualTo("sandbox; default-src 'none'");
        assertThat(call(bob, HttpMethod.GET, first, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(chief(), HttpMethod.GET, first, null, byte[].class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // A request sent over an hour ago takes no more files.
        long older = idOf(call(alice, HttpMethod.POST, "/support/requests", Map.of("kind", "QUESTION", "subject", "Old", "description", "?"),
            Map.class));
        jdbcTemplate.update("UPDATE support_requests SET created_at = ? WHERE id = ?", java.time.LocalDateTime.now().minusHours(2), older);
        assertThat(upload(alice, "/support/requests/" + older + "/attachments", png.toByteArray(), "late.png").getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void refusesAnotherDocumentOrOneHoldingMalwareAndShortensALongName() throws IOException {
        long id = idOf(call(alice, HttpMethod.POST, "/support/requests", Map.of("kind", "PROBLEM", "subject", "Files", "description", "?"),
            Map.class));
        String files = "/support/requests/" + id + "/attachments";
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(docx)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write("<w:document/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        byte[] pdf = dev.swirlit.indezy.ai.PostingPdfTextTest.pdf(false, "Trace");

        // A Word document is a document the network shares, but not one support takes.
        ResponseEntity<Map> word = upload(alice, files, docx.toByteArray(), "report.docx");
        assertThat(word.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((String) word.getBody().get("message")).isEqualTo("Send a screenshot (PNG, JPEG) or a PDF");

        when(scanner.scan(any())).thenReturn(Optional.of("Eicar-Test-Signature"));
        ResponseEntity<Map> infected = upload(alice, files, pdf, "trace.pdf");
        assertThat(infected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((String) infected.getBody().get("message")).contains("Eicar-Test-Signature");

        // Kept: the name's last 200 characters, without its folders.
        when(scanner.scan(any())).thenReturn(Optional.empty());
        ResponseEntity<Map> kept = upload(alice, files, pdf, "/tmp/folder/" + "a".repeat(250) + ".pdf");
        assertThat(kept.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat((String) kept.getBody().get("fileName")).isEqualTo("a".repeat(196) + ".pdf");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM support_attachments WHERE request_id = ?", Integer.class, id)).isOne();
    }

    @Test
    void refusesAnEmptyOrTooLargeFile() {
        long id = idOf(call(alice, HttpMethod.POST, "/support/requests", Map.of("kind", "PROBLEM", "subject", "Sizes", "description", "?"),
            Map.class));
        String files = "/support/requests/" + id + "/attachments";

        assertThat(upload(alice, files, new byte[0], "empty.pdf").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(upload(alice, files, new byte[dev.swirlit.indezy.model.SupportAttachment.MAX_BYTES + 1], "large.pdf").getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void answersARequestEvenWhenItsEmailCannotGoOrEmailIsNotSetUp() throws InterruptedException {
        Account chief = chief();
        long failing = idOf(call(alice, HttpMethod.POST, "/support/requests", Map.of("kind", "QUESTION", "subject", "Mail down", "description", "?"),
            Map.class));
        when(mailer.configured()).thenReturn(true);
        when(mailer.send(any())).thenThrow(new dev.swirlit.indezy.mail.MailException("Resend answered 503"));
        assertThat(call(chief, HttpMethod.PUT, "/admin/support/requests/" + failing, Map.of("answer", "Done.", "close", false), Map.class)
            .getBody()).containsEntry("status", "ANSWERED");

        long unset = idOf(call(alice, HttpMethod.POST, "/support/requests", Map.of("kind", "QUESTION", "subject", "No mail", "description", "?"),
            Map.class));
        when(mailer.configured()).thenReturn(false);
        assertThat(call(chief, HttpMethod.PUT, "/admin/support/requests/" + unset, Map.of("answer", "Done.", "close", true), Map.class)
            .getBody()).containsEntry("status", "CLOSED");
        // Only the first answer tried to email: none without email set up.
        verify(mailer, org.mockito.Mockito.times(1)).send(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void answersAVisitorFromTheContactPageByEmail() throws Exception {
        when(mailer.configured()).thenReturn(true);
        when(mailer.send(any())).thenReturn("e-2");
        String address = "203.0.113.41";
        assertThat(visitor(address, Map.of("email", "lea@example", "kind", "QUESTION", "subject", "Teams", "description", "?")).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(visitor(address, Map.of("email", "Lea@Example.org", "kind", "QUESTION", "subject", " Teams pricing ",
            "description", "Do you have a plan for five freelancers?", "language", "EN")).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        // A robot filling the field hidden from people is answered alike, and nothing is kept.
        assertThat(visitor(address, Map.of("email", "bot@example.org", "kind", "QUESTION", "subject", "Cheap SEO", "description", "Buy",
            "website", "https://spam.example")).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        Account chief = chief();
        List<Map<String, Object>> received = call(chief, HttpMethod.GET, "/admin/support/requests", null, List.class).getBody();
        assertThat(received).noneMatch(entry -> "Cheap SEO".equals(((Map<String, Object>) entry.get("request")).get("subject")));
        Map<String, Object> lea = received.stream().filter(entry -> "Teams pricing".equals(((Map<String, Object>) entry.get("request")).get("subject")))
            .findFirst().orElseThrow();
        assertThat(lea).containsEntry("userId", null).containsEntry("email", "lea@example.org");
        long id = ((Number) ((Map<String, Object>) lea.get("request")).get("id")).longValue();
        // Neither a member nor anyone else reads a visitor's request.
        assertThat(call(alice, HttpMethod.GET, "/support/requests", null, List.class).getBody())
            .noneMatch(request -> "Teams pricing".equals(((Map<String, Object>) request).get("subject")));

        assertThat(call(chief, HttpMethod.PUT, "/admin/support/requests/" + id, Map.of("answer", "Yes: the Teams tier.\nWe will write.", "close", false),
            Map.class).getBody()).containsEntry("status", "ANSWERED");
        ArgumentCaptor<Email> email = ArgumentCaptor.forClass(Email.class);
        verify(mailer).send(email.capture());
        // The answer itself, in the language they wrote in: they have no account to read it in.
        assertThat(email.getValue().to()).isEqualTo("lea@example.org");
        assertThat(email.getValue().subject()).isEqualTo("Indezy support answered your request");
        assertThat(email.getValue().text()).contains("Teams pricing", "Yes: the Teams tier.\nWe will write.", "/contact");
        assertThat(email.getValue().html()).contains("Yes: the Teams tier.<br>We will write.");

        // Three an hour from one address.
        for (int index = 0; index < 2; index++) {
            assertThat(visitor(address, Map.of("email", "lea@example.org", "kind", "QUESTION", "subject", "Again " + index, "description", "?"))
                .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        }
        ResponseEntity<String> refused = visitor(address, Map.of("email", "lea@example.org", "kind", "QUESTION", "subject", "More", "description", "?"));
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(refused.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("3600");
        assertThat(visitor("203.0.113.42", Map.of("email", "max@example.org", "kind", "PROBLEM", "subject", "Sign-in", "description", "?"))
            .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    private ResponseEntity<String> visitor(String address, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Forwarded-For", address);
        return exchange("/public/support/requests", HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private ResponseEntity<Map> upload(Account account, String path, byte[] content, String name) {
        LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return name;
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(account.token());
        headers.setContentType(MULTIPART_FORM_DATA);
        return exchange(path, HttpMethod.POST, new HttpEntity<>(form, headers), Map.class);
    }
}
