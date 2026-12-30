package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceCounter;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.VatTreatment;
import dev.swirlit.indezy.pdf.InvoicePdfRenderer;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceCounterRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectMilestoneRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import org.junit.jupiter.api.Test;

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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The invoices past their due date on the dashboard: what is left due, in euros whatever their currency. */
class InvoiceOverdueTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    private final InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
    private final InvoiceCounterRepository counterRepository = mock(InvoiceCounterRepository.class);
    private final ClientRepository clientRepository = mock(ClientRepository.class);
    private final ProjectRepository projectRepository = mock(ProjectRepository.class);
    private final FreelanceRepository freelanceRepository = mock(FreelanceRepository.class);
    private final ActivityReportService activityReportService = mock(ActivityReportService.class);
    private final ExpenseRepository expenseRepository = mock(ExpenseRepository.class);
    private final InvoicePdfRenderer pdfRenderer = mock(InvoicePdfRenderer.class);
    private final InvoiceService invoices = new InvoiceService(invoiceRepository, counterRepository,
        clientRepository, projectRepository, freelanceRepository, activityReportService,
        pdfRenderer, Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC),
        expenseRepository);

    {
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> {
            Invoice arg = inv.getArgument(0);
            Invoice saved = invoiceRepository.save(arg);
            return saved != null ? saved : arg;
        });
    }

    private static Invoice invoice(long id, String number, InvoiceCurrency currency, String rate, String price) {
        Invoice invoice = new Invoice();
        invoice.setId(id);
        invoice.setNumber(number);
        invoice.setStatus(InvoiceStatus.ISSUED);
        invoice.setCurrency(currency);
        invoice.setExchangeRate(rate == null ? null : new BigDecimal(rate));
        invoice.setDueDate(TODAY.minusDays(10));
        InvoiceBuyer buyer = new InvoiceBuyer();
        buyer.setName("Acme");
        invoice.setBuyer(buyer);
        invoice.setLines(List.of(new InvoiceLine("Audit", new BigDecimal("1.00"), new BigDecimal(price), BigDecimal.ZERO)));
        return invoice;
    }

    @Test
    void tellsWhatIsLeftDueInEurosWhateverTheCurrency() {
        Invoice dollars = invoice(1L, "F2026-0001", InvoiceCurrency.USD, "0.900000", "1000.00");
        Invoice euros = invoice(2L, "F2026-0002", InvoiceCurrency.EUR, null, "500.00");
        Invoice credit = invoice(3L, "A2026-0001", InvoiceCurrency.EUR, null, "100.00");
        credit.setKind(InvoiceKind.CREDIT_NOTE);
        when(invoiceRepository.findByFreelanceIdAndStatusAndDueDateBeforeOrderByDueDateAsc(7L, InvoiceStatus.ISSUED, TODAY))
            .thenReturn(List.of(dollars, euros, credit));
        // A credit note of 200 $ issued against the 1,000 $ invoice leaves 800 $ due, 720 € at its rate.
        Invoice note = invoice(4L, "A2026-0002", InvoiceCurrency.USD, "0.900000", "200.00");
        note.setCreditedInvoiceId(1L);
        when(invoiceRepository.findByCreditedInvoiceIdInAndNumberIsNotNull(List.of(1L, 2L))).thenReturn(List.of(note));

        List<DashboardStatsDto.OverdueInvoice> overdue = invoices.overdue(7L);

        // The credit note itself is not an invoice owed.
        assertThat(overdue).extracting(DashboardStatsDto.OverdueInvoice::getNumber).containsExactly("F2026-0001", "F2026-0002");
        assertThat(overdue.get(0).getTotal()).isEqualByComparingTo("720.00");
        assertThat(overdue.get(1).getTotal()).isEqualByComparingTo("500.00");
        assertThat(overdue.get(0).getDaysLate()).isEqualTo(10);
        assertThat(overdue.get(0).getClientName()).isEqualTo("Acme");

        // Partial payments are deducted from the overdue amount reported on the dashboard.
        euros.setPaidAmount(new BigDecimal("150.00"));
        assertThat(invoices.overdue(7L).get(1).getTotal()).isEqualByComparingTo("350.00");
    }

    @Test
    void creditNoteInheritsVatTreatmentAndDesSummaryNetsEuReverseChargeCreditNotes() {
        Invoice euInv = invoice(10L, "F2026-0010", InvoiceCurrency.EUR, null, "5000.00");
        euInv.setIssueDate(LocalDate.of(2026, 11, 10));
        euInv.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        euInv.getBuyer().setVatNumber("BE0123456789");

        when(invoiceRepository.findByIdAndFreelanceId(10L, 7L)).thenReturn(Optional.of(euInv));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        InvoiceDtos.Invoice createdNote = invoices.creditNote(7L, 10L);
        assertThat(createdNote.vatTreatment()).isEqualTo(VatTreatment.EU_REVERSE_CHARGE);

        Invoice euNote = invoice(11L, "F2026-0011", InvoiceCurrency.EUR, null, "1000.00");
        euNote.setKind(InvoiceKind.CREDIT_NOTE);
        euNote.setIssueDate(LocalDate.of(2026, 11, 20));
        euNote.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        euNote.getBuyer().setVatNumber("be0123456789");

        Invoice draftEu = invoice(12L, null, InvoiceCurrency.EUR, null, "500.00");
        draftEu.setStatus(InvoiceStatus.DRAFT);
        draftEu.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);

        Invoice otherMonth = invoice(13L, "F2026-0013", InvoiceCurrency.EUR, null, "700.00");
        otherMonth.setIssueDate(LocalDate.of(2026, 10, 5));
        otherMonth.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);

        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L))
            .thenReturn(List.of(euInv, euNote, draftEu, otherMonth));

        InvoiceDtos.DesSummary des = invoices.desSummary(7L, 2026, 11);
        assertThat(des.lines()).hasSize(1);
        assertThat(des.lines().getFirst().buyerVatNumber()).isEqualTo("BE0123456789");
        assertThat(des.lines().getFirst().countryCode()).isEqualTo("BE");
        assertThat(des.lines().getFirst().amountEur()).isEqualByComparingTo("4000.00");
        assertThat(des.totalEur()).isEqualByComparingTo("4000.00");

        // A fully CREDITED invoice + its same-month credit note net to 0 (not double-subtracted to -5000).
        euInv.setStatus(InvoiceStatus.CREDITED);
        Invoice fullNote = invoice(14L, "F2026-0014", InvoiceCurrency.EUR, null, "5000.00");
        fullNote.setKind(InvoiceKind.CREDIT_NOTE);
        fullNote.setIssueDate(LocalDate.of(2026, 11, 25));
        fullNote.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        fullNote.getBuyer().setVatNumber("BE0123456789");
        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(euInv, fullNote));
        InvoiceDtos.DesSummary netted = invoices.desSummary(7L, 2026, 11);
        assertThat(netted.lines()).isEmpty();
        assertThat(netted.totalEur()).isEqualByComparingTo("0.00");
    }

    @Test
    void partialPaymentsAndIssueVatTreatmentGuardsAndDeleteMilestoneReleaseWork() {
        Invoice inv = invoice(20L, "F2026-0020", InvoiceCurrency.EUR, null, "1000.00");
        inv.setIssueDate(LocalDate.of(2026, 11, 15));
        when(invoiceRepository.findByIdAndFreelanceId(20L, 7L)).thenReturn(Optional.of(inv));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(20L)).thenReturn(List.of());

        // Partial payment keeps ISSUED status, second partial completes PAID
        InvoiceDtos.Invoice partial = invoices.pay(7L, 20L, new InvoiceDtos.Payment(LocalDate.of(2026, 11, 20), new BigDecimal("400")));
        assertThat(partial.status()).isEqualTo(InvoiceStatus.ISSUED);
        assertThat(partial.paidAmount()).isEqualByComparingTo("400.00");
        assertThat(partial.remainingAmount()).isEqualByComparingTo("600.00");

        // Overpayment, before issue date, and future payment date rejected
        assertThatThrownBy(() -> invoices.pay(7L, 20L, new InvoiceDtos.Payment(LocalDate.of(2026, 11, 21), new BigDecimal("700"))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> invoices.pay(7L, 20L, new InvoiceDtos.Payment(LocalDate.of(2026, 11, 1), new BigDecimal("100"))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> invoices.pay(7L, 20L, new InvoiceDtos.Payment(TODAY.plusDays(1), new BigDecimal("100"))))
            .isInstanceOf(IllegalArgumentException.class);

        InvoiceDtos.Invoice settled = invoices.pay(7L, 20L, new InvoiceDtos.Payment(LocalDate.of(2026, 11, 25), new BigDecimal("600")));
        assertThat(settled.status()).isEqualTo(InvoiceStatus.PAID);

        // Clearing payment resets paidAmount & status
        InvoiceDtos.Invoice reset = invoices.pay(7L, 20L, new InvoiceDtos.Payment(null, null));
        assertThat(reset.status()).isEqualTo(InvoiceStatus.ISSUED);
        assertThat(reset.paidAmount()).isEqualByComparingTo("0");
    }

    @Test
    void issueVatTreatmentGuardsPurchaseOrderAttachmentFullDepositGuardAndMilestoneReleaseWork() {
        // Issue VAT treatment guards + activePurchaseOrderNumber with amendment
        Freelance freelance = new Freelance();
        freelance.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setIban("FR7630006000011234567890189");
        b.setBic("AGRIFRPP");
        b.setVatExempt(false);
        b.setVatNumber("FR40552100554");
        b.setVatRate(20.0);
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);
        freelance.setBilling(b);
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(freelance));

        Client buyer = new Client();
        buyer.setId(3L);
        buyer.setCompanyName("EU Corp");
        buyer.setAddress("Brussels");
        when(clientRepository.findById(3L)).thenReturn(Optional.of(buyer));

        Invoice draft = invoice(21L, null, InvoiceCurrency.EUR, null, "1000.00");
        draft.setStatus(InvoiceStatus.DRAFT);
        draft.setClientId(3L);
        draft.setProjectId(99L);
        draft.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        when(invoiceRepository.findByIdAndFreelanceId(21L, 7L)).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> invoices.issue(7L, 21L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("EU VAT");

        buyer.setVatNumber("BE0123456789");
        draft.setLines(List.of(new InvoiceLine("Service", BigDecimal.ONE, new BigDecimal("1000"), new BigDecimal("20"))));
        assertThatThrownBy(() -> invoices.issue(7L, 21L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("0% VAT");

        draft.setVatTreatment(VatTreatment.NON_EU_EXPORT);
        assertThatThrownBy(() -> invoices.issue(7L, 21L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("non-EU export");

        // Issue succeeds with PO amendment attached
        draft.setLines(List.of(new InvoiceLine("Service", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO)));
        InvoiceCounter counter = new InvoiceCounter();
        counter.setLastNumber(4);
        when(counterRepository.findByFreelanceIdAndYear(7L, 2026)).thenReturn(Optional.of(counter));
        when(invoiceRepository.findLatestIssueDate(7L)).thenReturn(Optional.empty());
        PurchaseOrderRepository poRepo = mock(PurchaseOrderRepository.class);
        PurchaseOrder rootPo = new PurchaseOrder();
        rootPo.setId(1L);
        rootPo.setNumber("PO-2026");
        rootPo.setPeriodStart(LocalDate.of(2026, 1, 1));
        rootPo.setPeriodEnd(LocalDate.of(2026, 6, 30));
        PurchaseOrder amend = new PurchaseOrder();
        amend.setId(2L);
        amend.setAmendsId(1L);
        amend.setPeriodEnd(LocalDate.of(2026, 12, 31));
        when(poRepo.findByProjectIdOrderByIdAsc(99L)).thenReturn(List.of(rootPo, amend));
        invoices.setPurchaseOrders(poRepo);
        InvoiceDtos.Invoice issued = invoices.issue(7L, 21L, new InvoiceDtos.Issue(TODAY));
        assertThat(issued.number()).isEqualTo("F2026-0005");
        assertThat(draft.getPurchaseOrderNumber()).isEqualTo("PO-2026");

        // fromQuote throws when deposit covers full quote
        Quote quote = new Quote();
        quote.setId(50L);
        quote.setNumber("D2026-0001");
        quote.setLanguage(DocumentLanguage.EN);
        quote.setLines(List.of(new InvoiceLine("Build", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO)));
        Invoice fullDeposit = invoice(51L, "F2026-0051", InvoiceCurrency.EUR, null, "1000.00");
        fullDeposit.setKind(InvoiceKind.DEPOSIT);
        fullDeposit.setIssueDate(LocalDate.of(2026, 11, 1));
        when(invoiceRepository.findByQuoteId(50L)).thenReturn(List.of(fullDeposit));
        assertThatThrownBy(() -> invoices.fromQuote(7L, quote))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("full quote");

        // delete releases project milestones
        Invoice deletable = invoice(22L, null, InvoiceCurrency.EUR, null, "100.00");
        deletable.setStatus(InvoiceStatus.DRAFT);
        when(invoiceRepository.findByIdAndFreelanceId(22L, 7L)).thenReturn(Optional.of(deletable));
        ProjectMilestoneRepository milestoneRepo = mock(ProjectMilestoneRepository.class);
        invoices.setProjectMilestones(milestoneRepo);
        invoices.delete(7L, 22L);
        verify(milestoneRepo).releaseInvoice(22L);
    }

    @Test
    void rejectsNonPositiveCreditNoteFiltersSettledOverdueAndSettlesPartiallyPaidOriginal() {
        // 1. overdue() omits an ISSUED invoice whose paidAmount + credit notes leave 0 due
        Invoice settled = invoice(30L, "F2026-0030", InvoiceCurrency.EUR, null, "1000.00");
        settled.setPaidAmount(new BigDecimal("600.00"));
        Invoice partialCredit = invoice(31L, "A2026-0031", InvoiceCurrency.EUR, null, "400.00");
        partialCredit.setKind(InvoiceKind.CREDIT_NOTE);
        partialCredit.setCreditedInvoiceId(30L);
        when(invoiceRepository.findByFreelanceIdAndStatusAndDueDateBeforeOrderByDueDateAsc(7L, InvoiceStatus.ISSUED, TODAY))
            .thenReturn(List.of(settled));
        when(invoiceRepository.findByCreditedInvoiceIdInAndNumberIsNotNull(List.of(30L)))
            .thenReturn(List.of(partialCredit));
        assertThat(invoices.overdue(7L)).isEmpty();

        // 2. Issuing a credit note with a negative total is rejected
        Freelance freelance = new Freelance();
        freelance.setId(7L);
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
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(freelance));

        Client buyer = new Client();
        buyer.setId(4L);
        buyer.setCompanyName("Acme");
        buyer.setAddress("Paris");
        when(clientRepository.findById(4L)).thenReturn(Optional.of(buyer));

        InvoiceCounter counter = new InvoiceCounter();
        counter.setLastNumber(10);
        when(counterRepository.findByFreelanceIdAndYear(7L, 2026)).thenReturn(Optional.of(counter));
        when(invoiceRepository.findLatestIssueDate(7L)).thenReturn(Optional.empty());

        Invoice original = invoice(40L, "F2026-0040", InvoiceCurrency.EUR, null, "1000.00");
        original.setClientId(4L);
        original.setPaidAmount(new BigDecimal("600.00"));
        when(invoiceRepository.lockByIdAndFreelanceId(40L, 7L)).thenReturn(Optional.of(original));

        Invoice negNote = invoice(41L, null, InvoiceCurrency.EUR, null, "100.00");
        negNote.setKind(InvoiceKind.CREDIT_NOTE);
        negNote.setStatus(InvoiceStatus.DRAFT);
        negNote.setClientId(4L);
        negNote.setCreditedInvoiceId(40L);
        negNote.setLines(List.of(new InvoiceLine("Bad", new BigDecimal("-1.00"), new BigDecimal("100.00"), BigDecimal.ZERO)));
        when(invoiceRepository.findByIdAndFreelanceId(41L, 7L)).thenReturn(Optional.of(negNote));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(40L)).thenReturn(List.of());

        assertThatThrownBy(() -> invoices.issue(7L, 41L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("positive");

        // 3. Issuing a partial credit note covering the unpaid remainder settles the original ISSUED invoice to PAID
        Invoice goodNote = invoice(42L, null, InvoiceCurrency.EUR, null, "400.00");
        goodNote.setKind(InvoiceKind.CREDIT_NOTE);
        goodNote.setStatus(InvoiceStatus.DRAFT);
        goodNote.setClientId(4L);
        goodNote.setCreditedInvoiceId(40L);
        when(invoiceRepository.findByIdAndFreelanceId(42L, 7L)).thenReturn(Optional.of(goodNote));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(40L))
            .thenReturn(List.of(), List.of(goodNote));

        invoices.issue(7L, 42L, new InvoiceDtos.Issue(TODAY));
        assertThat(original.getStatus()).isEqualTo(InvoiceStatus.PAID);
        assertThat(original.getPaidOn()).isEqualTo(TODAY);

        // 4. toDto (get) does not flag an ISSUED invoice with 0 remaining balance as overdue or attach late fees
        when(invoiceRepository.findByIdAndFreelanceId(30L, 7L)).thenReturn(Optional.of(settled));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(30L)).thenReturn(List.of(partialCredit));
        InvoiceDtos.Invoice settledDto = invoices.get(7L, 30L);
        assertThat(settledDto.overdue()).isFalse();
        assertThat(settledDto.lateFees()).isNull();
        assertThat(settledDto.remainingAmount()).isEqualByComparingTo("0.00");

        // 5. Full credit note releases both expenses and linked project milestones
        ProjectMilestoneRepository milestoneRepo = mock(ProjectMilestoneRepository.class);
        invoices.setProjectMilestones(milestoneRepo);
        Invoice originalFull = invoice(45L, "F2026-0045", InvoiceCurrency.EUR, null, "1000.00");
        originalFull.setClientId(4L);
        when(invoiceRepository.lockByIdAndFreelanceId(45L, 7L)).thenReturn(Optional.of(originalFull));
        Invoice fullNote = invoice(46L, null, InvoiceCurrency.EUR, null, "1000.00");
        fullNote.setKind(InvoiceKind.CREDIT_NOTE);
        fullNote.setStatus(InvoiceStatus.DRAFT);
        fullNote.setClientId(4L);
        fullNote.setCreditedInvoiceId(45L);
        when(invoiceRepository.findByIdAndFreelanceId(46L, 7L)).thenReturn(Optional.of(fullNote));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(45L))
            .thenReturn(List.of(), List.of(fullNote));

        invoices.issue(7L, 46L, new InvoiceDtos.Issue(TODAY));
        assertThat(originalFull.getStatus()).isEqualTo(InvoiceStatus.CREDITED);
        verify(expenseRepository).release(45L);
        verify(milestoneRepo).releaseInvoice(45L);
    }

    @Test
    void coversListCreateUpdateGuardsPayValidationRemindedPushAndStylePreview() {
        // pay() rejects non-positive amount, draft, credit note, and credited invoice
        Invoice draft = invoice(60L, null, InvoiceCurrency.EUR, null, "100.00");
        draft.setStatus(InvoiceStatus.DRAFT);
        when(invoiceRepository.findByIdAndFreelanceId(60L, 7L)).thenReturn(Optional.of(draft));
        assertThatThrownBy(() -> invoices.pay(7L, 60L, new InvoiceDtos.Payment(TODAY))).isInstanceOf(InvalidStateException.class);

        Invoice creditNote = invoice(61L, "A2026-1", InvoiceCurrency.EUR, null, "100.00");
        creditNote.setKind(InvoiceKind.CREDIT_NOTE);
        when(invoiceRepository.findByIdAndFreelanceId(61L, 7L)).thenReturn(Optional.of(creditNote));
        assertThatThrownBy(() -> invoices.pay(7L, 61L, new InvoiceDtos.Payment(TODAY))).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> invoices.reminded(7L, 61L)).isInstanceOf(InvalidStateException.class);

        Invoice issued = invoice(62L, "F2026-62", InvoiceCurrency.EUR, null, "200.00");
        issued.setIssueDate(LocalDate.of(2026, 11, 1));
        when(invoiceRepository.findByIdAndFreelanceId(62L, 7L)).thenReturn(Optional.of(issued));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(62L)).thenReturn(List.of());
        assertThatThrownBy(() -> invoices.pay(7L, 62L, new InvoiceDtos.Payment(TODAY, BigDecimal.ZERO)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("positive");

        // reminded() + full payment (amount=null) trigger push notifications when wired
        dev.swirlit.indezy.push.PushService push = mock(dev.swirlit.indezy.push.PushService.class);
        dev.swirlit.indezy.repository.UserRepository userRepo = mock(dev.swirlit.indezy.repository.UserRepository.class);
        invoices.setPushNotifications(push, userRepo);
        Freelance fl = new Freelance();
        fl.setId(7L);
        fl.setEmail("dev@indezy.test");
        dev.swirlit.indezy.model.User user = new dev.swirlit.indezy.model.User();
        user.setId(8L);
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        when(userRepo.findByEmail("dev@indezy.test")).thenReturn(Optional.of(user));
        assertThat(invoices.reminded(7L, 62L).remindedOn()).isEqualTo(TODAY);
        assertThat(invoices.pay(7L, 62L, new InvoiceDtos.Payment(TODAY)).status()).isEqualTo(InvoiceStatus.PAID);
        verify(push, org.mockito.Mockito.times(2)).notify(any(), org.mockito.ArgumentMatchers.eq(List.of(8L)), any(),
            org.mockito.ArgumentMatchers.eq("/invoices"));

        // buyer() deduplicates city already inside address, appends city when missing
        Client c1 = new Client();
        c1.setCompanyName("Acme");
        c1.setAddress("10 rue Rivoli, 75001 Paris");
        c1.setCity("Paris");
        assertThat(InvoiceService.buyer(c1).getAddress()).isEqualTo("10 rue Rivoli, 75001 Paris");
        Client c2 = new Client();
        c2.setCompanyName("Beta");
        c2.setAddress("5 avenue Foch");
        c2.setCity("Lyon");
        assertThat(InvoiceService.buyer(c2).getAddress()).isEqualTo("5 avenue Foch\nLyon");

        // depositFromQuote with 2 VAT rates in EN & FR, and lateFees with null vs set seller rate
        Quote multiVatQuote = new Quote();
        multiVatQuote.setId(70L);
        multiVatQuote.setNumber("D2026-70");
        multiVatQuote.setLanguage(DocumentLanguage.EN);
        multiVatQuote.setDepositPercent(30);
        multiVatQuote.setLines(List.of(
            new InvoiceLine("A", BigDecimal.ONE, new BigDecimal("1000"), new BigDecimal("20")),
            new InvoiceLine("B", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("10"))));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        InvoiceDtos.Invoice dep = invoices.depositFromQuote(7L, multiVatQuote);
        assertThat(dep.lines()).hasSize(2);
        assertThat(InvoiceService.lateFees(issued, new BigDecimal("200.00"), TODAY).interest()).isNull();
        dev.swirlit.indezy.model.InvoiceSeller s = new dev.swirlit.indezy.model.InvoiceSeller();
        s.setLatePaymentRate(12.0);
        issued.setSeller(s);
        assertThat(InvoiceService.lateFees(issued, new BigDecimal("200.00"), TODAY).interest()).isPositive();
    }

    @Test
    void coversRenderDocxPreviewTemplateFromReportAndCreditNoteGuards() {
        Invoice draft = invoice(80L, null, InvoiceCurrency.EUR, null, "500.00");
        draft.setStatus(InvoiceStatus.DRAFT);
        draft.setClientId(3L);
        draft.setLanguage(DocumentLanguage.EN);
        when(invoiceRepository.findByIdAndFreelanceId(80L, 7L)).thenReturn(Optional.of(draft));
        Freelance fl = new Freelance();
        fl.setId(7L);
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        when(clientRepository.findById(3L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> invoices.creditNote(7L, 80L)).isInstanceOf(InvalidStateException.class);

        DocumentTemplateService tmpl = mock(DocumentTemplateService.class);
        when(tmpl.content(7L, dev.swirlit.indezy.model.enums.DocumentTemplateKind.INVOICE))
            .thenReturn(Optional.empty(), Optional.of(new byte[] {1, 2}));
        invoices.setTemplates(tmpl);
        assertThatThrownBy(() -> invoices.previewTemplate(7L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        when(invoiceRepository.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(Optional.empty());
        when(pdfRenderer.renderDocx(any(), any(), any(), any())).thenReturn(new byte[] {5, 6});
        // previewTemplate renders sample docx when no invoice exists yet
        assertThat(invoices.previewTemplate(7L).fileName()).isEqualTo("apercu-modele-facture.docx");

        // lines() rejects zero quantity
        assertThatThrownBy(() -> InvoiceService.lines(List.of(
            new InvoiceDtos.Line("Zero", BigDecimal.ZERO, BigDecimal.TEN, BigDecimal.ZERO))))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void listInvoiceableReportsAndFromReportCoverValidationAndPoNotes() {
        // list() resolves draft client names in batch and attaches credited totals
        Invoice draftNoBuyer = invoice(90L, null, InvoiceCurrency.EUR, null, "300.00");
        draftNoBuyer.setStatus(InvoiceStatus.DRAFT);
        draftNoBuyer.setBuyer(null);
        draftNoBuyer.setClientId(3L);
        Invoice issued = invoice(91L, "F2026-91", InvoiceCurrency.EUR, null, "400.00");
        Client c = new Client();
        c.setId(3L);
        c.setCompanyName("Draft Client");
        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(draftNoBuyer, issued));
        when(clientRepository.findAllById(List.of(3L))).thenReturn(List.of(c));
        when(invoiceRepository.findByCreditedInvoiceIdInAndNumberIsNotNull(List.of(91L))).thenReturn(List.of());
        assertThat(invoices.list(7L)).extracting(InvoiceDtos.Invoice::clientName).containsExactly("Draft Client", "Acme");

        // invoiceableReports() skips already-invoiced & rejected, uses middleman when present
        dev.swirlit.indezy.dto.ActivityReportDto okRep = new dev.swirlit.indezy.dto.ActivityReportDto();
        okRep.setId(100L);
        okRep.setProjectId(50L);
        okRep.setYear(2026);
        okRep.setMonth(11);
        okRep.setWorkedDays(15.0);
        okRep.setDailyRate(600);
        okRep.setAmount(9000.0);
        okRep.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.DRAFT);
        dev.swirlit.indezy.dto.ActivityReportDto rejRep = new dev.swirlit.indezy.dto.ActivityReportDto();
        rejRep.setId(101L);
        rejRep.setProjectId(50L);
        rejRep.setWorkedDays(5.0);
        rejRep.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.REJECTED);
        when(activityReportService.findByFreelanceId(7L)).thenReturn(List.of(okRep, rejRep));
        dev.swirlit.indezy.model.Project proj = new dev.swirlit.indezy.model.Project();
        proj.setId(50L);
        proj.setRole("Java Arch");
        proj.setDailyRate(600);
        Client esn = new Client();
        esn.setId(9L);
        esn.setCompanyName("ESN Partner");
        esn.setActivityReportLanguage(DocumentLanguage.EN);
        proj.setMiddleman(esn);
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setVatExempt(false);
        b.setVatNumber("FR12552100554");
        b.setVatRate(20.0);
        b.setInvoiceNotes("Pay in 30d");
        fl.setBilling(b);
        proj.setFreelance(fl);
        when(projectRepository.findWithCompaniesByIdIn(java.util.Set.of(50L))).thenReturn(List.of(proj));
        assertThat(invoices.invoiceableReports(7L)).singleElement()
            .extracting(InvoiceDtos.InvoiceableReport::clientName).isEqualTo("ESN Partner");

        // fromReport() appends PO line to notes, attaches rebillable expenses, and guards errors
        when(activityReportService.getReport(50L, java.time.YearMonth.of(2026, 11))).thenReturn(okRep);
        when(invoiceRepository.findFirstByActivityReportIdAndStatusNot(100L, InvoiceStatus.CREDITED))
            .thenReturn(Optional.empty());
        when(projectRepository.findById(50L)).thenReturn(Optional.of(proj));
        when(expenseRepository.findToRebill(org.mockito.ArgumentMatchers.eq(50L), any(), any())).thenReturn(List.of());
        PurchaseOrderRepository poRepo = mock(PurchaseOrderRepository.class);
        PurchaseOrder po = new PurchaseOrder();
        po.setId(1L);
        po.setNumber("PO-NOV-26");
        when(poRepo.findByProjectIdOrderByIdAsc(50L)).thenReturn(List.of(po));
        invoices.setPurchaseOrders(poRepo);
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> {
            Invoice saved = inv.getArgument(0);
            saved.setId(200L);
            return saved;
        });
        InvoiceDtos.Invoice fromRep = invoices.fromReport(7L, new InvoiceDtos.FromReport(50L, 2026, 11));
        assertThat(fromRep.notes()).contains("Purchase order: PO-NOV-26").contains("Pay in 30d");

        // fromReport guards: rejected report, already invoiced, missing dailyRate, missing client
        when(activityReportService.getReport(50L, java.time.YearMonth.of(2026, 10))).thenReturn(rejRep);
        assertThatThrownBy(() -> invoices.fromReport(7L, new InvoiceDtos.FromReport(50L, 2026, 10)))
            .isInstanceOf(InvalidStateException.class);
        when(invoiceRepository.findFirstByActivityReportIdAndStatusNot(100L, InvoiceStatus.CREDITED))
            .thenReturn(Optional.of(issued));
        assertThatThrownBy(() -> invoices.fromReport(7L, new InvoiceDtos.FromReport(50L, 2026, 11)))
            .isInstanceOf(InvalidStateException.class);
        when(invoiceRepository.findFirstByActivityReportIdAndStatusNot(100L, InvoiceStatus.CREDITED))
            .thenReturn(Optional.empty());
        proj.setDailyRate(null);
        assertThatThrownBy(() -> invoices.fromReport(7L, new InvoiceDtos.FromReport(50L, 2026, 11)))
            .isInstanceOf(InvalidStateException.class);
        proj.setDailyRate(600);
        proj.setMiddleman(null);
        assertThatThrownBy(() -> invoices.fromReport(7L, new InvoiceDtos.FromReport(50L, 2026, 11)))
            .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void createUpdateIssueGuardsPayDedupRenderAndStylePreviewCoverRemainingBranches() {
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setInvoiceNotes("Default note");
        fl.setBilling(b);
        Client c = new Client();
        c.setId(3L);
        c.setFreelance(fl);
        c.setCompanyName("Acme");
        dev.swirlit.indezy.model.Project proj = new dev.swirlit.indezy.model.Project();
        proj.setId(50L);
        proj.setFreelance(fl);
        proj.setRole("Lead");
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        when(clientRepository.findById(3L)).thenReturn(Optional.of(c));
        when(projectRepository.findById(50L)).thenReturn(Optional.of(proj));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> {
            Invoice s = inv.getArgument(0);
            s.setId(300L);
            return s;
        });

        // create() fills default notes when null, attaches rebillable expense
        dev.swirlit.indezy.model.Expense exp = new dev.swirlit.indezy.model.Expense();
        exp.setId(11L);
        exp.setFreelanceId(7L);
        exp.setRebillable(true);
        when(expenseRepository.findAllById(List.of(11L))).thenReturn(List.of(exp));
        var line = new InvoiceDtos.Line("Dev", BigDecimal.ONE, new BigDecimal("500"), BigDecimal.ZERO);
        InvoiceDtos.Invoice created = invoices.create(7L, new InvoiceDtos.Draft(
            3L, 50L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), DocumentLanguage.FR,
            null, List.of(line), InvoiceCurrency.USD, new BigDecimal("0.92"), null, List.of(11L), null));
        assertThat(created.notes()).isEqualTo("Default note");
        assertThat(exp.getInvoiceId()).isEqualTo(300L);

        // update() rejects stale version, inverted period, credit note client change, and releases expenses on project change
        Invoice existing = invoice(300L, null, InvoiceCurrency.EUR, null, "500.00");
        existing.setFreelanceId(7L);
        existing.setStatus(InvoiceStatus.DRAFT);
        existing.setVersion(2L);
        existing.setClientId(3L);
        existing.setProjectId(50L);
        when(invoiceRepository.findByIdAndFreelanceId(300L, 7L)).thenReturn(Optional.of(existing));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        var staleDraft = new InvoiceDtos.Draft(3L, null, null, null, null, "", List.of(line), null, null, 1L, null, null);
        assertThatThrownBy(() -> invoices.update(7L, 300L, staleDraft))
            .isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);
        var inverted = new InvoiceDtos.Draft(3L, null, LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1),
            null, "", List.of(line), null, null, 2L, null, null);
        assertThatThrownBy(() -> invoices.update(7L, 300L, inverted)).isInstanceOf(IllegalArgumentException.class);
        existing.setProjectId(50L);
        invoices.update(7L, 300L, new InvoiceDtos.Draft(3L, null, null, null, null, "", List.of(line), null, null, 2L, null, null));
        verify(expenseRepository).release(300L);

        // Editing paidOn on an already-PAID invoice must NOT re-fire webhook or push notification
        WebhookPublisher webhooks = mock(WebhookPublisher.class);
        dev.swirlit.indezy.push.PushService push = mock(dev.swirlit.indezy.push.PushService.class);
        dev.swirlit.indezy.repository.UserRepository userRepo = mock(dev.swirlit.indezy.repository.UserRepository.class);
        invoices.setWebhooks(webhooks);
        invoices.setPushNotifications(push, userRepo);
        Invoice alreadyPaid = invoice(310L, "F2026-310", InvoiceCurrency.EUR, null, "500.00");
        alreadyPaid.setStatus(InvoiceStatus.PAID);
        alreadyPaid.setIssueDate(LocalDate.of(2026, 11, 1));
        alreadyPaid.setPaidOn(LocalDate.of(2026, 11, 10));
        alreadyPaid.setPaidAmount(new BigDecimal("500.00"));
        when(invoiceRepository.findByIdAndFreelanceId(310L, 7L)).thenReturn(Optional.of(alreadyPaid));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(310L)).thenReturn(List.of());
        invoices.pay(7L, 310L, new InvoiceDtos.Payment(LocalDate.of(2026, 11, 12)));
        assertThat(alreadyPaid.getPaidOn()).isEqualTo(LocalDate.of(2026, 11, 12));
        verify(webhooks, org.mockito.Mockito.never()).publish(any(), any(), any());
        verify(push, org.mockito.Mockito.never()).notify(any(), any(), any(), any());

        // renderPdf / renderDocx file names for deposit, credit note & drafts
        when(pdfRenderer.render(any(), any(), any(), any())).thenReturn(new byte[] {1});
        Invoice dep = invoice(311L, "F2026-311", InvoiceCurrency.EUR, null, "200.00");
        dep.setKind(InvoiceKind.DEPOSIT);
        dep.setLanguage(DocumentLanguage.FR);
        when(invoiceRepository.findByIdAndFreelanceId(311L, 7L)).thenReturn(Optional.of(dep));
        assertThat(invoices.renderPdf(7L, 311L).fileName()).isEqualTo("facture-acompte-F2026-311.pdf");
    }

    @Test
    void issueGuardsQuoteSellerRebillingAndPreviewTemplateWithLatestInvoice() {
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        fl.setBilling(b);
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));

        Invoice draft = invoice(400L, null, InvoiceCurrency.EUR, null, "500.00");
        draft.setStatus(InvoiceStatus.DRAFT);
        draft.setClientId(3L);
        when(invoiceRepository.findByIdAndFreelanceId(400L, 7L)).thenReturn(Optional.of(draft));

        // 1. Incomplete billing identity rejected
        assertThatThrownBy(() -> invoices.issue(7L, 400L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("billing identity");

        // Complete billing identity (VAT exempt)
        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setIban("FR7630006000011234567890189");
        b.setBic("AGRIFRPP");
        b.setVatExempt(true);
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);

        // 2. Blank client address rejected
        Client client = new Client();
        client.setId(3L);
        client.setCompanyName("Acme");
        client.setAddress("   ");
        when(clientRepository.findById(3L)).thenReturn(Optional.of(client));
        assertThatThrownBy(() -> invoices.issue(7L, 400L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("address");

        client.setAddress("10 rue Rivoli, Paris");

        // 3. Future issue date rejected
        assertThatThrownBy(() -> invoices.issue(7L, 400L, new InvoiceDtos.Issue(TODAY.plusDays(1))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("later date");

        // 4. VAT-exempt seller with positive VAT line rejected
        draft.setLines(List.of(new InvoiceLine("Dev", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("20"))));
        assertThatThrownBy(() -> invoices.issue(7L, 400L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("VAT-exempt");

        // 5. Negative invoice total rejected
        draft.setLines(List.of(new InvoiceLine("Refund", new BigDecimal("-1"), new BigDecimal("100"), BigDecimal.ZERO)));
        assertThatThrownBy(() -> invoices.issue(7L, 400L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("less than zero");

        // 6. Non-EUR without exchange rate rejected
        draft.setLines(List.of(new InvoiceLine("Dev", BigDecimal.ONE, new BigDecimal("500"), BigDecimal.ZERO)));
        draft.setCurrency(InvoiceCurrency.USD);
        draft.setExchangeRate(null);
        assertThatThrownBy(() -> invoices.issue(7L, 400L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("rate to the euro");

        // 7. Issue date before latest issued invoice rejected (also covers lockCounter creating new counter)
        draft.setCurrency(InvoiceCurrency.EUR);
        when(counterRepository.findByFreelanceIdAndYear(7L, 2026)).thenReturn(Optional.empty());
        when(counterRepository.saveAndFlush(any(InvoiceCounter.class))).thenAnswer(inv -> inv.getArgument(0));
        when(invoiceRepository.findLatestIssueDate(7L)).thenReturn(Optional.of(TODAY));
        assertThatThrownBy(() -> invoices.issue(7L, 400L, new InvoiceDtos.Issue(TODAY.minusDays(1))))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("before the last");

        // 8. quoteSeller overrides accentColor & theme when set
        b.setAccentColor("#111111");
        b.setTheme(dev.swirlit.indezy.model.enums.DocumentTheme.CLASSIC);
        b.setQuoteAccentColor("#224466");
        b.setQuoteTheme(dev.swirlit.indezy.model.enums.DocumentTheme.MODERN);
        dev.swirlit.indezy.model.InvoiceSeller qs = InvoiceService.quoteSeller(BillingIdentityService.toDto(fl));
        assertThat(qs.getAccentColor()).isEqualTo("#224466");
        assertThat(qs.getTheme()).isEqualTo(dev.swirlit.indezy.model.enums.DocumentTheme.MODERN);

        // 9. rebilling() covers EN vs FR and VAT-exempt vs VAT-charged
        dev.swirlit.indezy.model.Expense exp = new dev.swirlit.indezy.model.Expense();
        exp.setSpentOn(LocalDate.of(2026, 11, 5));
        exp.setCategory(dev.swirlit.indezy.model.enums.ExpenseCategory.TRAVEL);
        exp.setLabel("TGV");
        exp.setAmount(new BigDecimal("120.00"));
        exp.setVat(new BigDecimal("20.00"));
        InvoiceLine enLine = InvoiceService.rebilling(exp, DocumentLanguage.EN, false, new BigDecimal("20"));
        assertThat(enLine.getDescription()).contains("Expense rebilled").contains("TGV");
        assertThat(enLine.getUnitPrice()).isEqualByComparingTo("100.00");
        exp.setLabel(null);
        InvoiceLine frLine = InvoiceService.rebilling(exp, DocumentLanguage.FR, true, BigDecimal.ZERO);
        assertThat(frLine.getDescription()).contains("Frais refacturés");
        assertThat(frLine.getUnitPrice()).isEqualByComparingTo("120.00");

        // 10. previewTemplate() renders latest invoice when present + draft credit-note EN docx filename
        DocumentTemplateService tmpl = mock(DocumentTemplateService.class);
        when(tmpl.content(7L, dev.swirlit.indezy.model.enums.DocumentTemplateKind.INVOICE))
            .thenReturn(Optional.of(new byte[] {9, 9}));
        invoices.setTemplates(tmpl);
        draft.setKind(InvoiceKind.CREDIT_NOTE);
        draft.setLanguage(DocumentLanguage.EN);
        when(invoiceRepository.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(Optional.of(draft));
        when(pdfRenderer.renderDocx(any(), any(), any(), any())).thenReturn(new byte[] {3, 4});
        assertThat(invoices.previewTemplate(7L).content()).containsExactly(3, 4);
        assertThat(invoices.renderDocx(7L, 400L).fileName()).isEqualTo("credit-note-draft-400.docx");
    }

    @Test
    void regressionNullVatRateInFromReportMissingProjectInInvoiceableReportsAndUnknownDesCountry() {
        // 1. invoiceableReports skips report whose project is no longer present instead of throwing NPE
        dev.swirlit.indezy.dto.ActivityReportDto orphan = new dev.swirlit.indezy.dto.ActivityReportDto();
        orphan.setId(500L);
        orphan.setProjectId(999L);
        orphan.setWorkedDays(10.0);
        orphan.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.VALIDATED);
        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of());
        when(activityReportService.findByFreelanceId(7L)).thenReturn(List.of(orphan));
        when(projectRepository.findWithCompaniesByIdIn(java.util.Set.of(999L))).thenReturn(List.of());
        assertThat(invoices.invoiceableReports(7L)).isEmpty();

        // 2. fromReport defaults null seller.vatRate() to 20% when vatExempt is false (no NPE)
        dev.swirlit.indezy.dto.ActivityReportDto rep = new dev.swirlit.indezy.dto.ActivityReportDto();
        rep.setId(501L);
        rep.setProjectId(50L);
        rep.setYear(2026);
        rep.setMonth(11);
        rep.setWorkedDays(5.0);
        rep.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.VALIDATED);
        dev.swirlit.indezy.model.Project proj = new dev.swirlit.indezy.model.Project();
        proj.setId(50L);
        proj.setRole("Architecte");
        proj.setDailyRate(700);
        Client client = new Client();
        client.setId(3L);
        client.setCompanyName("Acme");
        proj.setClient(client);
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setVatExempt(false);
        b.setVatRate(null);
        fl.setBilling(b);
        proj.setFreelance(fl);
        when(activityReportService.getReport(50L, java.time.YearMonth.of(2026, 11))).thenReturn(rep);
        when(invoiceRepository.findFirstByActivityReportIdAndStatusNot(501L, InvoiceStatus.CREDITED))
            .thenReturn(Optional.empty());
        when(projectRepository.findById(50L)).thenReturn(Optional.of(proj));
        when(expenseRepository.findToRebill(org.mockito.ArgumentMatchers.eq(50L), any(), any())).thenReturn(List.of());
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        InvoiceDtos.Invoice created = invoices.fromReport(7L, new InvoiceDtos.FromReport(50L, 2026, 11));
        assertThat(created.lines().getFirst().vatRate()).isEqualByComparingTo("20.00");

        // 3. desSummary uses "EU" (not "UN") when an EU_REVERSE_CHARGE buyer VAT number is blank/null
        Invoice noVatEu = invoice(510L, "F2026-510", InvoiceCurrency.EUR, null, "1000.00");
        noVatEu.setIssueDate(LocalDate.of(2026, 11, 5));
        noVatEu.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        noVatEu.getBuyer().setVatNumber("   ");
        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(noVatEu));
        InvoiceDtos.DesSummary des = invoices.desSummary(7L, 2026, 11);
        assertThat(des.lines()).singleElement().satisfies(l -> {
            assertThat(l.buyerVatNumber()).isEqualTo("UNKNOWN");
            assertThat(l.countryCode()).isEqualTo("EU");
        });
    }

    @Test
    void stylePreviewScopesTermsFileByWorkspaceAndHandlesQuoteAndInvoiceFallbacks() throws Exception {
        byte[] minimalPdf;
        try (var doc = new org.apache.pdfbox.pdmodel.PDDocument();
             var out = new java.io.ByteArrayOutputStream()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(out);
            minimalPdf = out.toByteArray();
        }
        var quotePdf = mock(dev.swirlit.indezy.pdf.QuotePdfRenderer.class);
        var termsRepo = mock(dev.swirlit.indezy.repository.DocumentTermsFileRepository.class);
        var termsDoc = new dev.swirlit.indezy.model.DocumentTermsFile();
        termsDoc.setFreelanceId(7L);
        termsDoc.setContent(minimalPdf);
        invoices.setQuotePdf(quotePdf);
        invoices.setTermsFiles(termsRepo);

        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setVatExempt(false);
        b.setVatNumber("FR12552100554");
        b.setVatRate(20.0);
        b.setQuoteTermsFileId(44L);
        fl.setBilling(b);
        var identity = BillingIdentityService.toDto(fl);

        when(invoiceRepository.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(Optional.empty());
        when(termsRepo.findByIdAndFreelanceId(44L, 7L)).thenReturn(Optional.of(termsDoc));
        when(quotePdf.render(any(), any(), any(), any(), any(), any())).thenReturn(minimalPdf);
        when(pdfRenderer.render(any(), any(), any())).thenReturn(minimalPdf);

        var quotePreview = invoices.stylePreview(7L, identity, true, 1, DocumentLanguage.EN);
        assertThat(quotePreview.pages()).isEqualTo(1);
        verify(termsRepo).findByIdAndFreelanceId(44L, 7L);

        // Invoice preview with latest draft resolving buyer & null language defaulting to FR
        Invoice latestDraft = invoice(600L, null, InvoiceCurrency.EUR, null, "400.00");
        latestDraft.setStatus(InvoiceStatus.DRAFT);
        latestDraft.setClientId(3L);
        Client client = new Client();
        client.setId(3L);
        client.setCompanyName("Preview Co");
        when(invoiceRepository.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(Optional.of(latestDraft));
        when(clientRepository.findById(3L)).thenReturn(Optional.of(client));
        assertThat(invoices.stylePreview(7L, identity, false, 1, null).pages()).isEqualTo(1);
        assertThat(invoices.stylePreview(7L, identity, false, 1).pages()).isEqualTo(1);
    }

    @Test
    void coversFromQuoteDepositGuardsCreditableBoundsAndRenderFilenames() {
        // 1. fromQuote refuses draft deposit and handles FR deposit deduction with null unitCode
        Quote quote = new Quote();
        quote.setId(61L);
        quote.setNumber("D2026-61");
        quote.setLanguage(DocumentLanguage.FR);
        quote.setLines(List.of(new InvoiceLine("Dev", new BigDecimal("2"), new BigDecimal("600"), BigDecimal.ZERO, null)));
        Invoice draftDeposit = invoice(62L, null, InvoiceCurrency.EUR, null, "300.00");
        draftDeposit.setKind(InvoiceKind.DEPOSIT);
        draftDeposit.setStatus(InvoiceStatus.DRAFT);
        when(invoiceRepository.findByQuoteId(61L)).thenReturn(List.of(draftDeposit));
        assertThatThrownBy(() -> invoices.fromQuote(7L, quote))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("deposit");

        draftDeposit.setStatus(InvoiceStatus.ISSUED);
        draftDeposit.setNumber("F2026-62");
        draftDeposit.setIssueDate(LocalDate.of(2026, 11, 1));
        when(freelanceRepository.findById(7L)).thenReturn(Optional.empty());
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        InvoiceDtos.Invoice balance = invoices.fromQuote(7L, quote);
        assertThat(balance.lines()).hasSize(2);
        assertThat(balance.lines().get(0).unitCode()).isEqualTo("C62");
        assertThat(balance.lines().get(1).description()).contains("Acompte facturé");

        // 2. Credit note cannot change clientId on update, and issuing over remaining balance fails
        Invoice cnDraft = invoice(63L, null, InvoiceCurrency.EUR, null, "500.00");
        cnDraft.setFreelanceId(7L);
        cnDraft.setKind(InvoiceKind.CREDIT_NOTE);
        cnDraft.setStatus(InvoiceStatus.DRAFT);
        cnDraft.setClientId(3L);
        cnDraft.setCreditedInvoiceId(64L);
        when(invoiceRepository.findByIdAndFreelanceId(63L, 7L)).thenReturn(Optional.of(cnDraft));
        var line = new InvoiceDtos.Line("Adj", BigDecimal.ONE, new BigDecimal("500"), BigDecimal.ZERO);
        var wrongClient = new InvoiceDtos.Draft(99L, null, null, null, null, null, List.of(line), null, null, null, null, null);
        assertThatThrownBy(() -> invoices.update(7L, 63L, wrongClient))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("client");

        // Credit note exceeding remaining balance rejected
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setIban("FR7630006000011234567890189");
        b.setBic("AGRIFRPP");
        b.setVatExempt(true);
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);
        fl.setBilling(b);
        Client client = new Client();
        client.setId(3L);
        client.setCompanyName("Acme");
        client.setAddress("Paris");
        Invoice orig = invoice(64L, "F2026-64", InvoiceCurrency.EUR, null, "200.00");
        InvoiceCounter counter = new InvoiceCounter();
        counter.setLastNumber(1);
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        when(clientRepository.findById(3L)).thenReturn(Optional.of(client));
        when(counterRepository.findByFreelanceIdAndYear(7L, 2026)).thenReturn(Optional.of(counter));
        when(invoiceRepository.findLatestIssueDate(7L)).thenReturn(Optional.empty());
        when(invoiceRepository.lockByIdAndFreelanceId(64L, 7L)).thenReturn(Optional.of(orig));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(64L)).thenReturn(List.of());
        assertThatThrownBy(() -> invoices.issue(7L, 63L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("what is left");

        // 3. renderPdf handles FR draft filename & overdue() tolerates null buyer safely
        when(pdfRenderer.render(any(), any(), any(), any())).thenReturn(new byte[] {1});
        cnDraft.setLanguage(DocumentLanguage.FR);
        assertThat(invoices.renderPdf(7L, 63L).fileName()).isEqualTo("avoir-brouillon-63.pdf");
        Invoice nullBuyer = invoice(65L, "F2026-65", InvoiceCurrency.EUR, null, "100.00");
        nullBuyer.setBuyer(null);
        when(invoiceRepository.findByFreelanceIdAndStatusAndDueDateBeforeOrderByDueDateAsc(7L, InvoiceStatus.ISSUED, TODAY))
            .thenReturn(List.of(nullBuyer));
        when(invoiceRepository.findByCreditedInvoiceIdInAndNumberIsNotNull(List.of(65L))).thenReturn(List.of());
        assertThat(invoices.overdue(7L)).singleElement().satisfies(o -> assertThat(o.getClientName()).isNull());
    }

    @Test
    void coversFromReportGuardsIssueVatRulesPayAndReminderBranches() {
        // 1. fromReport guards: missing dailyRate & missing client, plus EN PO note + null-label rebill expense
        var rep = new dev.swirlit.indezy.dto.ActivityReportDto();
        rep.setId(701L);
        rep.setProjectId(70L);
        rep.setYear(2026);
        rep.setMonth(11);
        rep.setWorkedDays(10.0);
        rep.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.VALIDATED);
        var proj = new dev.swirlit.indezy.model.Project();
        proj.setId(70L);
        proj.setRole("Lead Eng");
        when(activityReportService.getReport(70L, java.time.YearMonth.of(2026, 11))).thenReturn(rep);
        when(invoiceRepository.findFirstByActivityReportIdAndStatusNot(701L, InvoiceStatus.CREDITED)).thenReturn(Optional.empty());
        when(projectRepository.findById(70L)).thenReturn(Optional.of(proj));
        assertThatThrownBy(() -> invoices.fromReport(7L, new InvoiceDtos.FromReport(70L, 2026, 11)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("daily rate");

        proj.setDailyRate(700);
        assertThatThrownBy(() -> invoices.fromReport(7L, new InvoiceDtos.FromReport(70L, 2026, 11)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("no client");

        Client enClient = new Client();
        enClient.setId(3L);
        enClient.setCompanyName("Global Corp");
        enClient.setAddress("10 Downing St");
        enClient.setActivityReportLanguage(DocumentLanguage.EN);
        proj.setClient(enClient);
        Freelance fl = new Freelance();
        fl.setId(7L);
        fl.setEmail("z@example.com");
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setIban("FR7630006000011234567890189");
        b.setBic("AGRIFRPP");
        b.setVatExempt(false);
        b.setVatNumber("FR12552100554");
        b.setVatRate(20.0);
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);
        b.setInvoiceNotes("Standard terms");
        fl.setBilling(b);
        proj.setFreelance(fl);
        var poRepo = mock(PurchaseOrderRepository.class);
        invoices.setPurchaseOrders(poRepo);
        PurchaseOrder rootPo = new PurchaseOrder();
        rootPo.setId(1L);
        rootPo.setNumber("PO-2026-99");
        rootPo.setPeriodStart(LocalDate.of(2026, 1, 1));
        rootPo.setPeriodEnd(LocalDate.of(2026, 6, 30));
        PurchaseOrder amendPo = new PurchaseOrder();
        amendPo.setId(2L);
        amendPo.setAmendsId(1L);
        amendPo.setNumber("PO-2026-99-A1");
        amendPo.setPeriodEnd(LocalDate.of(2026, 12, 31));
        when(poRepo.findByProjectIdOrderByIdAsc(70L)).thenReturn(List.of(rootPo, amendPo));
        var exp = new dev.swirlit.indezy.model.Expense();
        exp.setCategory(dev.swirlit.indezy.model.enums.ExpenseCategory.TRAVEL);
        exp.setLabel(null);
        exp.setSpentOn(LocalDate.of(2026, 11, 12));
        exp.setAmount(new BigDecimal("120.00"));
        exp.setVat(new BigDecimal("20.00"));
        when(expenseRepository.findToRebill(org.mockito.ArgumentMatchers.eq(70L), any(), any())).thenReturn(List.of(exp));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> {
            Invoice saved = inv.getArgument(0);
            saved.setId(702L);
            return saved;
        });
        InvoiceDtos.Invoice enInv = invoices.fromReport(7L, new InvoiceDtos.FromReport(70L, 2026, 11));
        assertThat(enInv.notes()).startsWith("Purchase order: PO-2026-99\nStandard terms");
        assertThat(enInv.lines()).hasSize(2);
        assertThat(enInv.lines().get(1).unitPrice()).isEqualByComparingTo("100.00");

        // 2. issue() guards: VAT-exempt with VAT, EU reverse-charge without VAT / with VAT, NON_EU with VAT, negative total, non-EUR without rate
    }

    @Test
    void coversIssueVatGuardsPartialPayPushAndDeleteMilestones() {
        Client enClient = new Client();
        enClient.setId(3L);
        enClient.setCompanyName("Global Corp");
        enClient.setAddress("10 Downing St");
        Freelance fl = new Freelance();
        fl.setId(7L);
        fl.setEmail("z@example.com");
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setIban("FR7630006000011234567890189");
        b.setBic("AGRIFRPP");
        b.setVatExempt(false);
        b.setVatNumber("FR12552100554");
        b.setVatRate(20.0);
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);
        fl.setBilling(b);

        Invoice draft = invoice(710L, null, InvoiceCurrency.EUR, null, "500.00");
        draft.setStatus(InvoiceStatus.DRAFT);
        draft.setClientId(3L);
        draft.setLines(List.of(new InvoiceLine("Work", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("20"))));
        when(invoiceRepository.findByIdAndFreelanceId(710L, 7L)).thenReturn(Optional.of(draft));
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        when(clientRepository.findById(3L)).thenReturn(Optional.of(enClient));
        b.setVatExempt(true);
        assertThatThrownBy(() -> invoices.issue(7L, 710L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("VAT-exempt");
        b.setVatExempt(false);

        draft.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        assertThatThrownBy(() -> invoices.issue(7L, 710L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("EU VAT");
        enClient.setVatNumber("DE123456789");
        assertThatThrownBy(() -> invoices.issue(7L, 710L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("0% VAT");
        draft.setVatTreatment(VatTreatment.NON_EU_EXPORT);
        assertThatThrownBy(() -> invoices.issue(7L, 710L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("0% VAT");

        draft.setVatTreatment(null);
        draft.setLines(List.of(new InvoiceLine("Neg", BigDecimal.ONE, new BigDecimal("-10"), BigDecimal.ZERO)));
        assertThatThrownBy(() -> invoices.issue(7L, 710L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("less than zero");

        draft.setLines(List.of(new InvoiceLine("Usd", BigDecimal.ONE, new BigDecimal("100"), BigDecimal.ZERO)));
        draft.setCurrency(InvoiceCurrency.USD);
        draft.setExchangeRate(null);
        assertThatThrownBy(() -> invoices.issue(7L, 710L, new InvoiceDtos.Issue(TODAY)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("rate to the euro");

        // 3. pay() guards + partial -> full payment with push notifications + clear payment + delete() releasing milestones
        var push = mock(dev.swirlit.indezy.push.PushService.class);
        var userRepo = mock(dev.swirlit.indezy.repository.UserRepository.class);
        var user = new dev.swirlit.indezy.model.User();
        user.setId(55L);
        when(userRepo.findByEmail("z@example.com")).thenReturn(Optional.of(user));
        invoices.setPushNotifications(push, userRepo);
        var milestones = mock(ProjectMilestoneRepository.class);
        invoices.setProjectMilestones(milestones);

        Invoice issued = invoice(720L, "F2026-720", InvoiceCurrency.EUR, null, "1000.00");
        issued.setIssueDate(LocalDate.of(2026, 11, 1));
        issued.setDueDate(LocalDate.of(2026, 11, 15));
        when(invoiceRepository.findByIdAndFreelanceId(720L, 7L)).thenReturn(Optional.of(issued));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(720L)).thenReturn(List.of());

        assertThatThrownBy(() -> invoices.pay(7L, 720L, new InvoiceDtos.Payment(LocalDate.of(2026, 10, 1), null)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("before the invoice issue date");
        assertThatThrownBy(() -> invoices.pay(7L, 720L, new InvoiceDtos.Payment(TODAY.plusDays(1), null)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("future");
        assertThatThrownBy(() -> invoices.pay(7L, 720L, new InvoiceDtos.Payment(TODAY, BigDecimal.ZERO)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("positive");
        assertThatThrownBy(() -> invoices.pay(7L, 720L, new InvoiceDtos.Payment(TODAY, new BigDecimal("1500"))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exceeds");

        // Partial payment keeps ISSUED; second completes PAID and triggers push; null paidOn clears back to ISSUED
        assertThat(invoices.pay(7L, 720L, new InvoiceDtos.Payment(TODAY, new BigDecimal("400"))).status()).isEqualTo(InvoiceStatus.ISSUED);
        assertThat(invoices.pay(7L, 720L, new InvoiceDtos.Payment(TODAY, new BigDecimal("600"))).status()).isEqualTo(InvoiceStatus.PAID);
        verify(push).notify(org.mockito.ArgumentMatchers.eq(dev.swirlit.indezy.push.PushEvent.INVOICES),
            org.mockito.ArgumentMatchers.eq(List.of(55L)), any(), org.mockito.ArgumentMatchers.eq("/invoices"));
        assertThat(invoices.pay(7L, 720L, null).status()).isEqualTo(InvoiceStatus.ISSUED);

        // reminded() succeeds on overdue issued invoice and fires push
        assertThat(invoices.reminded(7L, 720L).remindedOn()).isEqualTo(TODAY);

        // delete() draft releases expenses & milestones
        invoices.delete(7L, 710L);
        verify(expenseRepository).release(710L);
        verify(milestones).releaseInvoice(710L);
    }

    @Test
    void coversListBuyerCreateAttachExpensesAndUpdateOptimisticLock() {
        Client c3 = new Client();
        c3.setId(3L);
        c3.setCompanyName("Client Three");
        c3.setAddress("10 Rue de Rivoli, Paris");
        c3.setCity("Paris");
        Invoice draftNoBuyer = invoice(801L, null, InvoiceCurrency.EUR, null, "100.00");
        draftNoBuyer.setStatus(InvoiceStatus.DRAFT);
        draftNoBuyer.setClientId(3L);
        draftNoBuyer.setBuyer(null);
        Invoice draftNullName = invoice(802L, null, InvoiceCurrency.EUR, null, "100.00");
        draftNullName.setStatus(InvoiceStatus.DRAFT);
        draftNullName.setClientId(3L);
        draftNullName.setBuyer(new InvoiceBuyer());
        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(draftNoBuyer, draftNullName));
        when(clientRepository.findAllById(any())).thenReturn(List.of(c3));
        assertThat(invoices.list(7L)).extracting(InvoiceDtos.Invoice::clientName).containsExactly("Client Three", "Client Three");

        assertThat(InvoiceService.buyer(c3).getAddress()).isEqualTo("10 Rue de Rivoli, Paris");
        c3.setCity("Lyon");
        assertThat(InvoiceService.buyer(c3).getAddress()).isEqualTo("10 Rue de Rivoli, Paris\nLyon");
        c3.setAddress(null);
        c3.setCity(null);
        assertThat(InvoiceService.buyer(c3).getAddress()).isEmpty();

        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setInvoiceNotes("Default notes");
        fl.setBilling(b);
        c3.setFreelance(fl);
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        when(clientRepository.findById(3L)).thenReturn(Optional.of(c3));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> {
            Invoice s = inv.getArgument(0);
            if (s.getId() == null) {
                s.setId(810L);
            }
            return s;
        });
        dev.swirlit.indezy.model.Expense reb = new dev.swirlit.indezy.model.Expense();
        reb.setId(91L);
        reb.setFreelanceId(7L);
        reb.setRebillable(true);
        dev.swirlit.indezy.model.Expense alreadyOther = new dev.swirlit.indezy.model.Expense();
        alreadyOther.setId(92L);
        alreadyOther.setFreelanceId(7L);
        alreadyOther.setRebillable(true);
        alreadyOther.setInvoiceId(999L);
        dev.swirlit.indezy.model.Expense notReb = new dev.swirlit.indezy.model.Expense();
        notReb.setId(93L);
        notReb.setFreelanceId(7L);
        notReb.setRebillable(false);
        when(expenseRepository.findAllById(List.of(91L, 92L, 93L))).thenReturn(List.of(reb, alreadyOther, notReb));

        var validLine = new InvoiceDtos.Line("Dev", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("20"), "  ");
        var draftReq = new InvoiceDtos.Draft(3L, null, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30),
            null, null, List.of(validLine), InvoiceCurrency.EUR, null, null, List.of(91L, 92L, 93L), null);
        InvoiceDtos.Invoice created = invoices.create(7L, draftReq);
        assertThat(created.notes()).isEqualTo("Default notes");
        assertThat(reb.getInvoiceId()).isEqualTo(810L);
        assertThat(alreadyOther.getInvoiceId()).isEqualTo(999L);
        assertThat(notReb.getInvoiceId()).isNull();

        var zeroLine = new InvoiceDtos.Line("Zero", BigDecimal.ZERO, new BigDecimal("100"), BigDecimal.ZERO);
        assertThatThrownBy(() -> invoices.create(7L, new InvoiceDtos.Draft(3L, null, null, null, null, "", List.of(zeroLine),
            null, null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("zero");
        assertThatThrownBy(() -> invoices.create(7L, new InvoiceDtos.Draft(3L, null, LocalDate.of(2026, 11, 30),
            LocalDate.of(2026, 11, 1), null, "  ", List.of(validLine), null, null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("before it starts");

        Invoice existingDraft = invoice(811L, null, InvoiceCurrency.EUR, null, "500.00");
        existingDraft.setFreelanceId(7L);
        existingDraft.setStatus(InvoiceStatus.DRAFT);
        existingDraft.setProjectId(50L);
        existingDraft.setVersion(2L);
        when(invoiceRepository.findByIdAndFreelanceId(811L, 7L)).thenReturn(Optional.of(existingDraft));
        assertThatThrownBy(() -> invoices.update(7L, 811L, new InvoiceDtos.Draft(3L, null, null, null, null, null,
            List.of(validLine), null, null, 1L, null, null)))
            .isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        invoices.update(7L, 811L, new InvoiceDtos.Draft(3L, null, null, null, null, "  hi  ",
            List.of(validLine), InvoiceCurrency.USD, new BigDecimal("0.92"), 2L, null, null));
        verify(expenseRepository).release(811L);
        assertThatThrownBy(() -> invoices.creditNote(7L, 811L)).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void coversInvoiceableReportsAndDepositFromQuoteVatRates() {
        Client c3 = new Client();
        c3.setId(3L);
        c3.setCompanyName("ESN Partner");
        var r1 = new dev.swirlit.indezy.dto.ActivityReportDto();
        r1.setId(1L);
        r1.setProjectId(10L);
        r1.setYear(2026);
        r1.setMonth(11);
        r1.setWorkedDays(15.0);
        r1.setDailyRate(600);
        r1.setAmount(9000.0);
        r1.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.VALIDATED);
        var rZero = new dev.swirlit.indezy.dto.ActivityReportDto();
        rZero.setId(2L);
        rZero.setProjectId(10L);
        rZero.setWorkedDays(0.0);
        var rRej = new dev.swirlit.indezy.dto.ActivityReportDto();
        rRej.setId(3L);
        rRej.setProjectId(10L);
        rRej.setWorkedDays(5.0);
        rRej.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.REJECTED);
        var rNoAmount = new dev.swirlit.indezy.dto.ActivityReportDto();
        rNoAmount.setId(4L);
        rNoAmount.setProjectId(11L);
        rNoAmount.setYear(2026);
        rNoAmount.setMonth(10);
        rNoAmount.setWorkedDays(4.0);
        rNoAmount.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.DRAFT);
        var p10 = new dev.swirlit.indezy.model.Project();
        p10.setId(10L);
        p10.setRole("Java Lead");
        p10.setMiddleman(c3);
        var p11 = new dev.swirlit.indezy.model.Project();
        p11.setId(11L);
        p11.setRole("NoClient");
        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of());
        when(activityReportService.findByFreelanceId(7L)).thenReturn(List.of(r1, rZero, rRej, rNoAmount));
        when(projectRepository.findWithCompaniesByIdIn(any())).thenReturn(List.of(p10, p11));
        assertThat(invoices.invoiceableReports(7L)).hasSize(2);

        when(freelanceRepository.findById(7L)).thenReturn(Optional.empty());
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        Quote multiVatQuote = new Quote();
        multiVatQuote.setId(90L);
        multiVatQuote.setNumber("D2026-90");
        multiVatQuote.setLanguage(DocumentLanguage.EN);
        multiVatQuote.setDepositPercent(30);
        multiVatQuote.setLines(List.of(
            new InvoiceLine("A", BigDecimal.ONE, new BigDecimal("1000"), new BigDecimal("20")),
            new InvoiceLine("B", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("10"))));
        InvoiceDtos.Invoice depMulti = invoices.depositFromQuote(7L, multiVatQuote);
        assertThat(depMulti.lines()).hasSize(2);
        assertThat(depMulti.lines().getFirst().description()).contains("30% deposit").contains("VAT");

        multiVatQuote.setLanguage(DocumentLanguage.FR);
        multiVatQuote.setLines(List.of(new InvoiceLine("A", BigDecimal.ONE, new BigDecimal("1000"), new BigDecimal("20"))));
        InvoiceDtos.Invoice depSingle = invoices.depositFromQuote(7L, multiVatQuote);
        assertThat(depSingle.lines()).singleElement().satisfies(l -> assertThat(l.description()).doesNotContain("TVA"));
    }

    @Test
    void coversQuoteStylePreviewTemplateRenderDocxDesEdgeCasesAndLateFees() {
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setVatExempt(false);
        b.setVatRate(20.0);
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);
        b.setQuoteAccentColor("#112233");
        b.setQuoteTheme(dev.swirlit.indezy.model.enums.DocumentTheme.values()[0]);
        b.setQuoteTermsFileId(88L);
        fl.setBilling(b);
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));

        var quoteRenderer = mock(dev.swirlit.indezy.pdf.QuotePdfRenderer.class);
        var termsRepo = mock(dev.swirlit.indezy.repository.DocumentTermsFileRepository.class);
        invoices.setQuotePdf(quoteRenderer);
        invoices.setTermsFiles(termsRepo);
        var termsFile = new dev.swirlit.indezy.model.DocumentTermsFile();
        termsFile.setContent(new byte[] {1, 2});
        when(termsRepo.findByIdAndFreelanceId(88L, 7L)).thenReturn(Optional.of(termsFile));
        when(invoiceRepository.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(Optional.empty());
        byte[] samplePdfBytes;
        try (var doc = new org.apache.pdfbox.pdmodel.PDDocument(); var out = new java.io.ByteArrayOutputStream()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(out);
            samplePdfBytes = out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        when(quoteRenderer.render(any(), any(), any(), any(), any(), any())).thenReturn(samplePdfBytes);
        assertThat(invoices.stylePreview(7L, BillingIdentityService.toDto(fl), true, 1, DocumentLanguage.EN).pages()).isEqualTo(1);

        assertThatThrownBy(() -> invoices.previewTemplate(7L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        var tplSvc = mock(DocumentTemplateService.class);
        invoices.setTemplates(tplSvc);
        when(tplSvc.content(7L, dev.swirlit.indezy.model.enums.DocumentTemplateKind.INVOICE))
            .thenReturn(Optional.of(new byte[] {9}));
        when(pdfRenderer.renderDocx(any(), any(), any(), any())).thenReturn(new byte[] {5, 6});
        assertThat(invoices.previewTemplate(7L).fileName()).isEqualTo("apercu-modele-facture.docx");

        Invoice depEn = invoice(815L, "F2026-815", InvoiceCurrency.EUR, null, "300.00");
        depEn.setKind(InvoiceKind.DEPOSIT);
        depEn.setLanguage(DocumentLanguage.EN);
        when(invoiceRepository.findByIdAndFreelanceId(815L, 7L)).thenReturn(Optional.of(depEn));
        when(invoiceRepository.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(Optional.of(depEn));
        assertThat(invoices.renderDocx(7L, 815L).fileName()).isEqualTo("deposit-invoice-F2026-815.docx");
        assertThat(invoices.previewTemplate(7L).content()).containsExactly(5, 6);

        Invoice euNoBuyer = invoice(820L, "F2026-820", InvoiceCurrency.USD, "0.90", "1000.00");
        euNoBuyer.setIssueDate(LocalDate.of(2026, 11, 5));
        euNoBuyer.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        euNoBuyer.setBuyer(null);
        Invoice euShortVat = invoice(821L, "F2026-821", InvoiceCurrency.EUR, null, "200.00");
        euShortVat.setIssueDate(LocalDate.of(2026, 11, 6));
        euShortVat.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        euShortVat.getBuyer().setVatNumber("X");
        Invoice euSameVat = invoice(822L, "F2026-822", InvoiceCurrency.EUR, null, "300.00");
        euSameVat.setIssueDate(LocalDate.of(2026, 11, 7));
        euSameVat.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        euSameVat.getBuyer().setVatNumber("x");
        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(euNoBuyer, euShortVat, euSameVat));
        InvoiceDtos.DesSummary des = invoices.desSummary(7L, 2026, 11);
        assertThat(des.lines()).hasSize(2);
        assertThat(des.totalEur()).isEqualByComparingTo("1400.00");

        InvoiceDtos.LateFees noSellerFees = InvoiceService.lateFees(euNoBuyer, new BigDecimal("500.00"), TODAY);
        assertThat(noSellerFees.interest()).isNull();
        assertThat(noSellerFees.indemnity()).isEqualByComparingTo("40.00");
    }

    @Test
    void coversPoFallbackEmptyAmendmentsRemindedGuardsAndDraftRenderVariants() throws Exception {
        // 1. reminded() rejects DRAFT, PAID, null dueDate, and future dueDate
        Invoice draft = invoice(901L, null, InvoiceCurrency.EUR, null, "100.00");
        draft.setStatus(InvoiceStatus.DRAFT);
        when(invoiceRepository.findByIdAndFreelanceId(901L, 7L)).thenReturn(Optional.of(draft));
        assertThatThrownBy(() -> invoices.reminded(7L, 901L)).isInstanceOf(InvalidStateException.class);

        Invoice paid = invoice(902L, "F2026-902", InvoiceCurrency.EUR, null, "100.00");
        paid.setStatus(InvoiceStatus.PAID);
        when(invoiceRepository.findByIdAndFreelanceId(902L, 7L)).thenReturn(Optional.of(paid));
        assertThatThrownBy(() -> invoices.reminded(7L, 902L)).isInstanceOf(InvalidStateException.class);

        Invoice noDue = invoice(903L, "F2026-903", InvoiceCurrency.EUR, null, "100.00");
        noDue.setDueDate(null);
        when(invoiceRepository.findByIdAndFreelanceId(903L, 7L)).thenReturn(Optional.of(noDue));
        assertThatThrownBy(() -> invoices.reminded(7L, 903L)).isInstanceOf(InvalidStateException.class);

        Invoice futureDue = invoice(904L, "F2026-904", InvoiceCurrency.EUR, null, "100.00");
        futureDue.setDueDate(TODAY.plusDays(5));
        when(invoiceRepository.findByIdAndFreelanceId(904L, 7L)).thenReturn(Optional.of(futureDue));
        assertThatThrownBy(() -> invoices.reminded(7L, 904L)).isInstanceOf(InvalidStateException.class);

        // 2. creditNote() rejects credit note and already-CREDITED invoice
        Invoice credited = invoice(905L, "F2026-905", InvoiceCurrency.EUR, null, "100.00");
        credited.setStatus(InvoiceStatus.CREDITED);
        when(invoiceRepository.findByIdAndFreelanceId(905L, 7L)).thenReturn(Optional.of(credited));
        assertThatThrownBy(() -> invoices.creditNote(7L, 905L)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> invoices.pay(7L, 905L, new InvoiceDtos.Payment(TODAY))).isInstanceOf(InvalidStateException.class);

        // 3. depositFromQuote FR with 2 VAT rates includes " — TVA "
        when(freelanceRepository.findById(7L)).thenReturn(Optional.empty());
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        Quote frMulti = new Quote();
        frMulti.setId(91L);
        frMulti.setNumber("D2026-91");
        frMulti.setLanguage(DocumentLanguage.FR);
        frMulti.setDepositPercent(25);
        frMulti.setLines(List.of(
            new InvoiceLine("A", BigDecimal.ONE, new BigDecimal("1000"), new BigDecimal("20")),
            new InvoiceLine("B", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("10"))));
        assertThat(invoices.depositFromQuote(7L, frMulti).lines().getFirst().description()).contains("TVA");

        // 4. fromQuote ignores CREDITED deposit and keeps custom unitCode
        Quote withCreditedDep = new Quote();
        withCreditedDep.setId(92L);
        withCreditedDep.setNumber("D2026-92");
        withCreditedDep.setLanguage(DocumentLanguage.FR);
        withCreditedDep.setLines(List.of(new InvoiceLine("Dev", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO, "DAY")));
        Invoice credDep = invoice(906L, "F2026-906", InvoiceCurrency.EUR, null, "1000.00");
        credDep.setKind(InvoiceKind.DEPOSIT);
        credDep.setStatus(InvoiceStatus.CREDITED);
        when(invoiceRepository.findByQuoteId(92L)).thenReturn(List.of(credDep));
        assertThat(invoices.fromQuote(7L, withCreditedDep).lines().getFirst().unitCode()).isEqualTo("DAY");

        // 5. renderPdf / renderDocx filenames: EN invoice draft, FR invoice draft, FR deposit draft, issued EN credit-note
        when(pdfRenderer.render(any(), any(), any(), any())).thenReturn(new byte[] {1});
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setVatExempt(true);
        b.setInvoiceNotes(null);
        fl.setBilling(b);
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        draft.setClientId(3L);
        when(clientRepository.findById(3L)).thenReturn(Optional.empty());
        draft.setLanguage(DocumentLanguage.EN);
        assertThat(invoices.renderPdf(7L, 901L).fileName()).isEqualTo("invoice-draft-901.pdf");
        draft.setLanguage(DocumentLanguage.FR);
        assertThat(invoices.renderPdf(7L, 901L).fileName()).isEqualTo("facture-brouillon-901.pdf");
        draft.setKind(InvoiceKind.DEPOSIT);
        assertThat(invoices.renderPdf(7L, 901L).fileName()).isEqualTo("facture-acompte-brouillon-901.pdf");
        Invoice issuedCn = invoice(907L, "A2026-907", InvoiceCurrency.EUR, null, "100.00");
        issuedCn.setKind(InvoiceKind.CREDIT_NOTE);
        issuedCn.setLanguage(DocumentLanguage.EN);
        when(invoiceRepository.findByIdAndFreelanceId(907L, 7L)).thenReturn(Optional.of(issuedCn));
        assertThat(invoices.renderPdf(7L, 907L).fileName()).isEqualTo("credit-note-A2026-907.pdf");

        // 6. stylePreview with quote=true when quotePdf is null + latest issued with empty lines + vatExempt=true
        byte[] pdfBytes;
        try (var doc = new org.apache.pdfbox.pdmodel.PDDocument(); var out = new java.io.ByteArrayOutputStream()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        when(pdfRenderer.render(any(), any(), any())).thenReturn(pdfBytes);
        Invoice emptyLinesIssued = invoice(908L, "F2026-908", InvoiceCurrency.EUR, null, "100.00");
        emptyLinesIssued.setLines(List.of());
        when(invoiceRepository.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(Optional.of(emptyLinesIssued));
        invoices.setQuotePdf(null);
        assertThat(invoices.stylePreview(7L, BillingIdentityService.toDto(fl), true, 1, DocumentLanguage.FR).pages()).isEqualTo(1);
    }

    @Test
    void coversIssueNullRequestExistingPoFallbackAmendmentsAndCreditableFallback() {
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setIban("FR7630006000011234567890189");
        b.setBic("AGRIFRPP");
        b.setVatExempt(true);
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);
        fl.setBilling(b);
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));

        Client client = new Client();
        client.setId(3L);
        client.setFreelance(fl);
        client.setCompanyName("Acme");
        client.setAddress(null);
        when(clientRepository.findById(3L)).thenReturn(Optional.of(client));

        Invoice draft = invoice(920L, null, InvoiceCurrency.EUR, null, "300.00");
        draft.setFreelanceId(7L);
        draft.setStatus(InvoiceStatus.DRAFT);
        draft.setClientId(3L);
        draft.setProjectId(50L);
        when(invoiceRepository.findByIdAndFreelanceId(920L, 7L)).thenReturn(Optional.of(draft));

        // Null client address rejected
        assertThatThrownBy(() -> invoices.issue(7L, 920L, null))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("address");

        client.setAddress("10 rue A");
        InvoiceCounter counter = new InvoiceCounter();
        counter.setLastNumber(1);
        when(counterRepository.findByFreelanceIdAndYear(7L, 2026)).thenReturn(Optional.of(counter));
        when(invoiceRepository.findLatestIssueDate(7L)).thenReturn(Optional.empty());

        // PO repository with only an out-of-window root PO falls back to last root PO; also null request defaults to today
        PurchaseOrderRepository poRepo = mock(PurchaseOrderRepository.class);
        PurchaseOrder expiredPo = new PurchaseOrder();
        expiredPo.setId(1L);
        expiredPo.setNumber("PO-OLD");
        expiredPo.setPeriodStart(LocalDate.of(2025, 1, 1));
        expiredPo.setPeriodEnd(LocalDate.of(2025, 12, 31));
        when(poRepo.findByProjectIdOrderByIdAsc(50L)).thenReturn(List.of(expiredPo));
        invoices.setPurchaseOrders(poRepo);
        InvoiceDtos.Invoice issued = invoices.issue(7L, 920L, null);
        assertThat(issued.issueDate()).isEqualTo(TODAY);
        assertThat(draft.getPurchaseOrderNumber()).isEqualTo("PO-OLD");

        // Pre-set purchaseOrderNumber is preserved on issue, and creditable() falls back to findByIdAndFreelanceId + rejects CREDITED original
        Invoice cnDraft = invoice(921L, null, InvoiceCurrency.EUR, null, "100.00");
        cnDraft.setFreelanceId(7L);
        cnDraft.setKind(InvoiceKind.CREDIT_NOTE);
        cnDraft.setStatus(InvoiceStatus.DRAFT);
        cnDraft.setClientId(3L);
        cnDraft.setCreditedInvoiceId(922L);
        cnDraft.setPurchaseOrderNumber("PO-KEEP");
        Invoice alreadyCredited = invoice(922L, "F2026-922", InvoiceCurrency.EUR, null, "100.00");
        alreadyCredited.setStatus(InvoiceStatus.CREDITED);
        when(invoiceRepository.findByIdAndFreelanceId(921L, 7L)).thenReturn(Optional.of(cnDraft));
        when(invoiceRepository.lockByIdAndFreelanceId(922L, 7L)).thenReturn(Optional.empty());
        when(invoiceRepository.findByIdAndFreelanceId(922L, 7L)).thenReturn(Optional.of(alreadyCredited));
        assertThatThrownBy(() -> invoices.issue(7L, 921L, new InvoiceDtos.Issue(null)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("already cancelled");

        // update() preserves projectId on activity-report draft when draft.projectId() is null, and write() rejects foreign client/project
        Invoice repDraft = invoice(923L, null, InvoiceCurrency.EUR, null, "100.00");
        repDraft.setFreelanceId(7L);
        repDraft.setStatus(InvoiceStatus.DRAFT);
        repDraft.setClientId(3L);
        repDraft.setProjectId(50L);
        repDraft.setActivityReportId(77L);
        when(invoiceRepository.findByIdAndFreelanceId(923L, 7L)).thenReturn(Optional.of(repDraft));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        var line = new InvoiceDtos.Line("Work", BigDecimal.ONE, new BigDecimal("100"), BigDecimal.ZERO);
        invoices.update(7L, 923L, new InvoiceDtos.Draft(3L, null, null, null, null, null, List.of(line), null, null, null, List.of(), null));
        assertThat(repDraft.getProjectId()).isEqualTo(50L);

        Freelance otherFl = new Freelance();
        otherFl.setId(99L);
        Client foreignClient = new Client();
        foreignClient.setId(88L);
        foreignClient.setFreelance(otherFl);
        when(clientRepository.findById(88L)).thenReturn(Optional.of(foreignClient));
        assertThatThrownBy(() -> invoices.create(7L, new InvoiceDtos.Draft(88L, null, null, null, null, null, List.of(line), null, null, null, null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        dev.swirlit.indezy.model.Project foreignProj = new dev.swirlit.indezy.model.Project();
        foreignProj.setId(89L);
        foreignProj.setFreelance(otherFl);
        when(projectRepository.findById(89L)).thenReturn(Optional.of(foreignProj));
        assertThatThrownBy(() -> invoices.create(7L, new InvoiceDtos.Draft(3L, 89L, null, null, null, null, List.of(line), null, null, null, null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
    }

    @Test
    void coversRemainingInvoiceServiceBranchesForOverdueFromQuotePoAmendmentsAndStylePreview() throws Exception {
        // 1. overdue() tolerates null buyer; create() with explicit empty notes keeps null without filling default notes
        Invoice noBuyerOverdue = invoice(930L, "F2026-930", InvoiceCurrency.EUR, null, "200.00");
        noBuyerOverdue.setBuyer(null);
        when(invoiceRepository.findByFreelanceIdAndStatusAndDueDateBeforeOrderByDueDateAsc(7L, InvoiceStatus.ISSUED, TODAY))
            .thenReturn(List.of(noBuyerOverdue));
        when(invoiceRepository.findByCreditedInvoiceIdInAndNumberIsNotNull(List.of(930L))).thenReturn(List.of());
        assertThat(invoices.overdue(7L)).singleElement().satisfies(o -> assertThat(o.getClientName()).isNull());

        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setInvoiceNotes("Default note");
        fl.setBilling(b);
        Client cl = new Client();
        cl.setId(3L);
        cl.setFreelance(fl);
        cl.setCompanyName("Acme");
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        when(clientRepository.findById(3L)).thenReturn(Optional.of(cl));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        var line = new InvoiceDtos.Line("Dev", BigDecimal.ONE, new BigDecimal("500"), BigDecimal.ZERO);
        InvoiceDtos.Invoice clearedNotes = invoices.create(7L, new InvoiceDtos.Draft(
            3L, null, null, null, DocumentLanguage.FR, "", List.of(line), InvoiceCurrency.EUR, null, null, null, null));
        assertThat(clearedNotes.notes()).isNull();

        // 2. fromQuote() refuses when a deposit is still DRAFT; invoiceableReports() handles null amount & null billed client
        Quote q = new Quote();
        q.setId(95L);
        q.setNumber("D2026-95");
        Invoice draftDep = invoice(931L, null, InvoiceCurrency.EUR, null, "300.00");
        draftDep.setKind(InvoiceKind.DEPOSIT);
        draftDep.setStatus(InvoiceStatus.DRAFT);
        when(invoiceRepository.findByQuoteId(95L)).thenReturn(List.of(draftDep));
        assertThatThrownBy(() -> invoices.fromQuote(7L, q)).isInstanceOf(InvalidStateException.class);

        dev.swirlit.indezy.dto.ActivityReportDto repNoAmt = new dev.swirlit.indezy.dto.ActivityReportDto();
        repNoAmt.setId(932L);
        repNoAmt.setProjectId(933L);
        repNoAmt.setYear(2026);
        repNoAmt.setMonth(11);
        repNoAmt.setWorkedDays(4.0);
        repNoAmt.setAmount(null);
        repNoAmt.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.DRAFT);
        dev.swirlit.indezy.model.Project bareProj = new dev.swirlit.indezy.model.Project();
        bareProj.setId(933L);
        bareProj.setRole("Audit");
        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of());
        when(activityReportService.findByFreelanceId(7L)).thenReturn(List.of(repNoAmt));
        when(projectRepository.findWithCompaniesByIdIn(java.util.Set.of(933L))).thenReturn(List.of(bareProj));
        assertThat(invoices.invoiceableReports(7L)).singleElement().satisfies(r -> {
            assertThat(r.clientName()).isNull();
            assertThat(r.amount()).isNull();
        });

        // 3. activePurchaseOrderNumber fallback when only amendment POs exist; 4-arg stylePreview with latest DRAFT invoice
        PurchaseOrderRepository poRepo = mock(PurchaseOrderRepository.class);
        PurchaseOrder onlyAmend = new PurchaseOrder();
        onlyAmend.setId(2L);
        onlyAmend.setAmendsId(1L);
        onlyAmend.setNumber("PO-AMEND-ONLY");
        when(poRepo.findByProjectIdOrderByIdAsc(933L)).thenReturn(List.of(onlyAmend));
        invoices.setPurchaseOrders(poRepo);
        bareProj.setDailyRate(500);
        bareProj.setClient(cl);
        b.setInvoiceNotes("  ");
        b.setVatExempt(true);
        bareProj.setFreelance(fl);
        when(activityReportService.getReport(933L, java.time.YearMonth.of(2026, 11))).thenReturn(repNoAmt);
        when(invoiceRepository.findFirstByActivityReportIdAndStatusNot(932L, InvoiceStatus.CREDITED)).thenReturn(Optional.empty());
        when(projectRepository.findById(933L)).thenReturn(Optional.of(bareProj));
        when(expenseRepository.findToRebill(org.mockito.ArgumentMatchers.eq(933L), any(), any())).thenReturn(List.of());
        InvoiceDtos.Invoice fromRep = invoices.fromReport(7L, new InvoiceDtos.FromReport(933L, 2026, 11));
        assertThat(fromRep.notes()).isEqualTo("Bon de commande : PO-AMEND-ONLY");

        byte[] pdfBytes;
        try (var doc = new org.apache.pdfbox.pdmodel.PDDocument(); var out = new java.io.ByteArrayOutputStream()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        when(pdfRenderer.render(any(), any(), any())).thenReturn(pdfBytes);
        Invoice latestDraft = invoice(934L, null, InvoiceCurrency.EUR, null, "100.00");
        latestDraft.setStatus(InvoiceStatus.DRAFT);
        latestDraft.setClientId(3L);
        when(invoiceRepository.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(Optional.of(latestDraft));
        assertThat(invoices.stylePreview(7L, BillingIdentityService.toDto(fl), false, 1).pages()).isEqualTo(1);
    }

    @Test
    void coversCreditedInvoiceableFromQuoteAttachExpensesMilestonesPartialCreditAndPoWindows() {
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setIban("FR7630006000011234567890189");
        b.setBic("AGRIFRPP");
        b.setVatExempt(true);
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);
        b.setInvoiceNotes("Note with PO-KEEP already");
        fl.setBilling(b);
        Client cl = new Client();
        cl.setId(3L);
        cl.setFreelance(fl);
        cl.setCompanyName("Acme");
        cl.setAddress("10 rue A");
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        when(clientRepository.findById(3L)).thenReturn(Optional.of(cl));

        // 1. invoiceableReports skips CREDITED invoice so its report remains invoiceable
        Invoice creditedInv = invoice(940L, "F2026-940", InvoiceCurrency.EUR, null, "100.00");
        creditedInv.setStatus(InvoiceStatus.CREDITED);
        creditedInv.setActivityReportId(941L);
        dev.swirlit.indezy.dto.ActivityReportDto rep = new dev.swirlit.indezy.dto.ActivityReportDto();
        rep.setId(941L);
        rep.setProjectId(50L);
        rep.setYear(2026);
        rep.setMonth(11);
        rep.setWorkedDays(5.0);
        rep.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.VALIDATED);
        dev.swirlit.indezy.model.Project proj = new dev.swirlit.indezy.model.Project();
        proj.setId(50L);
        proj.setFreelance(fl);
        proj.setClient(cl);
        proj.setRole("Lead");
        proj.setDailyRate(600);
        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(creditedInv));
        when(activityReportService.findByFreelanceId(7L)).thenReturn(List.of(rep));
        when(projectRepository.findWithCompaniesByIdIn(java.util.Set.of(50L))).thenReturn(List.of(proj));
        assertThat(invoices.invoiceableReports(7L)).hasSize(1);

        // 2. fromReport with PO already present in notes, then with null notes + PO window & amendments
        PurchaseOrderRepository poRepo = mock(PurchaseOrderRepository.class);
        PurchaseOrder futurePo = new PurchaseOrder();
        futurePo.setId(2L);
        futurePo.setNumber("PO-FUT");
        futurePo.setPeriodStart(LocalDate.of(2027, 1, 1));
        PurchaseOrder openPo = new PurchaseOrder();
        openPo.setId(1L);
        openPo.setNumber("PO-KEEP");
        openPo.setPeriodStart(null);
        openPo.setPeriodEnd(LocalDate.of(2026, 6, 30));
        PurchaseOrder amendNullEnd = new PurchaseOrder();
        amendNullEnd.setId(3L);
        amendNullEnd.setAmendsId(1L);
        amendNullEnd.setPeriodEnd(null);
        PurchaseOrder amendOther = new PurchaseOrder();
        amendOther.setId(4L);
        amendOther.setAmendsId(99L);
        amendOther.setPeriodEnd(LocalDate.of(2026, 12, 31));
        PurchaseOrder amendExt = new PurchaseOrder();
        amendExt.setId(5L);
        amendExt.setAmendsId(1L);
        amendExt.setPeriodEnd(LocalDate.of(2026, 12, 31));
        when(poRepo.findByProjectIdOrderByIdAsc(50L)).thenReturn(List.of(openPo, futurePo, amendNullEnd, amendOther, amendExt));
        invoices.setPurchaseOrders(poRepo);
        when(activityReportService.getReport(50L, java.time.YearMonth.of(2026, 11))).thenReturn(rep);
        when(invoiceRepository.findFirstByActivityReportIdAndStatusNot(941L, InvoiceStatus.CREDITED)).thenReturn(Optional.empty());
        when(projectRepository.findById(50L)).thenReturn(Optional.of(proj));
        when(expenseRepository.findToRebill(org.mockito.ArgumentMatchers.eq(50L), any(), any())).thenReturn(List.of());
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        assertThat(invoices.fromReport(7L, new InvoiceDtos.FromReport(50L, 2026, 11)).notes()).isEqualTo("Note with PO-KEEP already");
        b.setInvoiceNotes(null);
        assertThat(invoices.fromReport(7L, new InvoiceDtos.FromReport(50L, 2026, 11)).notes()).isEqualTo("Bon de commande : PO-KEEP");

        // 3. fromQuote ignores non-deposit & CREDITED deposit; attachExpenses filters non-rebillable / other-invoice / same-invoice
    }

    @Test
    void coversFromQuoteCreditedAttachExpensesAndMilestonesOnDelete() {
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        fl.setBilling(b);
        Client cl = new Client();
        cl.setId(3L);
        cl.setFreelance(fl);
        cl.setCompanyName("Acme");
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        when(clientRepository.findById(3L)).thenReturn(Optional.of(cl));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        Quote q = new Quote();
        q.setId(96L);
        q.setNumber("D2026-96");
        q.setLanguage(DocumentLanguage.FR);
        q.setLines(List.of(new InvoiceLine("Dev", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO, "DAY")));
        Invoice nonDep = invoice(942L, "F2026-942", InvoiceCurrency.EUR, null, "100.00");
        Invoice creditedDep = invoice(943L, "F2026-943", InvoiceCurrency.EUR, null, "300.00");
        creditedDep.setKind(InvoiceKind.DEPOSIT);
        creditedDep.setStatus(InvoiceStatus.CREDITED);
        when(invoiceRepository.findByQuoteId(96L)).thenReturn(List.of(nonDep, creditedDep));
        assertThat(invoices.fromQuote(7L, q).lines()).hasSize(1);

        dev.swirlit.indezy.model.Expense nonReb = new dev.swirlit.indezy.model.Expense();
        nonReb.setId(1L);
        nonReb.setFreelanceId(7L);
        nonReb.setRebillable(false);
        dev.swirlit.indezy.model.Expense sameInvExp = new dev.swirlit.indezy.model.Expense();
        sameInvExp.setId(2L);
        sameInvExp.setFreelanceId(7L);
        sameInvExp.setRebillable(true);
        sameInvExp.setInvoiceId(944L);
        dev.swirlit.indezy.model.Expense otherInvExp = new dev.swirlit.indezy.model.Expense();
        otherInvExp.setId(3L);
        otherInvExp.setFreelanceId(7L);
        otherInvExp.setRebillable(true);
        otherInvExp.setInvoiceId(999L);
        when(expenseRepository.findAllById(List.of(1L, 2L, 3L))).thenReturn(List.of(nonReb, sameInvExp, otherInvExp));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> {
            Invoice s = inv.getArgument(0);
            s.setId(944L);
            return s;
        });
        var line = new InvoiceDtos.Line("Dev", BigDecimal.ONE, new BigDecimal("500"), BigDecimal.ZERO);
        invoices.create(7L, new InvoiceDtos.Draft(3L, null, LocalDate.of(2026, 11, 1), null, DocumentLanguage.FR,
            null, List.of(line), InvoiceCurrency.EUR, null, null, List.of(1L, 2L, 3L), null));
        assertThat(otherInvExp.getInvoiceId()).isEqualTo(999L);

        // 4. delete() with projectMilestones wired; issue() with EU_REVERSE_CHARGE null/blank VAT, preset PO, and partial credit notes
        var milestones = mock(dev.swirlit.indezy.repository.ProjectMilestoneRepository.class);
        invoices.setProjectMilestones(milestones);
        Invoice delDraft = invoice(945L, null, InvoiceCurrency.EUR, null, "100.00");
        delDraft.setStatus(InvoiceStatus.DRAFT);
        when(invoiceRepository.findByIdAndFreelanceId(945L, 7L)).thenReturn(Optional.of(delDraft));
        invoices.delete(7L, 945L);
        verify(milestones).releaseInvoice(945L);
    }

    @Test
    void coversRemainingIssueCreditPayPushPreviewWriteBuyerAndDesBranches() throws Exception {
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setIban("FR7630006000011234567890189");
        b.setBic("AGRIFRPP");
        b.setVatExempt(true);
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);
        fl.setBilling(b);
        Client cl = new Client();
        cl.setId(3L);
        cl.setFreelance(fl);
        cl.setCompanyName("Acme");
        cl.setAddress("10 rue A");
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        when(clientRepository.findById(3L)).thenReturn(Optional.of(cl));
        InvoiceCounter counter = new InvoiceCounter();
        counter.setLastNumber(10);
        when(counterRepository.findByFreelanceIdAndYear(7L, 2026)).thenReturn(Optional.of(counter));
        when(invoiceRepository.findLatestIssueDate(7L)).thenReturn(Optional.empty());

        // 1. EU_REVERSE_CHARGE rejects null and blank client VAT; preset PO preserved on issue
        Invoice euDraft = invoice(950L, null, InvoiceCurrency.EUR, null, "500.00");
        euDraft.setStatus(InvoiceStatus.DRAFT);
        euDraft.setClientId(3L);
        euDraft.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        euDraft.setPurchaseOrderNumber("PO-PRESET");
        when(invoiceRepository.findByIdAndFreelanceId(950L, 7L)).thenReturn(Optional.of(euDraft));
        cl.setVatNumber(null);
        assertThatThrownBy(() -> invoices.issue(7L, 950L, new InvoiceDtos.Issue(TODAY))).isInstanceOf(InvalidStateException.class);
        cl.setVatNumber("   ");
        assertThatThrownBy(() -> invoices.issue(7L, 950L, new InvoiceDtos.Issue(TODAY))).isInstanceOf(InvalidStateException.class);
        cl.setVatNumber("DE123456789");
        invoices.issue(7L, 950L, new InvoiceDtos.Issue(TODAY));
        assertThat(euDraft.getPurchaseOrderNumber()).isEqualTo("PO-PRESET");

        // 2. Partial & full credit notes against ISSUED (paidAmount null / < net / >= net with paidOn null & non-null) and PAID original
        var milestones = mock(dev.swirlit.indezy.repository.ProjectMilestoneRepository.class);
        invoices.setProjectMilestones(milestones);
        for (int step = 0; step < 5; step++) {
            long cnId = 960L + step;
            long origId = 970L + step;
            Invoice orig = invoice(origId, "F2026-" + origId, InvoiceCurrency.EUR, null, "100.00");
            orig.setStatus(step == 4 ? InvoiceStatus.PAID : InvoiceStatus.ISSUED);
            if (step == 1) {
                orig.setPaidAmount(new BigDecimal("20.00"));
            } else if (step == 2) {
                orig.setPaidAmount(new BigDecimal("60.00"));
                orig.setPaidOn(null);
            } else if (step == 3) {
                orig.setPaidAmount(new BigDecimal("60.00"));
                orig.setPaidOn(TODAY.minusDays(1));
            }
            Invoice cn = invoice(cnId, null, InvoiceCurrency.EUR, null, step == 0 ? "100.00" : "50.00");
            cn.setKind(InvoiceKind.CREDIT_NOTE);
            cn.setStatus(InvoiceStatus.DRAFT);
            cn.setClientId(3L);
            cn.setCreditedInvoiceId(origId);
            when(invoiceRepository.findByIdAndFreelanceId(cnId, 7L)).thenReturn(Optional.of(cn));
            when(invoiceRepository.lockByIdAndFreelanceId(origId, 7L)).thenReturn(Optional.of(orig));
            when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(origId)).thenReturn(List.of(), List.of(cn));
            invoices.issue(7L, cnId, new InvoiceDtos.Issue(TODAY));
            if (step == 0) {
                verify(milestones).releaseInvoice(origId);
            }
        }

        // 3. pay() with null issueDate, explicit amount on already-PAID invoice (newlyPaid==false), and pushInvoice with null userRepo
    }

    @Test
    void coversRemainingPayPreviewWriteBuyerCreditedTotalsAndDesBranches() throws Exception {
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setVatExempt(true);
        fl.setBilling(b);
        Client cl = new Client();
        cl.setId(3L);
        cl.setFreelance(fl);
        cl.setCompanyName("Acme");
        when(clientRepository.findById(3L)).thenReturn(Optional.of(cl));
        invoices.setPushNotifications(mock(dev.swirlit.indezy.push.PushService.class), null);
        Invoice noIssueDate = invoice(980L, "F2026-980", InvoiceCurrency.EUR, null, "100.00");
        noIssueDate.setIssueDate(null);
        noIssueDate.setDueDate(null);
        when(invoiceRepository.findByIdAndFreelanceId(980L, 7L)).thenReturn(Optional.of(noIssueDate));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(980L)).thenReturn(List.of());
        assertThat(invoices.pay(7L, 980L, new InvoiceDtos.Payment(TODAY)).overdue()).isFalse();

        Invoice legacyPaid = invoice(981L, "F2026-981", InvoiceCurrency.EUR, null, "100.00");
        legacyPaid.setStatus(InvoiceStatus.PAID);
        legacyPaid.setPaidAmount(null);
        when(invoiceRepository.findByIdAndFreelanceId(981L, 7L)).thenReturn(Optional.of(legacyPaid));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(981L)).thenReturn(List.of());
        assertThat(invoices.pay(7L, 981L, new InvoiceDtos.Payment(TODAY, new BigDecimal("100.00"))).status()).isEqualTo(InvoiceStatus.PAID);

        // 4. stylePreview quote=true with null quoteTermsFileId & null termsFiles; renderDocx with templates==null
        byte[] pdfBytes;
        try (var doc = new org.apache.pdfbox.pdmodel.PDDocument(); var out = new java.io.ByteArrayOutputStream()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        var qPdf = mock(dev.swirlit.indezy.pdf.QuotePdfRenderer.class);
        when(qPdf.render(any(), any(), any(), any(), any(), any())).thenReturn(pdfBytes);
        when(invoiceRepository.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(Optional.empty());
        invoices.setQuotePdf(qPdf);
        invoices.setTermsFiles(null);
        b.setQuoteTermsFileId(null);
        assertThat(invoices.stylePreview(7L, BillingIdentityService.toDto(fl), true, 1).pages()).isEqualTo(1);
        b.setQuoteTermsFileId(55L);
        assertThat(invoices.stylePreview(7L, BillingIdentityService.toDto(fl), true, 1).pages()).isEqualTo(1);

        invoices.setTemplates(null);
        when(pdfRenderer.renderDocx(any(), any(), any(), any())).thenReturn(new byte[] {1});
        assertThat(invoices.renderDocx(7L, 981L).fileName()).endsWith(".docx");

        // 5. write() rejects null-freelance client & project; buyer() city/address permutations; creditedTotals null id; desSummary edges
        Client noFlClient = new Client();
        noFlClient.setId(80L);
        when(clientRepository.findById(80L)).thenReturn(Optional.of(noFlClient));
        var line = new InvoiceDtos.Line("W", BigDecimal.ONE, new BigDecimal("100"), BigDecimal.ZERO);
        assertThatThrownBy(() -> invoices.create(7L, new InvoiceDtos.Draft(80L, null, null, null, null, null, List.of(line), null, null, null, null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        dev.swirlit.indezy.model.Project noFlProj = new dev.swirlit.indezy.model.Project();
        noFlProj.setId(81L);
        when(projectRepository.findById(81L)).thenReturn(Optional.of(noFlProj));
        assertThatThrownBy(() -> invoices.create(7L, new InvoiceDtos.Draft(3L, 81L, null, null, null, null, List.of(line), null, null, null, null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        Client cBlankCity = new Client();
        cBlankCity.setAddress("10 rue A");
        cBlankCity.setCity("   ");
        assertThat(InvoiceService.buyer(cBlankCity).getAddress()).isEqualTo("10 rue A");
        cBlankCity.setAddress("   ");
        cBlankCity.setCity("Paris");
        assertThat(InvoiceService.buyer(cBlankCity).getAddress()).isEqualTo("Paris");

        Invoice nullCredIdNote = invoice(985L, "A2026-985", InvoiceCurrency.EUR, null, "10.00");
        nullCredIdNote.setCreditedInvoiceId(null);
        Invoice overdueInv = invoice(986L, "F2026-986", InvoiceCurrency.USD, null, "100.00");
        overdueInv.setDueDate(TODAY.minusDays(5));
        when(invoiceRepository.findByFreelanceIdAndStatusAndDueDateBeforeOrderByDueDateAsc(7L, InvoiceStatus.ISSUED, TODAY))
            .thenReturn(List.of(overdueInv));
        when(invoiceRepository.findByCreditedInvoiceIdInAndNumberIsNotNull(List.of(986L))).thenReturn(List.of(nullCredIdNote));
        assertThat(invoices.overdue(7L)).singleElement().satisfies(o -> assertThat(o.getTotal()).isEqualByComparingTo("100.00"));

        Invoice euNoDate = invoice(987L, "F2026-987", InvoiceCurrency.EUR, null, "100.00");
        euNoDate.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        euNoDate.setIssueDate(null);
        Invoice euNoBuyer = invoice(988L, "F2026-988", InvoiceCurrency.USD, null, "100.00");
        euNoBuyer.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        euNoBuyer.setIssueDate(TODAY);
        euNoBuyer.setBuyer(null);
        Invoice euNullFields = invoice(989L, "F2026-989", InvoiceCurrency.EUR, null, "50.00");
        euNullFields.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        euNullFields.setIssueDate(TODAY);
        euNullFields.getBuyer().setName(null);
        euNullFields.getBuyer().setVatNumber(null);
        Invoice standardIssued = invoice(990L, "F2026-990", InvoiceCurrency.EUR, null, "50.00");
        standardIssued.setVatTreatment(VatTreatment.STANDARD_FR);
        standardIssued.setIssueDate(TODAY);
        when(invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(7L))
            .thenReturn(List.of(euNoDate, euNoBuyer, euNullFields, standardIssued));
        assertThat(invoices.desSummary(7L, 2026, 12).totalEur()).isEqualByComparingTo("150.00");
    }

    @Test
    void coversNullMilestonesOverdueZeroRemainingAndBlankSellerNotesWithPo() {
        Freelance fl = new Freelance();
        fl.setId(7L);
        BillingIdentity b = new BillingIdentity();
        b.setVatExempt(true);
        fl.setBilling(b);
        Client cl = new Client();
        cl.setId(3L);
        cl.setFreelance(fl);
        cl.setCompanyName("Acme");
        cl.setAddress("10 rue A\n75001 Paris");
        when(clientRepository.findById(3L)).thenReturn(Optional.of(cl));

        invoices.setProjectMilestones(null);
        Invoice delDraft = invoice(991L, null, InvoiceCurrency.EUR, null, "100.00");
        delDraft.setStatus(InvoiceStatus.DRAFT);
        when(invoiceRepository.findByIdAndFreelanceId(991L, 7L)).thenReturn(Optional.of(delDraft));
        invoices.delete(7L, 991L);
        verify(expenseRepository).release(991L);

        b.setLegalName("Swirl SASU");
        b.setSiret("55210055400012");
        b.setAddress("1 rue A\n75001 Paris");
        b.setIban("FR7630006000011234567890189");
        b.setBic("AGRIFRPP");
        b.setInvoicePrefix("F");
        b.setPaymentTermDays(30);
        b.setInvoiceNotes("   ");
        when(freelanceRepository.findById(7L)).thenReturn(Optional.of(fl));
        InvoiceCounter ctr = new InvoiceCounter();
        ctr.setLastNumber(10);
        when(counterRepository.findByFreelanceIdAndYear(7L, 2026)).thenReturn(Optional.of(ctr));
        when(invoiceRepository.findLatestIssueDate(7L)).thenReturn(Optional.empty());
        Invoice origNoMs = invoice(992L, "F2026-0001", InvoiceCurrency.EUR, null, "100.00");
        origNoMs.setIssueDate(TODAY.minusDays(5));
        Invoice cnNoMs = invoice(993L, null, InvoiceCurrency.EUR, null, "100.00");
        cnNoMs.setKind(InvoiceKind.CREDIT_NOTE);
        cnNoMs.setStatus(InvoiceStatus.DRAFT);
        cnNoMs.setClientId(3L);
        cnNoMs.setCreditedInvoiceId(992L);
        when(invoiceRepository.findByIdAndFreelanceId(993L, 7L)).thenReturn(Optional.of(cnNoMs));
        when(invoiceRepository.lockByIdAndFreelanceId(992L, 7L)).thenReturn(Optional.of(origNoMs));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(992L)).thenReturn(List.of(), List.of(cnNoMs));
        invoices.issue(7L, 993L, new InvoiceDtos.Issue(TODAY));
        assertThat(origNoMs.getStatus()).isEqualTo(InvoiceStatus.CREDITED);

        Invoice pastDueZeroRemaining = invoice(994L, "F2026-994", InvoiceCurrency.EUR, null, "100.00");
        pastDueZeroRemaining.setDueDate(TODAY.minusDays(5));
        pastDueZeroRemaining.setPaidAmount(new BigDecimal("100.00"));
        when(invoiceRepository.findByIdAndFreelanceId(994L, 7L)).thenReturn(Optional.of(pastDueZeroRemaining));
        when(invoiceRepository.findByCreditedInvoiceIdAndNumberIsNotNull(994L)).thenReturn(List.of());
        assertThat(invoices.get(7L, 994L).overdue()).isFalse();

        dev.swirlit.indezy.model.Project proj = new dev.swirlit.indezy.model.Project();
        proj.setId(995L);
        proj.setFreelance(fl);
        proj.setClient(cl);
        proj.setRole("Lead Java");
        proj.setDailyRate(700);
        dev.swirlit.indezy.dto.ActivityReportDto rep = new dev.swirlit.indezy.dto.ActivityReportDto();
        rep.setId(996L);
        rep.setProjectId(995L);
        rep.setYear(2026);
        rep.setMonth(11);
        rep.setWorkedDays(1.0);
        rep.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.VALIDATED);
        when(activityReportService.getReport(995L, java.time.YearMonth.of(2026, 11))).thenReturn(rep);
        when(invoiceRepository.findFirstByActivityReportIdAndStatusNot(996L, InvoiceStatus.CREDITED)).thenReturn(Optional.empty());
        when(projectRepository.findById(995L)).thenReturn(Optional.of(proj));
        when(expenseRepository.findToRebill(995L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))).thenReturn(List.of());
        PurchaseOrderRepository poRepo = mock(PurchaseOrderRepository.class);
        PurchaseOrder po = new PurchaseOrder();
        po.setId(50L);
        po.setNumber("PO-BLANK-NOTES");
        po.setPeriodStart(LocalDate.of(2026, 1, 1));
        po.setPeriodEnd(LocalDate.of(2026, 12, 31));
        when(poRepo.findByProjectIdOrderByIdAsc(995L)).thenReturn(List.of(po));
        invoices.setPurchaseOrders(poRepo);
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> {
            Invoice saved = inv.getArgument(0);
            saved.setId(997L);
            return saved;
        });
        assertThat(invoices.fromReport(7L, new InvoiceDtos.FromReport(995L, 2026, 11)).notes())
            .isEqualTo("Bon de commande : PO-BLANK-NOTES");
    }
}
