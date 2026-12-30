package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.SupportDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.mail.SupportAnswerEmailComposer;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.SupportAttachment;
import dev.swirlit.indezy.model.SupportMessage;
import dev.swirlit.indezy.model.SupportRequest;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.SupportAttachmentRepository;
import dev.swirlit.indezy.repository.SupportMessageRepository;
import dev.swirlit.indezy.repository.SupportRequestRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SupportServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Mock
    private SupportRequestRepository requests;
    @Mock
    private SupportAttachmentRepository attachments;
    @Mock
    private MalwareScanner scanner;
    @Mock
    private UserRepository users;
    @Mock
    private AdminService admin;
    @Mock
    private ResendMailer mailer;
    @Mock
    private SupportAnswerEmailComposer composer;
    @Mock
    private SupportMessageRepository messages;

    private SupportService service;

    @BeforeEach
    void setUp() {
        service = new SupportService(requests, attachments, scanner, users, admin, mailer, composer,
            FIXED_CLOCK, Transactions.inline());
        service.setMessages(messages);
        lenient().when(requests.save(any())).thenAnswer(inv -> {
            SupportRequest r = inv.getArgument(0);
            if (r.getId() == null) {
                r.setId(10L);
            }
            return r;
        });
        lenient().when(attachments.listFor(anyList())).thenReturn(List.of());
        lenient().when(messages.findByRequestIdInOrderBySentAtAscIdAsc(anyList())).thenReturn(List.of());
        lenient().when(messages.findByRequestIdOrderBySentAtAscIdAsc(any())).thenReturn(List.of());
    }

    @Test
    void createContactMineAndReceivedCoverLimitsHoneypotAndAdminFiltering() {
        // Daily limit enforced
        when(requests.countByUserIdAndCreatedAtAfter(eq(1L), any())).thenReturn((long) SupportService.DAILY_MAX);
        assertThatThrownBy(() -> service.create(1L, new SupportDtos.NewRequest(
            SupportRequest.Kind.PROBLEM, "Subj", "Desc", null))).isInstanceOf(InvalidStateException.class);

        when(requests.countByUserIdAndCreatedAtAfter(eq(1L), any())).thenReturn(0L);
        SupportDtos.Request created = service.create(1L, new SupportDtos.NewRequest(
            SupportRequest.Kind.QUESTION, "  Help  ", "  Details  ", "  /invoices  "));
        assertThat(created.subject()).isEqualTo("Help");
        assertThat(created.context()).isEqualTo("/invoices");

        // Visitor honeypot silently drops
        service.contact("1.2.3.4", new SupportDtos.VisitorRequest(
            "bot@evil.test", SupportRequest.Kind.QUESTION, "Spam", "Spam", null, "https://spam.invalid"));
        verify(requests, never()).countByUserIdIsNullAndCreatedAtAfter(any());

        // Visitor daily cap + hourly rate limit
        when(requests.countByUserIdIsNullAndCreatedAtAfter(any())).thenReturn((long) SupportService.VISITORS_DAILY_MAX);
        assertThatThrownBy(() -> service.contact("1.2.3.4", new SupportDtos.VisitorRequest(
            "v@test.fr", SupportRequest.Kind.QUESTION, "Hi", "Msg", DocumentLanguage.EN, null)))
            .isInstanceOf(TooManyRequestsException.class);

        when(requests.countByUserIdIsNullAndCreatedAtAfter(any())).thenReturn(0L);
        for (int i = 0; i < SupportService.VISITOR_HOURLY_MAX; i++) {
            service.contact("9.9.9.9", new SupportDtos.VisitorRequest(
                "V@Test.fr", SupportRequest.Kind.QUESTION, "Hi", "Msg", null, ""));
        }
        assertThatThrownBy(() -> service.contact("9.9.9.9", new SupportDtos.VisitorRequest(
            "v@test.fr", SupportRequest.Kind.QUESTION, "Hi", "Msg", null, null)))
            .isInstanceOf(TooManyRequestsException.class);

        // mine() + received() filter + paged
        SupportRequest memberReq = new SupportRequest();
        memberReq.setId(10L);
        memberReq.setUserId(1L);
        memberReq.setKind(SupportRequest.Kind.PROBLEM);
        memberReq.setSubject("Invoice bug");
        memberReq.setDescription("PDF fails");
        memberReq.setAnswer("Legacy answer");
        memberReq.setAnsweredAt(NOW);
        SupportRequest visitorReq = new SupportRequest();
        visitorReq.setId(11L);
        visitorReq.setVisitorEmail("guest@test.fr");
        visitorReq.setKind(SupportRequest.Kind.QUESTION);
        visitorReq.setSubject("Pricing");
        visitorReq.setDescription("Question");

        SupportRequest noEmailReq = new SupportRequest();
        noEmailReq.setId(12L);
        noEmailReq.setUserId(888L);
        noEmailReq.setKind(SupportRequest.Kind.PROBLEM);
        noEmailReq.setSubject("Other");
        noEmailReq.setDescription("Desc");

        User u = new User();
        u.setId(1L);
        u.setEmail("member@test.fr");
        when(users.findAllById(anyList())).thenReturn(List.of(u));
        when(requests.findByUserIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(memberReq));
        when(requests.findForAdministrators(any())).thenReturn(List.of(memberReq, visitorReq, noEmailReq));
        when(requests.findPageForAdministrators(any())).thenReturn(new PageImpl<>(List.of(memberReq)));

        assertThat(service.mine(1L).getFirst().messages()).hasSize(1);
        assertThat(service.received(99L)).hasSize(3);
        assertThat(service.received(99L, SupportRequest.Kind.PROBLEM, "member@test")).hasSize(1);
        Page<SupportDtos.Received> page = service.received(99L, PageRequest.of(0, 10));
        assertThat(page.getContent()).hasSize(1);
    }

    @Test
    void attachAndFileCoverPngPdfMalwareUnsupportedSizeAndWindowGuards() throws Exception {
        SupportRequest req = new SupportRequest();
        req.setId(10L);
        req.setUserId(1L);
        req.setStatus(SupportRequest.Status.OPEN);
        req.setCreatedAt(LocalDateTime.ofInstant(NOW, java.time.ZoneId.systemDefault()));
        when(requests.findById(10L)).thenReturn(Optional.of(req));
        when(attachments.countByRequestId(10L)).thenReturn(0L);
        when(attachments.save(any())).thenAnswer(inv -> {
            SupportAttachment a = inv.getArgument(0);
            a.setId(50L);
            return a;
        });

        // Empty / oversized / unsupported rejected
        assertThatThrownBy(() -> service.attach(1L, 10L, "a.png", new byte[0])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.attach(1L, 10L, "a.txt", "hello".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(IllegalArgumentException.class);

        // PNG screenshot accepted
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        ImageIO.write(img, "png", pngOut);
        SupportDtos.Attachment pngAtt = service.attach(1L, 10L, "dir/shot.png", pngOut.toByteArray());
        assertThat(pngAtt.fileName()).isEqualTo("shot.jpg");

        // PDF scanned for malware -> clean accepted, infected rejected
        ByteArrayOutputStream pdfOut = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.save(pdfOut);
        }
        when(scanner.scan(any())).thenReturn(Optional.empty());
        SupportDtos.Attachment pdfAtt = service.attach(1L, 10L, "doc.pdf", pdfOut.toByteArray());
        assertThat(pdfAtt.fileName()).isEqualTo("doc.pdf");

        when(scanner.scan(any())).thenReturn(Optional.of("EICAR"));
        assertThatThrownBy(() -> service.attach(1L, 10L, "bad.pdf", pdfOut.toByteArray()))
            .isInstanceOf(IllegalArgumentException.class);

        // Per-request limit & expired attach window
        when(attachments.countByRequestId(10L)).thenReturn((long) SupportAttachment.PER_REQUEST);
        assertThatThrownBy(() -> service.attach(1L, 10L, "doc.pdf", pdfOut.toByteArray()))
            .isInstanceOf(InvalidStateException.class);
        req.setCreatedAt(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC).minusHours(2));
        assertThatThrownBy(() -> service.attach(1L, 10L, "doc.pdf", pdfOut.toByteArray()))
            .isInstanceOf(InvalidStateException.class);

        // file() access control: author allowed, admin allowed, stranger 404
        SupportAttachment stored = new SupportAttachment();
        stored.setId(50L);
        when(attachments.findByIdAndRequestId(50L, 10L)).thenReturn(Optional.of(stored));
        assertThat(service.file(1L, 10L, 50L)).isSameAs(stored);
        when(admin.isAdmin(2L)).thenReturn(false);
        assertThatThrownBy(() -> service.file(2L, 10L, 50L)).isInstanceOf(ResourceNotFoundException.class);
        when(admin.isAdmin(99L)).thenReturn(true);
        assertThat(service.file(99L, 10L, 50L)).isSameAs(stored);
    }

    @Test
    void replyResolveCloseReopenAndAnswerCoverLegacyMigrationAndEmails() throws Exception {
        SupportRequest req = new SupportRequest();
        req.setId(10L);
        req.setUserId(1L);
        req.setStatus(SupportRequest.Status.ANSWERED);
        req.setSubject("Help");
        req.setAnswer("First answer");
        req.setAnsweredAt(NOW.minusSeconds(60));
        when(requests.findById(10L)).thenReturn(Optional.of(req));

        // Member reply preserves legacy answer and reopens; blank legacy answer is skipped
        SupportDtos.Request replied = service.reply(1L, 10L, new SupportDtos.Reply("  Follow-up  "));
        assertThat(replied.status()).isEqualTo(SupportRequest.Status.OPEN);
        verify(messages, org.mockito.Mockito.times(2)).save(any(SupportMessage.class));

        req.setAnswer("   ");
        service.reply(1L, 10L, new SupportDtos.Reply("Second follow-up"));

        // Resolve -> CLOSED, reply on closed rejected, admin reopen & close
        assertThat(service.resolve(1L, 10L).status()).isEqualTo(SupportRequest.Status.CLOSED);
        assertThatThrownBy(() -> service.reply(1L, 10L, new SupportDtos.Reply("More")))
            .isInstanceOf(InvalidStateException.class);
        assertThat(service.reopen(99L, 10L).status()).isEqualTo(SupportRequest.Status.OPEN);
        assertThat(service.close(99L, 10L).status()).isEqualTo(SupportRequest.Status.CLOSED);

        // Admin answer to member (EN) with MailException handled gracefully
        User u = new User();
        u.setId(1L);
        u.setEmail("member@test.fr");
        u.setLanguagePreference("en-US");
        when(users.findById(1L)).thenReturn(Optional.of(u));
        when(mailer.configured()).thenReturn(true);
        Email mail = new Email("member@test.fr", "S", "<p>x</p>", "x", Map.of(), "k");
        when(composer.compose(eq("member@test.fr"), eq("Help"), eq(DocumentLanguage.EN), any())).thenReturn(mail);
        doThrow(new MailException("down")).when(mailer).send(mail);

        SupportDtos.Request ansMember = service.answer(99L, 10L, new SupportDtos.Answer("Resolved now", true));
        assertThat(ansMember.status()).isEqualTo(SupportRequest.Status.CLOSED);

        // Admin answer to visitor (FR)
        SupportRequest vis = new SupportRequest();
        vis.setId(11L);
        vis.setVisitorEmail("guest@test.fr");
        vis.setSubject("Info");
        when(requests.findById(11L)).thenReturn(Optional.of(vis));
        Email visMail = new Email("guest@test.fr", "S", "<p>x</p>", "x", Map.of(), "k2");
        when(composer.composeAnswer(eq("guest@test.fr"), eq("Info"), eq("Bonjour"), eq(DocumentLanguage.FR), any()))
            .thenReturn(visMail);
        SupportDtos.Request ansVis = service.answer(99L, 11L, new SupportDtos.Answer("Bonjour", false));
        assertThat(ansVis.status()).isEqualTo(SupportRequest.Status.ANSWERED);
        verify(mailer).send(visMail);
    }

    @Test
    void coversNullBytesLongFileNameClosedRequestUnconfiguredMailerAndInterruptedSend() throws Exception {
        SupportRequest req = new SupportRequest();
        req.setId(20L);
        req.setUserId(1L);
        req.setStatus(SupportRequest.Status.OPEN);
        req.setCreatedAt(LocalDateTime.ofInstant(NOW, java.time.ZoneId.systemDefault()));
        when(requests.findById(20L)).thenReturn(Optional.of(req));
        when(attachments.countByRequestId(20L)).thenReturn(0L);
        when(attachments.save(any())).thenAnswer(inv -> {
            SupportAttachment a = inv.getArgument(0);
            a.setId(60L);
            return a;
        });

        // Null bytes & oversized bytes rejected
        assertThatThrownBy(() -> service.attach(1L, 20L, "x.png", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.attach(1L, 20L, "big.png", new byte[SupportAttachment.MAX_BYTES + 1]))
            .isInstanceOf(IllegalArgumentException.class);

        // Long filename >200 chars and dotless/blank filename normalized
        BufferedImage img = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        ImageIO.write(img, "png", pngOut);
        SupportDtos.Attachment longNamed = service.attach(1L, 20L, "C:\\dir\\" + "a".repeat(220), pngOut.toByteArray());
        assertThat(longNamed.fileName().length()).isLessThanOrEqualTo(205);
        SupportDtos.Attachment blankNamed = service.attach(1L, 20L, "   ", pngOut.toByteArray());
        assertThat(blankNamed.fileName()).isEqualTo("file.jpg");

        // Closed request refuses attachment; missing attachment throws 404
        req.setStatus(SupportRequest.Status.CLOSED);
        assertThatThrownBy(() -> service.attach(1L, 20L, "a.png", pngOut.toByteArray()))
            .isInstanceOf(InvalidStateException.class);
        when(attachments.findByIdAndRequestId(999L, 20L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.file(1L, 20L, 999L)).isInstanceOf(ResourceNotFoundException.class);

        // Blank context becomes null; empty mine() skips batch queries
        when(requests.countByUserIdAndCreatedAtAfter(eq(1L), any())).thenReturn(0L);
        assertThat(service.create(1L, new SupportDtos.NewRequest(SupportRequest.Kind.QUESTION, "S", "D", "  ")).context()).isNull();
        when(requests.findByUserIdOrderByCreatedAtDesc(2L)).thenReturn(List.of());
        assertThat(service.mine(2L)).isEmpty();

        // Mailer not configured + InterruptedException re-interrupts + FR default language
        User frUser = new User();
        frUser.setId(1L);
        frUser.setEmail("fr@test.fr");
        frUser.setLanguagePreference("fr");
        when(users.findById(1L)).thenReturn(Optional.of(frUser));
        when(mailer.configured()).thenReturn(false);
        service.answer(99L, 20L, new SupportDtos.Answer("Quiet reply", false));
        verify(mailer, never()).send(any());

        when(mailer.configured()).thenReturn(true);
        Email frMail = new Email("fr@test.fr", "S", "<p>x</p>", "x", Map.of(), "k3");
        when(composer.compose(eq("fr@test.fr"), any(), eq(DocumentLanguage.FR), any())).thenReturn(frMail);
        doThrow(new InterruptedException("stop")).when(mailer).send(frMail);
        service.answer(99L, 20L, new SupportDtos.Answer("Second reply", true));
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void coversTransparentPngNonPdfDocNullFilenameMissingRequestsThreadStatesAndEmailGuards() throws Exception {
        SupportRequest req = new SupportRequest();
        req.setId(30L);
        req.setUserId(1L);
        req.setStatus(SupportRequest.Status.OPEN);
        req.setCreatedAt(null); // null createdAt is still open to attachments
        when(requests.findById(30L)).thenReturn(Optional.of(req));
        when(attachments.countByRequestId(30L)).thenReturn(0L);
        when(attachments.save(any())).thenAnswer(inv -> {
            SupportAttachment a = inv.getArgument(0);
            a.setId(70L);
            return a;
        });

        // ARGB PNG with transparent pixel -> stays image/png; null name -> "file.png"; dot-only ".png" -> "file.png"
        BufferedImage alphaImg = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        alphaImg.setRGB(0, 0, 0x00FF0000);
        ByteArrayOutputStream alphaPng = new ByteArrayOutputStream();
        ImageIO.write(alphaImg, "png", alphaPng);
        assertThat(service.attach(1L, 30L, null, alphaPng.toByteArray()).fileName()).isEqualTo("file.png");
        assertThat(service.attach(1L, 30L, ".png", alphaPng.toByteArray()).fileName()).isEqualTo("file.png");

        // Non-PDF recognized document (DOCX zip) rejected because extension != pdf
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(docx)) {
            zos.putNextEntry(new java.util.zip.ZipEntry("[Content_Types].xml"));
            zos.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new java.util.zip.ZipEntry("word/document.xml"));
            zos.write("<w:document/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        assertThatThrownBy(() -> service.attach(1L, 30L, "notes.docx", docx.toByteArray()))
            .isInstanceOf(IllegalArgumentException.class);

        // Missing/wrong-owner request errors across open/file/reply/resolve/close/reopen/answer
        when(requests.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.attach(1L, 404L, "a.png", alphaPng.toByteArray()))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.attach(2L, 30L, "a.png", alphaPng.toByteArray()))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.file(1L, 404L, 1L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.reply(1L, 404L, new SupportDtos.Reply("hi"))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.reply(2L, 30L, new SupportDtos.Reply("hi"))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.resolve(1L, 404L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.resolve(2L, 30L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.close(99L, 404L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.reopen(99L, 404L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.answer(99L, 404L, new SupportDtos.Answer("ok", false)))
            .isInstanceOf(ResourceNotFoundException.class);

        // received() query matching subject, description, null fields, and non-match
        SupportRequest rNull = new SupportRequest();
        rNull.setId(31L);
        rNull.setKind(SupportRequest.Kind.QUESTION);
        rNull.setSubject(null);
        rNull.setDescription(null);
        SupportRequest rDesc = new SupportRequest();
        rDesc.setId(32L);
        rDesc.setKind(SupportRequest.Kind.QUESTION);
        rDesc.setSubject("Other");
        rDesc.setDescription("Contains needle here");
        when(requests.findForAdministrators(any())).thenReturn(List.of(rNull, rDesc));
        assertThat(service.received(99L, null, "needle")).hasSize(1);
        assertThat(service.received(99L, SupportRequest.Kind.QUESTION, "other")).hasSize(1);
        assertThat(service.received(99L, null, "nomatch")).isEmpty();
    }

    @Test
    void coversThreadMigrationStatesAndEmailDeliveryGuards() throws Exception {
        SupportRequest req = new SupportRequest();
        req.setId(30L);
        req.setUserId(1L);
        req.setStatus(SupportRequest.Status.OPEN);
        when(requests.findById(30L)).thenReturn(Optional.of(req));

        // Reply & answer with existing thread messages, blank/null legacy answer, and null answeredAt
        SupportMessage existingMsg = new SupportMessage();
        existingMsg.setId(1L);
        existingMsg.setRequestId(30L);
        existingMsg.setAuthorRole(SupportMessage.Role.MEMBER);
        existingMsg.setBody("Hello");
        existingMsg.setSentAt(NOW);
        req.setAnswer("Legacy without date");
        req.setAnsweredAt(null);
        when(messages.findByRequestIdOrderBySentAtAscIdAsc(30L)).thenReturn(List.of());
        when(messages.findByRequestIdInOrderBySentAtAscIdAsc(anyList())).thenReturn(List.of(existingMsg));
        assertThat(service.reply(1L, 30L, new SupportDtos.Reply("More")).messages()).hasSize(1);

        // Non-empty thread skips legacy migration; blank answer skips legacy migration
        when(messages.findByRequestIdOrderBySentAtAscIdAsc(30L)).thenReturn(List.of(existingMsg));
        service.reply(1L, 30L, new SupportDtos.Reply("Again"));
        req.setAnswer("   ");
        service.reply(1L, 30L, new SupportDtos.Reply("Blank legacy"));
        req.setAnswer(null);
        service.reply(1L, 30L, new SupportDtos.Reply("Null legacy"));

        // Answer edge cases: legacy with null answeredAt, non-empty thread, null email, null lang, unconfigured visitor, neither author nor visitor
        req.setAnswer("Old");
        req.setAnsweredAt(null);
        when(messages.findByRequestIdOrderBySentAtAscIdAsc(30L)).thenReturn(List.of());
        User noEmailUser = new User();
        noEmailUser.setId(1L);
        noEmailUser.setEmail(null);
        when(users.findById(1L)).thenReturn(Optional.of(noEmailUser));
        when(mailer.configured()).thenReturn(true);
        service.answer(99L, 30L, new SupportDtos.Answer("Ans 1", false));

        User nullLangUser = new User();
        nullLangUser.setId(1L);
        nullLangUser.setEmail("u@test.fr");
        nullLangUser.setLanguagePreference(null);
        when(users.findById(1L)).thenReturn(Optional.of(nullLangUser));
        Email frMail = new Email("u@test.fr", "S", "<p>x</p>", "x", Map.of(), "k");
        when(composer.compose(eq("u@test.fr"), any(), eq(DocumentLanguage.FR), any())).thenReturn(frMail);
        when(messages.findByRequestIdOrderBySentAtAscIdAsc(30L)).thenReturn(List.of(existingMsg));
        service.answer(99L, 30L, new SupportDtos.Answer("Ans 2", false));
        verify(mailer).send(frMail);

        // Visitor with unconfigured mailer + anonymous request (null userId and null visitorEmail)
        SupportRequest orphan = new SupportRequest();
        orphan.setId(33L);
        orphan.setVisitorEmail(null);
        when(requests.findById(33L)).thenReturn(Optional.of(orphan));
        service.answer(99L, 33L, new SupportDtos.Answer("Orphan", false));

        SupportRequest vis = new SupportRequest();
        vis.setId(34L);
        vis.setVisitorEmail("v@test.fr");
        when(requests.findById(34L)).thenReturn(Optional.of(vis));
        when(mailer.configured()).thenReturn(false);
        service.answer(99L, 34L, new SupportDtos.Answer("Quiet visitor", false));

        // Service without messages repository + toDto(null thread, blank answer)
        service.setMessages(null);
        service.reply(1L, 30L, new SupportDtos.Reply("No repo"));
        service.answer(99L, 33L, new SupportDtos.Answer("No repo ans", false));
        SupportRequest blankAns = new SupportRequest();
        blankAns.setAnswer("   ");
        assertThat(SupportService.toDto(blankAns, List.of(), null).messages()).isEmpty();
    }
}
