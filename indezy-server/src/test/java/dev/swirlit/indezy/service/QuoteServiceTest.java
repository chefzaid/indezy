package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.QuoteDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.DocumentTermsFile;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.QuoteStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.pdf.QuotePdfRenderer;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.DocumentTermsFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.QuoteCounterRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuoteServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    @Mock
    private QuoteRepository quotes;
    @Mock
    private QuoteCounterRepository counters;
    @Mock
    private ClientRepository clients;
    @Mock
    private ProjectRepository projects;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private InvoiceService invoiceService;
    @Mock
    private InvoiceRepository invoiceRepository;
    @Mock
    private QuotePdfRenderer pdf;
    @Mock
    private WebhookPublisher webhooks;
    @Mock
    private DocumentTemplateService templates;
    @Mock
    private DocumentTermsFileRepository termsFiles;

    private QuoteService service;
    private Freelance freelance;
    private Client client;

    @BeforeEach
    void setUp() {
        service = new QuoteService(quotes, counters, clients, projects, freelances, invoiceService, invoiceRepository, pdf,
            Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC));
        service.setWebhooks(webhooks);
        service.setTemplates(templates);
        service.setTermsFiles(termsFiles);

        freelance = new Freelance();
        freelance.setId(1L);
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setIban("FR7630006000011234567890189");
        b.setBic("AGRIFRPP");
        b.setVatExempt(true);
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);
        freelance.setBilling(b);

        client = new Client();
        client.setId(2L);
        client.setCompanyName("Acme");
        client.setAddress("Paris");
        client.setFreelance(freelance);

        lenient().when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        lenient().when(clients.findById(2L)).thenReturn(Optional.of(client));
        lenient().when(quotes.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(invoiceRepository.findByQuoteId(any())).thenReturn(List.of());
    }

    private Quote draftQuote(long id) {
        Quote q = new Quote();
        q.setId(id);
        q.setFreelanceId(1L);
        q.setClientId(2L);
        q.setStatus(QuoteStatus.DRAFT);
        q.setLanguage(DocumentLanguage.EN);
        q.setValidityDays(30);
        q.setLines(List.of(new InvoiceLine("Audit", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO)));
        return q;
    }

    @Test
    void sendValidatesSellerClientDatesVatAndTotalThenPublishesWebhook() {
        Quote q = draftQuote(10L);
        when(quotes.findByIdAndFreelanceId(10L, 1L)).thenReturn(Optional.of(q));

        // Blank client address rejected
        client.setAddress("  ");
        assertThatThrownBy(() -> service.send(1L, 10L, null)).isInstanceOf(InvalidStateException.class);
        client.setAddress("Paris");

        // Future issue date rejected
        assertThatThrownBy(() -> service.send(1L, 10L, new QuoteDtos.Send(TODAY.plusDays(1))))
            .isInstanceOf(IllegalArgumentException.class);

        // VAT-exempt seller with VAT line rejected
        q.setLines(List.of(new InvoiceLine("Audit", BigDecimal.ONE, new BigDecimal("1000"), new BigDecimal("20"))));
        assertThatThrownBy(() -> service.send(1L, 10L, null)).isInstanceOf(InvalidStateException.class);

        // Negative total rejected
        q.setLines(List.of(new InvoiceLine("Discount", new BigDecimal("-1"), new BigDecimal("100"), BigDecimal.ZERO)));
        assertThatThrownBy(() -> service.send(1L, 10L, null)).isInstanceOf(InvalidStateException.class);

        // Valid send creates counter and publishes QUOTE_SENT
        q.setLines(List.of(new InvoiceLine("Audit", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO)));
        when(counters.findByFreelanceIdAndYear(1L, 2026)).thenReturn(Optional.empty());
        when(counters.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        QuoteDtos.Quote sent = service.send(1L, 10L, new QuoteDtos.Send(TODAY));
        assertThat(sent.number()).isEqualTo("D2026-0001");
        assertThat(sent.status()).isEqualTo(QuoteStatus.SENT);
        verify(webhooks).publish(eq(1L), eq(WebhookEvent.QUOTE_SENT), any());
    }

    @Test
    void extendDecideDepositAndInvoiceEnforceLifecycleGuards() {
        Quote q = draftQuote(11L);
        when(quotes.findByIdAndFreelanceId(11L, 1L)).thenReturn(Optional.of(q));
        when(quotes.findByIdAndFreelanceIdForUpdate(11L, 1L)).thenReturn(Optional.of(q));
        when(quotes.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        // Draft cannot be extended, decided, or invoiced
        assertThatThrownBy(() -> service.extend(1L, 11L, 15)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.decide(1L, 11L, new QuoteDtos.Decision(true))).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.invoice(1L, 11L)).isInstanceOf(InvalidStateException.class);

        // Sent quote validates extend bounds and extends cleanly
        q.setStatus(QuoteStatus.SENT);
        q.setValidityDays(0);
        assertThatThrownBy(() -> service.extend(1L, 11L, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.extend(1L, 11L, 400)).isInstanceOf(IllegalArgumentException.class);
        QuoteDtos.Quote extended = service.extend(1L, 11L, null);
        assertThat(extended.validityDays()).isEqualTo(30);
        assertThat(extended.validUntil()).isEqualTo(TODAY.plusDays(30));

        // Decide declined vs accepted publishes matching webhook
        service.decide(1L, 11L, new QuoteDtos.Decision(false));
        verify(webhooks).publish(eq(1L), eq(WebhookEvent.QUOTE_DECLINED), any());
        q.setStatus(QuoteStatus.SENT);
        service.decide(1L, 11L, new QuoteDtos.Decision(true));
        verify(webhooks).publish(eq(1L), eq(WebhookEvent.QUOTE_ACCEPTED), any());

        // Deposit guards: no depositPercent, already invoiced deposit, already final invoiced
        assertThatThrownBy(() -> service.deposit(1L, 11L)).isInstanceOf(InvalidStateException.class);
        q.setDepositPercent(30);
        Invoice existingDep = new Invoice();
        existingDep.setId(50L);
        existingDep.setKind(InvoiceKind.DEPOSIT);
        existingDep.setStatus(InvoiceStatus.ISSUED);
        when(invoiceRepository.findByQuoteId(11L)).thenReturn(List.of(existingDep));
        assertThatThrownBy(() -> service.deposit(1L, 11L)).isInstanceOf(InvalidStateException.class);

        Invoice existingFinal = new Invoice();
        existingFinal.setId(51L);
        existingFinal.setKind(InvoiceKind.INVOICE);
        existingFinal.setStatus(InvoiceStatus.DRAFT);
        when(invoiceRepository.findByQuoteId(11L)).thenReturn(List.of(existingFinal));
        assertThatThrownBy(() -> service.invoice(1L, 11L)).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void renderPdfDocxPreviewTemplateAndListComputeExpiredAndFullyDeposited() {
        Quote q = draftQuote(12L);
        q.setStatus(QuoteStatus.SENT);
        q.setNumber("D2026-0012");
        q.setValidUntil(TODAY.minusDays(1));
        q.setDepositPercent(100);
        q.setTermsFileId(77L);
        when(quotes.findByIdAndFreelanceId(12L, 1L)).thenReturn(Optional.of(q));
        DocumentTermsFile termsFile = new DocumentTermsFile();
        termsFile.setContent(new byte[] {3, 4});
        when(termsFiles.findByIdAndFreelanceId(77L, 1L)).thenReturn(Optional.of(termsFile));
        when(pdf.render(any(), any(), any(), any(), any(), any())).thenReturn(new byte[] {1, 2});
        when(pdf.renderDocx(any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(new byte[] {5, 6});
        when(templates.content(1L, DocumentTemplateKind.QUOTE))
            .thenReturn(Optional.empty(), Optional.empty(), Optional.of(new byte[] {9}));

        assertThat(service.renderPdf(1L, 12L).fileName()).isEqualTo("quote-D2026-0012.pdf");
        assertThat(service.renderDocx(1L, 12L).fileName()).isEqualTo("quote-D2026-0012.docx");

        // previewTemplate: missing template -> 404, sample fallback when no quotes exist
        assertThatThrownBy(() -> service.previewTemplate(1L)).isInstanceOf(ResourceNotFoundException.class);
        when(quotes.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(Optional.empty());
        assertThat(service.previewTemplate(1L).fileName()).isEqualTo("apercu-modele-devis.docx");

        // list() marks expired SENT quote and fullyDeposited when deposit invoice exists with 100% depositPercent
        Invoice dep = new Invoice();
        dep.setId(80L);
        dep.setQuoteId(12L);
        dep.setKind(InvoiceKind.DEPOSIT);
        dep.setStatus(InvoiceStatus.ISSUED);
        dep.setLines(List.of(new InvoiceLine("Dep", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO)));
        when(invoiceRepository.findByFreelanceIdAndQuoteIdIsNotNull(1L)).thenReturn(List.of(dep));
        when(quotes.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(q));
        when(clients.findAllById(any())).thenReturn(List.of(client));

        QuoteDtos.Quote listed = service.list(1L).getFirst();
        assertThat(listed.expired()).isTrue();
        assertThat(listed.fullyDeposited()).isTrue();
    }

    @Test
    void createUpdateDeleteDraftRenderPreviewAndEdgeGuardsCoverAllRemainingBranches() {
        // create with default notes (draft.notes == null), project lookup, and null defaults
        freelance.getBilling().setQuoteNotes("Default quote notes");
        dev.swirlit.indezy.model.Project proj = new dev.swirlit.indezy.model.Project();
        proj.setId(50L);
        proj.setRole("Lead Java");
        proj.setFreelance(freelance);
        when(projects.findById(50L)).thenReturn(Optional.of(proj));
        when(quotes.save(any())).thenAnswer(inv -> {
            Quote saved = inv.getArgument(0);
            saved.setId(100L);
            return saved;
        });
        List<dev.swirlit.indezy.dto.InvoiceDtos.Line> lines = List.of(
            new dev.swirlit.indezy.dto.InvoiceDtos.Line("Work", BigDecimal.ONE, new BigDecimal("500"), BigDecimal.ZERO));

        QuoteDtos.Quote created = service.create(1L, new QuoteDtos.Draft(2L, 50L, null, null, null, null, lines, null, null));
        assertThat(created.notes()).isEqualTo("Default quote notes");
        assertThat(created.projectRole()).isEqualTo("Lead Java");

        // create with blank notes clears notes; missing client or wrong-freelance project -> 404
        QuoteDtos.Quote blankNotes = service.create(1L, new QuoteDtos.Draft(2L, null, DocumentLanguage.FR, 15, 30, "   ", lines, null, null));
        assertThat(blankNotes.notes()).isNull();
        when(clients.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(1L, new QuoteDtos.Draft(999L, null, null, null, null, null, lines, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);
        when(projects.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(1L, new QuoteDtos.Draft(2L, 999L, null, null, null, null, lines, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);

        // update: version mismatch throws ObjectOptimisticLockingFailureException; matching version succeeds; sent quote throws
        Quote draft = draftQuote(20L);
        draft.setVersion(2L);
        draft.setLanguage(DocumentLanguage.FR);
        when(quotes.findByIdAndFreelanceId(20L, 1L)).thenReturn(Optional.of(draft));
        when(quotes.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        assertThatThrownBy(() -> service.update(1L, 20L, new QuoteDtos.Draft(2L, null, DocumentLanguage.FR, 30, null, "Note", lines, 99L, null)))
            .isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);
        assertThat(service.update(1L, 20L, new QuoteDtos.Draft(2L, null, DocumentLanguage.FR, 30, null, "  Note  ", lines, 2L, null)).notes())
            .isEqualTo("Note");
        service.delete(1L, 20L);
        verify(quotes).delete(draft);

        // Draft FR renderPdf & renderDocx + previewTemplate when latest quote exists + null templates/termsFiles/webhooks
        when(pdf.render(any(), any(), any(), any(), any(), any())).thenReturn(new byte[] {1});
        when(pdf.renderDocx(any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(new byte[] {2});
        when(templates.content(1L, DocumentTemplateKind.QUOTE)).thenReturn(Optional.of(new byte[] {3}));
        when(quotes.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(Optional.of(draft));
        assertThat(service.renderPdf(1L, 20L).fileName()).isEqualTo("devis-brouillon-20.pdf");
        assertThat(service.renderDocx(1L, 20L).fileName()).isEqualTo("devis-brouillon-20.docx");
        assertThat(service.previewTemplate(1L).fileName()).isEqualTo("apercu-modele-devis.docx");

        service.setTemplates(null);
        service.setTermsFiles(null);
        service.setWebhooks(null);
        assertThatThrownBy(() -> service.previewTemplate(1L)).isInstanceOf(ResourceNotFoundException.class);
        assertThat(service.renderDocx(1L, 20L).fileName()).isEqualTo("devis-brouillon-20.docx");

        // send guards: incomplete billing identity & missing client; existing counter incremented without webhooks
        freelance.getBilling().setSiret(null);
        assertThatThrownBy(() -> service.send(1L, 20L, null)).isInstanceOf(InvalidStateException.class);
        freelance.getBilling().setSiret("55210055400012");

        dev.swirlit.indezy.model.QuoteCounter existingCounter = new dev.swirlit.indezy.model.QuoteCounter();
        existingCounter.setLastNumber(4);
        when(counters.findByFreelanceIdAndYear(1L, 2026)).thenReturn(Optional.of(existingCounter));
        QuoteDtos.Quote sent = service.send(1L, 20L, null);
        assertThat(sent.number()).isEqualTo("D2026-0005");
        assertThat(sent.expired()).isFalse();

        // extend with positive validityDays & null arg; decide without webhooks; deposit & invoice allowed when prior was CREDITED
        assertThat(service.extend(1L, 20L, null).validityDays()).isEqualTo(30);
        assertThat(service.extend(1L, 20L, 45).validityDays()).isEqualTo(45);
        draft.setDepositPercent(30);
        service.decide(1L, 20L, new QuoteDtos.Decision(true));

        Invoice creditedDep = new Invoice();
        creditedDep.setId(90L);
        creditedDep.setKind(InvoiceKind.DEPOSIT);
        creditedDep.setStatus(InvoiceStatus.CREDITED);
        Invoice creditedFinal = new Invoice();
        creditedFinal.setId(91L);
        creditedFinal.setKind(InvoiceKind.INVOICE);
        creditedFinal.setStatus(InvoiceStatus.CREDITED);
        when(invoiceRepository.findByQuoteId(20L)).thenReturn(List.of(creditedDep, creditedFinal));
        when(quotes.findByIdAndFreelanceIdForUpdate(20L, 1L)).thenReturn(Optional.of(draft));
        service.deposit(1L, 20L);
        service.invoice(1L, 20L);
        verify(invoiceService).depositFromQuote(1L, draft);
        verify(invoiceService).fromQuote(1L, draft);

        // Sent quote cannot be changed/deleted
        assertThatThrownBy(() -> service.delete(1L, 20L)).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void coversBuyerSnapshotNonVatSendRenderVariantsAndFullyDepositedByTotal() {
        // list() with frozen buyer name skips client lookup; null clientId also handled safely
        Quote frozen = draftQuote(30L);
        frozen.setStatus(QuoteStatus.SENT);
        dev.swirlit.indezy.model.InvoiceBuyer buyer = new dev.swirlit.indezy.model.InvoiceBuyer();
        buyer.setName("Frozen Corp");
        frozen.setBuyer(buyer);
        frozen.setValidUntil(null);

        Quote noClient = draftQuote(31L);
        noClient.setClientId(null);
        dev.swirlit.indezy.model.InvoiceBuyer namelessBuyer = new dev.swirlit.indezy.model.InvoiceBuyer();
        noClient.setBuyer(namelessBuyer);

        // fullyDeposited triggered by depositedTotal >= quote total even when depositPercent != 100
        frozen.setDepositPercent(50);
        Invoice bigDep = new Invoice();
        bigDep.setId(70L);
        bigDep.setQuoteId(30L);
        bigDep.setKind(InvoiceKind.DEPOSIT);
        bigDep.setStatus(InvoiceStatus.ISSUED);
        bigDep.setLines(List.of(new InvoiceLine("Dep", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO)));
        Invoice finalInv = new Invoice();
        finalInv.setId(71L);
        finalInv.setQuoteId(30L);
        finalInv.setKind(InvoiceKind.INVOICE);
        finalInv.setStatus(InvoiceStatus.ISSUED);
        finalInv.setLines(List.of(new InvoiceLine("Final", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO)));
        when(invoiceRepository.findByFreelanceIdAndQuoteIdIsNotNull(1L)).thenReturn(List.of(bigDep, finalInv));
        when(quotes.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(frozen, noClient));
        when(clients.findAllById(any())).thenReturn(List.of());
        List<QuoteDtos.Quote> listed = service.list(1L);
        assertThat(listed.get(0).clientName()).isEqualTo("Frozen Corp");
        assertThat(listed.get(0).expired()).isFalse();
        assertThat(listed.get(0).fullyDeposited()).isTrue();
        assertThat(listed.get(0).invoiceId()).isEqualTo(71L);

        // send() with non-null Send(null), non-VAT-exempt seller with VAT > 0, missing client, null client address
        Quote qSend = draftQuote(32L);
        qSend.setLines(List.of(new InvoiceLine("Audit", BigDecimal.ONE, new BigDecimal("1000"), new BigDecimal("20"))));
        when(quotes.findByIdAndFreelanceId(32L, 1L)).thenReturn(Optional.of(qSend));
        when(clients.findById(2L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.send(1L, 32L, new QuoteDtos.Send(null))).isInstanceOf(InvalidStateException.class);
        when(clients.findById(2L)).thenReturn(Optional.of(client));
        client.setAddress(null);
        assertThatThrownBy(() -> service.send(1L, 32L, new QuoteDtos.Send(null))).isInstanceOf(InvalidStateException.class);
        client.setAddress("Paris");
        freelance.getBilling().setVatExempt(false);
        freelance.getBilling().setVatNumber("FR12552100554");
        dev.swirlit.indezy.model.QuoteCounter ctr = new dev.swirlit.indezy.model.QuoteCounter();
        ctr.setLastNumber(1);
        when(counters.findByFreelanceIdAndYear(1L, 2026)).thenReturn(Optional.of(ctr));
        assertThat(service.send(1L, 32L, new QuoteDtos.Send(null)).issueDate()).isEqualTo(TODAY);
    }

    @Test
    void coversRenderVariantsAndWriteOwnershipRejections() {
        // render EN draft & FR sent + missing client on draft + termsFileId present on identity
        Quote enDraft = draftQuote(33L);
        enDraft.setLanguage(DocumentLanguage.EN);
        when(quotes.findByIdAndFreelanceId(33L, 1L)).thenReturn(Optional.of(enDraft));
        when(clients.findById(2L)).thenReturn(Optional.empty());
        freelance.getBilling().setQuoteTermsFileId(88L);
        when(termsFiles.findByIdAndFreelanceId(88L, 1L)).thenReturn(Optional.empty());
        when(pdf.render(any(), any(), any(), any(), any(), any())).thenReturn(new byte[] {1});
        when(pdf.renderDocx(any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(new byte[] {2});
        when(templates.content(1L, DocumentTemplateKind.QUOTE)).thenReturn(Optional.of(new byte[] {9}));
        assertThat(service.renderPdf(1L, 33L).fileName()).isEqualTo("quote-draft-33.pdf");
        assertThat(service.renderDocx(1L, 33L).fileName()).isEqualTo("quote-draft-33.docx");

        Quote frSent = draftQuote(34L);
        frSent.setStatus(QuoteStatus.SENT);
        frSent.setLanguage(DocumentLanguage.FR);
        frSent.setNumber("D2026-0034");
        when(quotes.findByIdAndFreelanceId(34L, 1L)).thenReturn(Optional.of(frSent));
        assertThat(service.renderPdf(1L, 34L).fileName()).isEqualTo("devis-D2026-0034.pdf");

        // write() rejects client/project with null freelance or wrong freelance
        Client orphanClient = new Client();
        orphanClient.setId(60L);
        when(clients.findById(60L)).thenReturn(Optional.of(orphanClient));
        List<dev.swirlit.indezy.dto.InvoiceDtos.Line> lines = List.of(
            new dev.swirlit.indezy.dto.InvoiceDtos.Line("Work", BigDecimal.ONE, new BigDecimal("500"), BigDecimal.ZERO));
        assertThatThrownBy(() -> service.create(1L, new QuoteDtos.Draft(60L, null, null, null, null, null, lines, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);
        when(clients.findById(2L)).thenReturn(Optional.of(client));
        dev.swirlit.indezy.model.Project orphanProj = new dev.swirlit.indezy.model.Project();
        orphanProj.setId(61L);
        when(projects.findById(61L)).thenReturn(Optional.of(orphanProj));
        assertThatThrownBy(() -> service.create(1L, new QuoteDtos.Draft(2L, 61L, null, null, null, null, lines, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);
        Freelance otherF = new Freelance();
        otherF.setId(99L);
        orphanProj.setFreelance(otherF);
        assertThatThrownBy(() -> service.create(1L, new QuoteDtos.Draft(2L, 61L, null, null, null, null, lines, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversSampleTermsFlagNullTermsRepoUnsavedQuotePartialDepositAndFutureValidUntil() {
        // Sample previewTemplate when quoteTermsFileId != null
        freelance.getBilling().setQuoteTermsFileId(91L);
        when(templates.content(1L, DocumentTemplateKind.QUOTE)).thenReturn(Optional.of(new byte[] {9}));
        when(quotes.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(Optional.empty());
        when(pdf.renderDocx(any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(new byte[] {5});
        assertThat(service.previewTemplate(1L).fileName()).isEqualTo("apercu-modele-devis.docx");

        // renderPdf when termsFile != null but termsFiles repo is null
        Quote qTerms = draftQuote(40L);
        when(quotes.findByIdAndFreelanceId(40L, 1L)).thenReturn(Optional.of(qTerms));
        when(pdf.render(any(), any(), any(), any(), any(), any())).thenReturn(new byte[] {7});
        service.setTermsFiles(null);
        assertThat(service.renderPdf(1L, 40L).fileName()).isEqualTo("quote-draft-40.pdf");

        // create returning quote with null id (exercises quote.getId() == null branch in toDto)
        when(quotes.save(any())).thenAnswer(inv -> inv.getArgument(0));
        List<dev.swirlit.indezy.dto.InvoiceDtos.Line> lines = List.of(
            new dev.swirlit.indezy.dto.InvoiceDtos.Line("Work", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO));
        assertThat(service.create(1L, new QuoteDtos.Draft(2L, null, DocumentLanguage.FR, 30, 30, "n", lines, null, null)).id()).isNull();

        // list() with partial deposit (< total, depositPercent != 100), CREDITED deposit, future validUntil, nameless buyer
        Quote partial = draftQuote(41L);
        partial.setStatus(QuoteStatus.SENT);
        partial.setDepositPercent(30);
        partial.setValidUntil(TODAY.plusDays(15));
        partial.setBuyer(new dev.swirlit.indezy.model.InvoiceBuyer());
        Invoice smallDep = new Invoice();
        smallDep.setId(95L);
        smallDep.setQuoteId(41L);
        smallDep.setKind(InvoiceKind.DEPOSIT);
        smallDep.setStatus(InvoiceStatus.ISSUED);
        smallDep.setLines(List.of(new InvoiceLine("Dep", BigDecimal.ONE, new BigDecimal("300"), BigDecimal.ZERO)));
        Invoice creditedDep = new Invoice();
        creditedDep.setId(96L);
        creditedDep.setQuoteId(41L);
        creditedDep.setKind(InvoiceKind.DEPOSIT);
        creditedDep.setStatus(InvoiceStatus.CREDITED);
        creditedDep.setLines(List.of(new InvoiceLine("Cred", BigDecimal.ONE, new BigDecimal("300"), BigDecimal.ZERO)));
        Invoice creditedFinal = new Invoice();
        creditedFinal.setId(97L);
        creditedFinal.setQuoteId(41L);
        creditedFinal.setKind(InvoiceKind.INVOICE);
        creditedFinal.setStatus(InvoiceStatus.CREDITED);
        // list() with non-deposit & CREDITED deposit BEFORE valid deposit so findFirst() evaluates all filter branches
        when(invoiceRepository.findByFreelanceIdAndQuoteIdIsNotNull(1L)).thenReturn(List.of(creditedFinal, creditedDep, smallDep));
        when(quotes.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(partial));
        when(clients.findAllById(any())).thenReturn(List.of(client));
        QuoteDtos.Quote dto = service.list(1L).getFirst();
        assertThat(dto.fullyDeposited()).isFalse();
        assertThat(dto.expired()).isFalse();
        assertThat(dto.depositInvoiceId()).isEqualTo(95L);
        assertThat(dto.invoiceId()).isNull();

        // Deposit invoice < quote total with depositPercent == 100 evaluates the right side of fullyDeposited OR
        partial.setDepositPercent(100);
        assertThat(service.list(1L).getFirst().fullyDeposited()).isTrue();
        partial.setDepositPercent(30);

        // extend() single-quote toDto() fallback when buyer != null with null name (names == null -> clients.findById)
        when(quotes.findByIdAndFreelanceId(41L, 1L)).thenReturn(Optional.of(partial));
        when(quotes.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(invoiceRepository.findByQuoteId(41L)).thenReturn(List.of());
        assertThat(service.extend(1L, 41L, 20).clientName()).isEqualTo("Acme");
    }
}
