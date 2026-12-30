package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.MissionPortalDtos.CraDecisionRequest;
import dev.swirlit.indezy.dto.MissionPortalDtos.CreateRequest;
import dev.swirlit.indezy.dto.MissionPortalDtos.CreatedLink;
import dev.swirlit.indezy.dto.MissionPortalDtos.LinkDto;
import dev.swirlit.indezy.dto.MissionPortalDtos.PatchRequest;
import dev.swirlit.indezy.dto.MissionPortalDtos.PortalCra;
import dev.swirlit.indezy.dto.MissionPortalDtos.PublicPortal;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.ComplianceDocument;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.MissionPortalLink;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.ComplianceDocumentType;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.MissionPortalLinkRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MissionPortalServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneId.of("Europe/Paris"));

    @Mock
    private MissionPortalLinkRepository links;
    @Mock
    private ProjectRepository projects;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private ActivityReportRepository reports;
    @Mock
    private InvoiceRepository invoices;
    @Mock
    private ComplianceDocumentRepository complianceDocs;
    @Mock
    private PurchaseOrderService purchaseOrders;
    @Mock
    private ActivityReportService activityReportService;
    @Mock
    private InvoiceService invoiceService;
    @Mock
    private UserRepository users;
    @Mock
    private ResendMailer mailer;

    private MissionPortalService service;
    private Freelance freelance;
    private Project project;
    private User user;

    @BeforeEach
    void setUp() {
        service = new MissionPortalService(links, projects, freelances, reports, invoices,
            complianceDocs, purchaseOrders, activityReportService, invoiceService, FIXED_CLOCK);
        service.setUsers(users);
        service.setMailer(mailer);
        service.setMailProperties(new MailProperties("re_test", "Indezy <noreply@swirlit.dev>", "https://indezy.swirlit.dev/", "https://api.resend.com"));

        freelance = new Freelance();
        freelance.setId(1L);
        freelance.setEmail("dev@indezy.test");
        freelance.setFirstName("Zaid");
        freelance.setLastName("Dev");
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setAccentColor("#112233");
        b.setSiret("12345678901234");
        freelance.setBilling(b);

        Client client = new Client();
        client.setId(2L);
        client.setCompanyName("Grand Compte");
        project = new Project();
        project.setId(10L);
        project.setFreelance(freelance);
        project.setClient(client);
        project.setRole("Architecte Java");
        project.setStartDate(LocalDate.of(2026, 1, 1));

        user = new User();
        user.setEmail("dev@indezy.test");

        lenient().when(projects.findById(10L)).thenReturn(Optional.of(project));
        lenient().when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        lenient().when(users.findByEmail("dev@indezy.test")).thenReturn(Optional.of(user));
        lenient().when(mailer.configured()).thenReturn(true);
        lenient().when(links.save(any())).thenAnswer(inv -> {
            MissionPortalLink l = inv.getArgument(0);
            if (l.getId() == null) {
                l.setId(100L);
            }
            return l;
        });
        lenient().when(links.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void createListExportPatchRotateRevokeAndLimitCap() throws Exception {
        when(links.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(10L, 1L)).thenReturn(List.of());
        CreateRequest req = new CreateRequest("Portail Client", "client@corp.fr",
            NOW.plusSeconds(3600), true, null, true, true, true, true);
        CreatedLink created = service.create(1L, 10L, req);
        assertThat(created.token()).isNotBlank();
        assertThat(created.link().showInvoices()).isTrue();
        assertThat(created.toString()).doesNotContain(created.token());
        verify(mailer).send(any(Email.class));

        // Middleman defaults showInvoices to false
        project.setMiddleman(new Client());
        CreatedLink esnLink = service.create(1L, 10L, new CreateRequest("Portail ESN", null,
            null, true, null, false, false, false, false));
        assertThat(esnLink.link().showInvoices()).isFalse();

        // Cap at MAX_ACTIVE_PER_PROJECT
        List<MissionPortalLink> tenActive = IntStream.range(0, MissionPortalService.MAX_ACTIVE_PER_PROJECT)
            .mapToObj(i -> new MissionPortalLink()).toList();
        when(links.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(10L, 1L)).thenReturn(tenActive);
        assertThatThrownBy(() -> service.create(1L, 10L, req)).isInstanceOf(InvalidStateException.class);
        assertThat(service.list(1L, 10L)).hasSize(10);
        when(links.findByFreelanceIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(tenActive);
        assertThat(service.export(1L)).hasSize(10);

        // Patch, rotate, revoke
        MissionPortalLink stored = new MissionPortalLink();
        stored.setId(100L);
        stored.setProjectId(10L);
        stored.setFreelanceId(1L);
        stored.setLabel("Old");
        when(links.findByIdAndProjectIdAndFreelanceId(100L, 10L, 1L)).thenReturn(Optional.of(stored));

        LinkDto patched = service.patch(1L, 10L, 100L, new PatchRequest(
            "New Label", "new@corp.fr", null, true, false, true, false, true, false, null));
        assertThat(patched.label()).isEqualTo("New Label");
        assertThat(patched.expiresAt()).isNull();
        assertThat(patched.showCras()).isFalse();

        CreatedLink rotated = service.rotate(1L, 10L, 100L);
        assertThat(rotated.token()).isNotBlank();
        assertThat(stored.getRevokedAt()).isNull();

        service.revoke(1L, 10L, 100L);
        assertThat(stored.getRevokedAt()).isEqualTo(NOW);
        // Reviving a revoked link via rotate respects MAX_ACTIVE_PER_PROJECT
        assertThatThrownBy(() -> service.rotate(1L, 10L, 100L)).isInstanceOf(InvalidStateException.class);
        // Second revoke is idempotent
        service.revoke(1L, 10L, 100L);
    }

    @Test
    void openDecideCraDownloadInvoiceAndComplianceDocCoverPublicAccessAndGuards() {
        String raw = "valid-portal-token";
        MissionPortalLink link = new MissionPortalLink();
        link.setId(55L);
        link.setProjectId(10L);
        link.setFreelanceId(1L);
        link.setTokenHash(Tokens.sha256Hex(raw));
        link.setLabel("Client Portal");
        link.setShowCras(true);
        link.setShowInvoices(true);
        link.setShowPurchaseOrders(true);
        link.setShowCompliancePack(true);
        link.setAllowTestimonial(true);
        when(links.findByTokenHash(Tokens.sha256Hex(raw))).thenReturn(Optional.of(link));

        ActivityReport draftCra = new ActivityReport();
        draftCra.setId(1L);
        draftCra.setProject(project);
        draftCra.setStatus(ActivityReportStatus.DRAFT);
        ActivityReport submittedCra = new ActivityReport();
        submittedCra.setId(2L);
        submittedCra.setProject(project);
        submittedCra.setReportYear(2026);
        submittedCra.setReportMonth(5);
        submittedCra.setStatus(ActivityReportStatus.SUBMITTED);
        when(reports.findByProjectIdOrderByReportYearDescReportMonthDesc(10L)).thenReturn(List.of(draftCra, submittedCra));

        Invoice issuedInv = new Invoice();
        issuedInv.setId(20L);
        issuedInv.setProjectId(10L);
        issuedInv.setNumber("F2026-001");
        issuedInv.setStatus(InvoiceStatus.ISSUED);
        issuedInv.setCurrency(InvoiceCurrency.EUR);
        InvoiceLine line = new InvoiceLine();
        line.setQuantity(new BigDecimal("10"));
        line.setUnitPrice(new BigDecimal("700"));
        line.setVatRate(new BigDecimal("20"));
        issuedInv.setLines(List.of(line));
        Invoice draftInv = new Invoice();
        draftInv.setId(21L);
        draftInv.setStatus(InvoiceStatus.DRAFT);
        Invoice creditNote = new Invoice();
        creditNote.setId(22L);
        creditNote.setProjectId(10L);
        creditNote.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        creditNote.setNumber("AV2026-001");
        creditNote.setStatus(InvoiceStatus.ISSUED);
        creditNote.setCurrency(InvoiceCurrency.EUR);
        InvoiceLine cnLine = new InvoiceLine();
        cnLine.setQuantity(new BigDecimal("2"));
        cnLine.setUnitPrice(new BigDecimal("500"));
        cnLine.setVatRate(new BigDecimal("20"));
        creditNote.setLines(List.of(cnLine));
        when(invoices.findByProjectId(10L)).thenReturn(List.of(issuedInv, draftInv, creditNote));

        PurchaseOrderDtos.Order po = new PurchaseOrderDtos.Order(
            30L, 10L, "PO-1", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
            new BigDecimal("100"), new BigDecimal("70000"), null, List.of(),
            new PurchaseOrderDtos.Usage(new BigDecimal("100"), new BigDecimal("70000"), LocalDate.of(2026, 12, 31),
                new BigDecimal("20"), new BigDecimal("14000"), new BigDecimal("20"), new BigDecimal("80"),
                PurchaseOrderDtos.Level.OK), 0L);
        when(purchaseOrders.list(1L, 10L)).thenReturn(List.of(po));

        ComplianceDocumentRepository.Summary liveDoc = mock(ComplianceDocumentRepository.Summary.class);
        when(liveDoc.getId()).thenReturn(40L);
        when(liveDoc.getType()).thenReturn(ComplianceDocumentType.URSSAF_VIGILANCE);
        when(liveDoc.getLabel()).thenReturn("URSSAF");
        when(liveDoc.getFileName()).thenReturn("urssaf.pdf");
        when(liveDoc.getExpiresOn()).thenReturn(LocalDate.of(2026, 12, 1));
        ComplianceDocumentRepository.Summary expiredDoc = mock(ComplianceDocumentRepository.Summary.class);
        when(expiredDoc.getExpiresOn()).thenReturn(LocalDate.of(2025, 1, 1));
        when(complianceDocs.findSummaries(1L)).thenReturn(List.of(liveDoc, expiredDoc));

        PublicPortal portal = service.open(raw);
        assertThat(portal.cras()).hasSize(1);
        assertThat(portal.invoices()).hasSize(2);
        assertThat(portal.invoices().getFirst().totalTtc()).isEqualByComparingTo("8400.00");
        assertThat(portal.invoices().get(1).totalTtc()).isEqualByComparingTo("-1200.00");
        assertThat(portal.purchaseOrders()).hasSize(1);
        assertThat(portal.complianceDocuments()).hasSize(1);
        verify(links).recordOpen(55L, NOW);

        // Draft CRA PDF must not be exposed via portal token
        when(reports.findById(1L)).thenReturn(Optional.of(draftCra));
        assertThatThrownBy(() -> service.craPdf(raw, 1L)).isInstanceOf(ResourceNotFoundException.class);

        // CRA PDF & decision
        when(reports.findById(2L)).thenReturn(Optional.of(submittedCra));
        when(reports.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(activityReportService.renderPdf(10L, YearMonth.of(2026, 5)))
            .thenReturn(new ActivityReportService.PdfFile("cra.pdf", new byte[]{1}));
        assertThat(service.craPdf(raw, 2L).fileName()).isEqualTo("cra.pdf");

        PortalCra decided = service.decideCra(raw, 2L, new CraDecisionRequest(true, "Marie", "Validé"));
        assertThat(decided.status()).isEqualTo(ActivityReportStatus.VALIDATED);
        assertThatThrownBy(() -> service.decideCra(raw, 2L, new CraDecisionRequest(false, "Marie", null)))
            .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void invoicePdfComplianceDocAndDisabledOrInactiveGuardsFailClosed() {
        String raw = "valid-portal-token";
        MissionPortalLink link = new MissionPortalLink();
        link.setId(55L);
        link.setProjectId(10L);
        link.setFreelanceId(1L);
        link.setTokenHash(Tokens.sha256Hex(raw));
        link.setLabel("Client Portal");
        link.setShowCras(true);
        link.setShowInvoices(true);
        link.setShowCompliancePack(true);
        when(links.findByTokenHash(Tokens.sha256Hex(raw))).thenReturn(Optional.of(link));

        Invoice issuedInv = new Invoice();
        issuedInv.setId(20L);
        issuedInv.setProjectId(10L);
        issuedInv.setNumber("F2026-001");
        issuedInv.setStatus(InvoiceStatus.ISSUED);
        when(invoices.findByIdAndFreelanceId(20L, 1L)).thenReturn(Optional.of(issuedInv));
        when(invoiceService.renderPdf(1L, 20L))
            .thenReturn(new ActivityReportService.PdfFile("inv.pdf", new byte[]{2}));
        assertThat(service.invoicePdf(raw, 20L).fileName()).isEqualTo("inv.pdf");

        ComplianceDocument storedDoc = new ComplianceDocument();
        storedDoc.setId(40L);
        storedDoc.setFileName("urssaf.pdf");
        storedDoc.setContentType("application/pdf");
        storedDoc.setContent(new byte[]{3, 4});
        storedDoc.setExpiresOn(LocalDate.of(2026, 12, 1));
        when(complianceDocs.findByIdAndFreelanceId(40L, 1L)).thenReturn(Optional.of(storedDoc));
        assertThat(service.complianceDoc(raw, 40L).fileName()).isEqualTo("urssaf.pdf");

        // Disabled flags & inactive owner / blank token fail closed
        link.setShowCras(false);
        link.setShowInvoices(false);
        link.setShowCompliancePack(false);
        assertThatThrownBy(() -> service.craPdf(raw, 2L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.decideCra(raw, 2L, new CraDecisionRequest(true, "A", null)))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.invoicePdf(raw, 20L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.complianceDoc(raw, 40L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.open("  ")).isInstanceOf(ResourceNotFoundException.class);

        user.setDisabledAt(java.time.LocalDateTime.of(2026, 6, 1, 0, 0));
        assertThatThrownBy(() -> service.open(raw)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void sendPortalEmailEscapesHtmlAndHandlesMailerFailuresAndFallbacks() throws Exception {
        when(links.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(10L, 1L)).thenReturn(List.of());
        project.setRole("Lead <Java> & Cloud");
        CreateRequest req = new CreateRequest("Portail", "client@corp.fr",
            null, true, true, true, true, true, true);
        service.create(1L, 10L, req);

        ArgumentCaptor<Email> emailCaptor = ArgumentCaptor.forClass(Email.class);
        verify(mailer).send(emailCaptor.capture());
        assertThat(emailCaptor.getValue().html()).contains("Lead &lt;Java&gt; &amp; Cloud");
        assertThat(emailCaptor.getValue().html()).doesNotContain("<Java>");

        // Mailer runtime failure and interrupted failure do not abort link creation
        org.mockito.Mockito.doThrow(new RuntimeException("smtp down")).when(mailer).send(any(Email.class));
        assertThat(service.create(1L, 10L, req).token()).isNotBlank();

        org.mockito.Mockito.doThrow(new InterruptedException("stop")).when(mailer).send(any(Email.class));
        assertThat(service.create(1L, 10L, req).token()).isNotBlank();
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void patchExpiryAndFallbacksCoverNullBillingNullUsageExpiredLinkAndMinimalOpen() {
        MissionPortalLink stored = new MissionPortalLink();
        stored.setId(200L);
        stored.setProjectId(10L);
        stored.setFreelanceId(1L);
        stored.setLabel("Portal");
        when(links.findByIdAndProjectIdAndFreelanceId(200L, 10L, 1L)).thenReturn(Optional.of(stored));

        Instant later = NOW.plusSeconds(7200);
        LinkDto updated = service.patch(1L, 10L, 200L, new PatchRequest(
            "   ", "  ", later, false, null, null, null, null, null, null));
        assertThat(updated.label()).isEqualTo("Portal");
        assertThat(updated.recipientEmail()).isNull();
        assertThat(updated.expiresAt()).isEqualTo(later);

        // Expired link rejected
        String raw = "exp-token";
        stored.setTokenHash(Tokens.sha256Hex(raw));
        stored.setExpiresAt(NOW.minusSeconds(60));
        when(links.findByTokenHash(Tokens.sha256Hex(raw))).thenReturn(Optional.of(stored));
        assertThatThrownBy(() -> service.open(raw)).isInstanceOf(ResourceNotFoundException.class);

        // Valid link with all flags disabled, null billing, null client, null users repo
        stored.setExpiresAt(later);
        stored.setShowCras(false);
        stored.setShowInvoices(false);
        stored.setShowCompliancePack(false);
        stored.setShowPurchaseOrders(false);
        freelance.setBilling(null);
        project.setClient(null);
        service.setUsers(null);
        PublicPortal minimal = service.open(raw);
        assertThat(minimal.seller().name()).isEqualTo("Zaid Dev");
        assertThat(minimal.clientName()).isNull();
        assertThat(minimal.cras()).isEmpty();
        assertThat(minimal.invoices()).isEmpty();
        assertThat(minimal.purchaseOrders()).isEmpty();
        assertThat(minimal.complianceDocuments()).isEmpty();

        // Enabled flags with null usage PO and null line values on invoice
        stored.setShowInvoices(true);
        stored.setShowPurchaseOrders(true);
        Invoice invNulls = new Invoice();
        invNulls.setId(99L);
        invNulls.setProjectId(10L);
        invNulls.setNumber("F2026-099");
        invNulls.setStatus(InvoiceStatus.PAID);
        invNulls.setCurrency(InvoiceCurrency.EUR);
        InvoiceLine nullLine = new InvoiceLine();
        invNulls.setLines(List.of(nullLine));
        when(invoices.findByProjectId(10L)).thenReturn(List.of(invNulls));
        PurchaseOrderDtos.Order poNoUsage = new PurchaseOrderDtos.Order(
            31L, 10L, "PO-2", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
            new BigDecimal("50"), new BigDecimal("35000"), null, List.of(), null, 0L);
        when(purchaseOrders.list(1L, 10L)).thenReturn(List.of(poNoUsage));
        PublicPortal withFallbacks = service.open(raw);
        assertThat(withFallbacks.invoices().getFirst().totalTtc()).isEqualByComparingTo("0.00");
        assertThat(withFallbacks.purchaseOrders().getFirst().level()).isEqualTo(PurchaseOrderDtos.Level.OK);

        // Wrong freelance on project -> ResourceNotFoundException
        assertThatThrownBy(() -> service.list(999L, 10L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversNullPublicUrlUnconfiguredMailerRejectCraReviveRotateAndNoExpiryDocs() throws Exception {
        // Null publicUrl falls back cleanly; unconfigured mailer skips sending
        service.setMailProperties(new MailProperties("re_test", "Indezy <noreply@swirlit.dev>", null, "https://api.resend.com"));
        when(links.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(10L, 1L)).thenReturn(List.of());
        CreateRequest req = new CreateRequest("Portal", "c@corp.fr", null, true, true, true, true, true, true);
        service.create(1L, 10L, req);
        verify(mailer).send(any(Email.class));

        when(mailer.configured()).thenReturn(false);
        service.create(1L, 10L, req);
        verify(mailer, org.mockito.Mockito.times(1)).send(any(Email.class));

        // Rotate revives a revoked link when below MAX_ACTIVE_PER_PROJECT
        MissionPortalLink revoked = new MissionPortalLink();
        revoked.setId(300L);
        revoked.setProjectId(10L);
        revoked.setFreelanceId(1L);
        revoked.setRevokedAt(NOW.minusSeconds(60));
        when(links.findByIdAndProjectIdAndFreelanceId(300L, 10L, 1L)).thenReturn(Optional.of(revoked));
        assertThat(service.rotate(1L, 10L, 300L).link().active()).isTrue();

        // Reject CRA, null invoice lines, no-expiry compliance doc, blank legalName fallback
        String raw = "tok-reject";
        revoked.setTokenHash(Tokens.sha256Hex(raw));
        revoked.setShowCras(true);
        revoked.setShowInvoices(true);
        revoked.setShowCompliancePack(true);
        when(links.findByTokenHash(Tokens.sha256Hex(raw))).thenReturn(Optional.of(revoked));

        ActivityReport sub = new ActivityReport();
        sub.setId(77L);
        sub.setProject(project);
        sub.setReportYear(2026);
        sub.setReportMonth(6);
        sub.setStatus(ActivityReportStatus.SUBMITTED);
        when(reports.findById(77L)).thenReturn(Optional.of(sub));
        when(reports.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        assertThat(service.decideCra(raw, 77L, new CraDecisionRequest(false, "Bob", "Missing day")).status())
            .isEqualTo(ActivityReportStatus.REJECTED);

        freelance.getBilling().setLegalName("   ");
        Invoice nullLines = new Invoice();
        nullLines.setId(88L);
        nullLines.setProjectId(10L);
        nullLines.setNumber("F2026-088");
        nullLines.setStatus(InvoiceStatus.ISSUED);
        nullLines.setCurrency(InvoiceCurrency.EUR);
        nullLines.setLines(null);
        Invoice noNumber = new Invoice();
        noNumber.setId(89L);
        noNumber.setProjectId(10L);
        noNumber.setStatus(InvoiceStatus.ISSUED);
        when(invoices.findByProjectId(10L)).thenReturn(List.of(nullLines, noNumber));
        when(reports.findByProjectIdOrderByReportYearDescReportMonthDesc(10L)).thenReturn(List.of());
        ComplianceDocumentRepository.Summary permanentDoc = mock(ComplianceDocumentRepository.Summary.class);
        when(permanentDoc.getId()).thenReturn(90L);
        when(permanentDoc.getType()).thenReturn(ComplianceDocumentType.BANK_DETAILS);
        when(permanentDoc.getExpiresOn()).thenReturn(null);
        when(complianceDocs.findSummaries(1L)).thenReturn(List.of(permanentDoc));

        PublicPortal opened = service.open(raw);
        assertThat(opened.seller().name()).isEqualTo("Zaid Dev");
        assertThat(opened.invoices()).singleElement().satisfies(i -> assertThat(i.totalTtc()).isEqualByComparingTo("0.00"));
        assertThat(opened.complianceDocuments()).hasSize(1);

        // Expired compliance doc & draft invoice rejected
        ComplianceDocument expired = new ComplianceDocument();
        expired.setExpiresOn(LocalDate.of(2025, 1, 1));
        when(complianceDocs.findByIdAndFreelanceId(91L, 1L)).thenReturn(Optional.of(expired));
        assertThatThrownBy(() -> service.complianceDoc(raw, 91L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversPermanentDocDraftAndForeignResourcesMissingLinksAndUrlMailerFallbacks() {
        String raw = "tok-edges";
        MissionPortalLink link = new MissionPortalLink();
        link.setId(301L);
        link.setProjectId(10L);
        link.setFreelanceId(1L);
        link.setTokenHash(Tokens.sha256Hex(raw));
        link.setShowCras(true);
        link.setShowInvoices(true);
        link.setShowCompliancePack(true);
        when(links.findByTokenHash(Tokens.sha256Hex(raw))).thenReturn(Optional.of(link));

        ComplianceDocument permanent = new ComplianceDocument();
        permanent.setId(92L);
        permanent.setFileName("rib.pdf");
        permanent.setContentType("application/pdf");
        permanent.setContent(new byte[] {1});
        permanent.setExpiresOn(null);
        when(complianceDocs.findByIdAndFreelanceId(92L, 1L)).thenReturn(Optional.of(permanent));
        assertThat(service.complianceDoc(raw, 92L).fileName()).isEqualTo("rib.pdf");

        Invoice draftInv = new Invoice();
        draftInv.setId(93L);
        draftInv.setProjectId(10L);
        draftInv.setStatus(InvoiceStatus.DRAFT);
        when(invoices.findByIdAndFreelanceId(93L, 1L)).thenReturn(Optional.of(draftInv));
        assertThatThrownBy(() -> service.invoicePdf(raw, 93L)).isInstanceOf(ResourceNotFoundException.class);

        Invoice otherProjInv = new Invoice();
        otherProjInv.setId(94L);
        otherProjInv.setProjectId(999L);
        otherProjInv.setStatus(InvoiceStatus.ISSUED);
        when(invoices.findByIdAndFreelanceId(94L, 1L)).thenReturn(Optional.of(otherProjInv));
        assertThatThrownBy(() -> service.invoicePdf(raw, 94L)).isInstanceOf(ResourceNotFoundException.class);

        ActivityReport otherProjCra = new ActivityReport();
        otherProjCra.setId(78L);
        otherProjCra.setProject(null);
        otherProjCra.setStatus(ActivityReportStatus.SUBMITTED);
        when(reports.findById(78L)).thenReturn(Optional.of(otherProjCra));
        assertThatThrownBy(() -> service.craPdf(raw, 78L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.decideCra(raw, 78L, new CraDecisionRequest(true, "A", null)))
            .isInstanceOf(ResourceNotFoundException.class);

        assertThatThrownBy(() -> service.open(null)).isInstanceOf(ResourceNotFoundException.class);
        when(links.findByIdAndProjectIdAndFreelanceId(999L, 10L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.patch(1L, 10L, 999L, new PatchRequest(null, null, null, null, null, null, null, null, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.rotate(1L, 10L, 999L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.revoke(1L, 10L, 999L)).isInstanceOf(ResourceNotFoundException.class);

        when(links.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(10L, 1L)).thenReturn(List.of());
        CreateRequest req = new CreateRequest("Portal", "c@corp.fr", null, true, true, true, true, true, true);
        when(mailer.configured()).thenReturn(true);
        project.setRole(null);
        service.setMailProperties(new MailProperties("re_test", "Indezy <noreply@swirlit.dev>", "   ", "https://api.resend.com"));
        service.create(1L, 10L, req);
        service.setMailProperties(new MailProperties("re_test", "Indezy <noreply@swirlit.dev>", "https://indezy.swirlit.dev", "https://api.resend.com"));
        service.create(1L, 10L, req);
        service.setMailProperties(null);
        service.setMailer(null);
        assertThat(service.create(1L, 10L, req).token()).isNotBlank();

        service.setUsers(null);
        when(freelances.findById(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.open(raw)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversHiddenSectionsNullUsageNullInvoiceLineFieldsMailerErrorsAndOwnershipGuards() throws Exception {
        String raw = "tok-extra";
        MissionPortalLink link = new MissionPortalLink();
        link.setId(401L);
        link.setProjectId(10L);
        link.setFreelanceId(1L);
        link.setTokenHash(Tokens.sha256Hex(raw));
        link.setShowCras(false);
        link.setShowInvoices(false);
        link.setShowPurchaseOrders(false);
        link.setShowCompliancePack(false);
        when(links.findByTokenHash(Tokens.sha256Hex(raw))).thenReturn(Optional.of(link));

        // open() with all sections disabled, null client, null billing, blank lastName
        project.setClient(null);
        freelance.setBilling(null);
        freelance.setFirstName("Zaid");
        freelance.setLastName("   ");
        PublicPortal hidden = service.open(raw);
        assertThat(hidden.clientName()).isNull();
        assertThat(hidden.seller().name()).isEqualTo("Zaid");
        assertThat(hidden.seller().siret()).isNull();
        assertThat(hidden.cras()).isEmpty();
        assertThat(hidden.invoices()).isEmpty();
        assertThat(hidden.purchaseOrders()).isEmpty();
        assertThat(hidden.complianceDocuments()).isEmpty();

        // open() with null-usage PO, partial-usage PO, and invoice line with null quantity/unitPrice/vatRate
        link.setShowPurchaseOrders(true);
        link.setShowInvoices(true);
        PurchaseOrderDtos.Order poNoUsage = new PurchaseOrderDtos.Order(
            1L, 10L, "PO-A", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
            BigDecimal.TEN, BigDecimal.valueOf(5000), null, List.of(), null, 0L);
        PurchaseOrderDtos.Order poNullPeriodEnd = new PurchaseOrderDtos.Order(
            2L, 10L, "PO-B", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
            BigDecimal.TEN, BigDecimal.valueOf(5000), null, List.of(),
            new PurchaseOrderDtos.Usage(BigDecimal.TEN, BigDecimal.valueOf(5000), null,
                BigDecimal.ONE, BigDecimal.valueOf(500), null, null, PurchaseOrderDtos.Level.OK), 0L);
        when(purchaseOrders.list(1L, 10L)).thenReturn(List.of(poNoUsage, poNullPeriodEnd));
        Invoice nullFieldInv = new Invoice();
        nullFieldInv.setId(50L);
        nullFieldInv.setProjectId(10L);
        nullFieldInv.setNumber("F2026-050");
        nullFieldInv.setStatus(InvoiceStatus.ISSUED);
        nullFieldInv.setCurrency(InvoiceCurrency.EUR);
        InvoiceLine sparse = new InvoiceLine();
        sparse.setQuantity(null);
        sparse.setUnitPrice(null);
        sparse.setVatRate(null);
        nullFieldInv.setLines(List.of(sparse));
        when(invoices.findByProjectId(10L)).thenReturn(List.of(nullFieldInv));
        PublicPortal withPo = service.open(raw);
        assertThat(withPo.purchaseOrders()).hasSize(2);
        assertThat(withPo.invoices().getFirst().totalTtc()).isEqualByComparingTo("0.00");

        // patch with blank label & expiresAt (clearExpiry=false); sendPortalEmail catches RuntimeException & InterruptedException & unconfigured
        when(links.findByIdAndProjectIdAndFreelanceId(401L, 10L, 1L)).thenReturn(Optional.of(link));
        LinkDto patched = service.patch(1L, 10L, 401L, new PatchRequest("   ", null, NOW.plusSeconds(60), false, null, null, null, null, null, null));
        assertThat(patched.expiresAt()).isEqualTo(NOW.plusSeconds(60));

        when(links.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(10L, 1L)).thenReturn(List.of());
        CreateRequest emailReq = new CreateRequest("Portal", "c@corp.fr", null, false, true, false, false, false, true);
        when(mailer.configured()).thenReturn(false);
        service.create(1L, 10L, emailReq);
        when(mailer.configured()).thenReturn(true);
        when(mailer.send(any())).thenThrow(new RuntimeException("smtp down"));
        service.create(1L, 10L, emailReq);
        org.mockito.Mockito.doThrow(new InterruptedException("stop")).when(mailer).send(any());
        service.create(1L, 10L, emailReq);
        assertThat(Thread.interrupted()).isTrue();

        // CRA belonging to another project rejected; project with null freelance rejected on open & create
        link.setShowCras(true);
        Project otherProject = new Project();
        otherProject.setId(999L);
        ActivityReport wrongProjCra = new ActivityReport();
        wrongProjCra.setId(79L);
        wrongProjCra.setProject(otherProject);
        wrongProjCra.setStatus(ActivityReportStatus.SUBMITTED);
        when(reports.findById(79L)).thenReturn(Optional.of(wrongProjCra));
        assertThatThrownBy(() -> service.craPdf(raw, 79L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.decideCra(raw, 79L, new CraDecisionRequest(true, "A", null)))
            .isInstanceOf(ResourceNotFoundException.class);

        project.setFreelance(null);
        assertThatThrownBy(() -> service.open(raw)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.list(1L, 10L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversNoRecipientEmailPatchNullLabelDraftCraDecideWrongOwnerOpenAndNullLegalName() {
        // create with sendEmail=true and null recipientEmail does not invoke mailer
        when(links.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(10L, 1L)).thenReturn(List.of());
        CreateRequest noEmail = new CreateRequest("Portal", null, null, true, true, true, true, true, true);
        assertThat(service.create(1L, 10L, noEmail).token()).isNotBlank();

        // patch with null label and clearExpiry=false, expiresAt=null leaves existing fields intact
        MissionPortalLink link = new MissionPortalLink();
        link.setId(500L);
        link.setProjectId(10L);
        link.setFreelanceId(1L);
        link.setLabel("Kept");
        link.setShowCras(true);
        String raw = "tok-500";
        link.setTokenHash(Tokens.sha256Hex(raw));
        when(links.findByIdAndProjectIdAndFreelanceId(500L, 10L, 1L)).thenReturn(Optional.of(link));
        LinkDto unchanged = service.patch(1L, 10L, 500L,
            new PatchRequest(null, null, null, false, null, null, null, null, null, null));
        assertThat(unchanged.label()).isEqualTo("Kept");

        // decideCra rejects DRAFT report
        when(links.findByTokenHash(Tokens.sha256Hex(raw))).thenReturn(Optional.of(link));
        ActivityReport draft = new ActivityReport();
        draft.setId(501L);
        draft.setProject(project);
        draft.setStatus(ActivityReportStatus.DRAFT);
        when(reports.findById(501L)).thenReturn(Optional.of(draft));
        assertThatThrownBy(() -> service.decideCra(raw, 501L, new CraDecisionRequest(true, "Ann", null)))
            .isInstanceOf(ResourceNotFoundException.class);

        // open() with null billing.legalName and null firstName falls back to lastName; wrong freelance owner throws 404
        freelance.getBilling().setLegalName(null);
        freelance.setFirstName(null);
        freelance.setLastName("Solo");
        when(reports.findByProjectIdOrderByReportYearDescReportMonthDesc(10L)).thenReturn(List.of());
        assertThat(service.open(raw).seller().name()).isEqualTo("Solo");

        Freelance other = new Freelance();
        other.setId(999L);
        project.setFreelance(other);
        assertThatThrownBy(() -> service.open(raw)).isInstanceOf(ResourceNotFoundException.class);
    }
}
