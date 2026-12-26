package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountingExportServiceTest {

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final AccountingExportService service = new AccountingExportService(invoices, freelances);

    @Test
    void paysInTheYearAnInvoiceOfTheYearBeforeLessOnlyTheCreditNotesIssuedByThen() {
        Invoice december = invoice(1L, "F2025-0040", LocalDate.of(2025, 12, 20), "1000");
        december.setStatus(InvoiceStatus.PAID);
        december.setPaidOn(LocalDate.of(2026, 1, 15));
        Invoice before = creditNote(2L, "F2026-0001", LocalDate.of(2026, 1, 10), december, "200");
        Invoice after = creditNote(3L, "F2026-0002", LocalDate.of(2026, 2, 1), december, "100");
        // Credited in full before its payment: no money came in.
        Invoice cancelled = invoice(4L, "F2026-0003", LocalDate.of(2026, 1, 12), "300");
        cancelled.setStatus(InvoiceStatus.CREDITED);
        cancelled.setPaidOn(LocalDate.of(2026, 1, 20));
        Invoice cancelling = creditNote(5L, "F2026-0004", LocalDate.of(2026, 1, 13), cancelled, "300");
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(december, before, after, cancelled, cancelling));
        when(freelances.findById(7L)).thenReturn(Optional.empty());

        AccountingExportService.ExportFile fec = service.export(7L, 2026, AccountingExportService.Format.FEC, DocumentLanguage.FR);

        assertThat(fec.fileName()).isEqualTo("FEC20261231.txt");
        assertThat(fec.contentType()).startsWith("text/plain");
        List<String> lines = new String(fec.content(), StandardCharsets.UTF_8).lines().toList();
        assertThat(lines).filteredOn(line -> line.startsWith("BQ")).hasSize(2).allSatisfy(line -> assertThat(line)
            .contains("\tF2025-0040\t20260115\tRèglement F2025-0040\t", "800,00"));
        // Exempt from VAT: no VAT line; the invoice of the year before stays out of the sales journal.
        assertThat(lines).noneMatch(line -> line.contains("445710") || line.contains("Facture F2025-0040"));
        assertThat(lines).filteredOn(line -> line.startsWith("VE")).hasSize(8);
    }

    @Test
    void namesTheFileAfterTheSirenOnlyWhenTheSiretIsKnown() {
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of());
        Freelance freelance = new Freelance();
        BillingIdentity billing = new BillingIdentity();
        billing.setSiret("1234");
        freelance.setBilling(billing);
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance));
        assertThat(service.export(7L, 2026, AccountingExportService.Format.FEC, DocumentLanguage.FR).fileName())
            .isEqualTo("FEC20261231.txt");
        freelance.setBilling(null);
        assertThat(service.export(7L, 2026, AccountingExportService.Format.FEC, DocumentLanguage.FR).fileName())
            .isEqualTo("FEC20261231.txt");
    }

    @Test
    void listsEachStatusInTheRegisterWithoutAKnownBuyer() {
        Invoice paid = invoice(1L, "F2026-0001", LocalDate.of(2026, 3, 1), "100");
        paid.setStatus(InvoiceStatus.PAID);
        Invoice credited = invoice(2L, "F2026-0002", LocalDate.of(2026, 3, 2), "50");
        credited.setStatus(InvoiceStatus.CREDITED);
        Invoice waiting = invoice(3L, "F2026-0003", LocalDate.of(2026, 3, 3), "25");
        waiting.setBuyer(null);
        Invoice note = creditNote(4L, "F2026-0004", LocalDate.of(2026, 3, 4), credited, "50");
        Invoice draft = invoice(5L, null, null, "999");
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(paid, credited, waiting, note, draft));

        String english = new String(service.export(7L, 2026, AccountingExportService.Format.REGISTER, DocumentLanguage.EN).content(),
            StandardCharsets.UTF_8);
        assertThat(english.lines()).hasSize(6);
        assertThat(english).contains(",Paid,", ",Credited,", ",,Awaiting payment,", "Credit note", "Total,,,,,,,125.00,0.00,125.00");
        String french = new String(service.export(7L, 2026, AccountingExportService.Format.REGISTER, DocumentLanguage.FR).content(),
            StandardCharsets.UTF_8);
        assertThat(french).contains(";Payée;", ";Annulée par avoir;", ";En attente de paiement;", ";Avoir;", "Total;;;;;;;125,00");
    }

    @Test
    void includesExpensesAsBalancedPurchaseJournalEntriesInFec() {
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of());
        when(freelances.findById(7L)).thenReturn(Optional.empty());
        dev.swirlit.indezy.repository.ExpenseRepository expenseRepo = mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        dev.swirlit.indezy.model.Expense laptop = new dev.swirlit.indezy.model.Expense();
        laptop.setId(42L);
        laptop.setSpentOn(LocalDate.of(2026, 5, 10));
        laptop.setLabel("MacBook");
        laptop.setCategory(dev.swirlit.indezy.model.enums.ExpenseCategory.EQUIPMENT);
        laptop.setAmount(new BigDecimal("1200.00"));
        laptop.setVat(new BigDecimal("200.00"));
        when(expenseRepo.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(
            7L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))).thenReturn(List.of(laptop));
        service.setExpenses(expenseRepo);

        String fec = new String(service.export(7L, 2026, AccountingExportService.Format.FEC, DocumentLanguage.FR).content(),
            StandardCharsets.UTF_8);
        List<String> acLines = fec.lines().filter(line -> line.startsWith("AC\tAchats\t")).toList();
        assertThat(acLines).hasSize(3);
        assertThat(acLines.get(0)).contains("\t606300\t", "\t1000,00\t0,00\t");
        assertThat(acLines.get(1)).contains("\t445660\t", "\t200,00\t0,00\t");
        assertThat(acLines.get(2)).contains("\t401000\t", "\t0,00\t1200,00\t");
    }

    @Test
    void recordsActualPartialPaymentAmountInFecAndHandlesUnlinkedCreditNoteAndVatExemptExpenses() {
        Invoice partial = invoice(10L, "F2026-0010", LocalDate.of(2026, 6, 1), "1000");
        partial.setStatus(InvoiceStatus.ISSUED);
        partial.setPaidOn(LocalDate.of(2026, 6, 15));
        partial.setPaidAmount(new BigDecimal("400.00"));

        // Credit note without creditedInvoiceId must not throw NPE during grouping
        Invoice standaloneNote = invoice(11L, "F2026-0011", LocalDate.of(2026, 6, 20), "100");
        standaloneNote.setKind(InvoiceKind.CREDIT_NOTE);

        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(partial, standaloneNote));
        Freelance fl = new Freelance();
        BillingIdentity bi = new BillingIdentity();
        bi.setSiret("55210055400012");
        bi.setVatExempt(true);
        fl.setBilling(bi);
        when(freelances.findById(7L)).thenReturn(Optional.of(fl));

        dev.swirlit.indezy.repository.ExpenseRepository expenseRepo = mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        dev.swirlit.indezy.model.Expense mileage = new dev.swirlit.indezy.model.Expense();
        mileage.setId(9L);
        mileage.setSpentOn(LocalDate.of(2026, 6, 5));
        mileage.setCategory(dev.swirlit.indezy.model.enums.ExpenseCategory.MILEAGE);
        mileage.setAmount(new BigDecimal("250.00"));
        mileage.setVat(new BigDecimal("40.00"));
        when(expenseRepo.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(
            7L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))).thenReturn(List.of(mileage));
        service.setExpenses(expenseRepo);

        AccountingExportService.ExportFile fec = service.export(7L, 2026, AccountingExportService.Format.FEC, DocumentLanguage.FR);
        assertThat(fec.fileName()).isEqualTo("552100554FEC20261231.txt");
        String text = new String(fec.content(), StandardCharsets.UTF_8);
        // BQ records 400,00 (actual partial payment), NOT 1000,00
        List<String> bqLines = text.lines().filter(l -> l.startsWith("BQ\t")).toList();
        assertThat(bqLines).hasSize(2).allSatisfy(l -> assertThat(l).contains("400,00").doesNotContain("1000,00"));
        // VAT-exempt mileage books full 250,00 to 625100 and credits 455000 (no 445660 VAT line)
        List<String> acLines = text.lines().filter(l -> l.startsWith("AC\t")).toList();
        assertThat(acLines).hasSize(2);
        assertThat(acLines.get(0)).contains("\t625100\t", "\t250,00\t0,00\t");
        assertThat(acLines.get(1)).contains("\t455000\t", "\t0,00\t250,00\t");
    }

    private static Invoice invoice(Long id, String number, LocalDate issueDate, String amount) {
        Invoice invoice = new Invoice();
        invoice.setId(id);
        invoice.setClientId(3L);
        invoice.setNumber(number);
        invoice.setIssueDate(issueDate);
        invoice.setStatus(number == null ? InvoiceStatus.DRAFT : InvoiceStatus.ISSUED);
        invoice.setBuyer(new InvoiceBuyer());
        invoice.setLines(List.of(new InvoiceLine("Audit", BigDecimal.ONE, new BigDecimal(amount), BigDecimal.ZERO)));
        return invoice;
    }

    private static Invoice creditNote(Long id, String number, LocalDate issueDate, Invoice credited, String amount) {
        Invoice note = invoice(id, number, issueDate, amount);
        note.setKind(InvoiceKind.CREDIT_NOTE);
        note.setCreditedInvoiceId(credited.getId());
        note.setCreditedNumber(credited.getNumber());
        return note;
    }

    @Test
    void respectsPaidAmountWhenSettledByLaterCreditNoteStripsSiretSpacesAndMapsAllExpenseCategories() {
        // Invoice 1000 EUR partially paid 600 EUR on Feb 1, then settled to PAID by 400 EUR credit note on Feb 15:
        // BQ must book 600,00 (actual bank receipt), NOT 1000,00!
        Invoice settled = invoice(20L, "F2026-0020", LocalDate.of(2026, 1, 10), "1000");
        settled.setStatus(InvoiceStatus.PAID);
        settled.setPaidOn(LocalDate.of(2026, 2, 1));
        settled.setPaidAmount(new BigDecimal("600.00"));
        Invoice laterNote = creditNote(21L, "A2026-0021", LocalDate.of(2026, 2, 15), settled, "400");

        // Foreign currency deposit invoice with VAT and negative discount line + spaced SIRET
        Invoice deposit = invoice(22L, "F2026-0022", LocalDate.of(2026, 3, 1), "500");
        deposit.setKind(InvoiceKind.DEPOSIT);
        deposit.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        deposit.setExchangeRate(new BigDecimal("0.90"));
        deposit.setLines(List.of(new InvoiceLine("Deposit", new BigDecimal("-1"), new BigDecimal("100"), new BigDecimal("20"))));
        deposit.getBuyer().setName("Acme\tCorp\nUSA");

        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(settled, laterNote, deposit));
        Freelance fl = new Freelance();
        BillingIdentity bi = new BillingIdentity();
        bi.setSiret("552 100 554 00012");
        bi.setVatExempt(false);
        fl.setBilling(bi);
        when(freelances.findById(7L)).thenReturn(Optional.of(fl));

        dev.swirlit.indezy.repository.ExpenseRepository expenseRepo = mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        java.util.List<dev.swirlit.indezy.model.Expense> allCats = new java.util.ArrayList<>();
        long id = 1;
        for (dev.swirlit.indezy.model.enums.ExpenseCategory cat : dev.swirlit.indezy.model.enums.ExpenseCategory.values()) {
            dev.swirlit.indezy.model.Expense e = new dev.swirlit.indezy.model.Expense();
            e.setId(id++);
            e.setSpentOn(LocalDate.of(2026, 4, 1));
            e.setCategory(cat);
            e.setAmount(new BigDecimal("100.00"));
            e.setVat(new BigDecimal("10.00"));
            allCats.add(e);
        }
        dev.swirlit.indezy.model.Expense nullCat = new dev.swirlit.indezy.model.Expense();
        nullCat.setSpentOn(LocalDate.of(2026, 4, 2));
        nullCat.setNotes("X".repeat(130));
        nullCat.setAmount(new BigDecimal("50.00"));
        nullCat.setVat(new BigDecimal("99.00")); // clamped to amount (excludingVat = 0)
        allCats.add(nullCat);
        dev.swirlit.indezy.model.Expense zeroExp = new dev.swirlit.indezy.model.Expense();
        zeroExp.setAmount(BigDecimal.ZERO);
        allCats.add(zeroExp);
        when(expenseRepo.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(
            7L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))).thenReturn(allCats);
        service.setExpenses(expenseRepo);

        AccountingExportService.ExportFile fec = service.export(7L, 2026, AccountingExportService.Format.FEC, DocumentLanguage.FR);
        assertThat(fec.fileName()).isEqualTo("552100554FEC20261231.txt");
        assertThat(fec).isEqualTo(new AccountingExportService.ExportFile(fec.fileName(), fec.contentType(), fec.content()));
        assertThat(fec.hashCode()).isEqualTo(new AccountingExportService.ExportFile(fec.fileName(), fec.contentType(), fec.content()).hashCode());
        assertThat(fec.toString()).contains("552100554FEC20261231.txt");
        String fecText = new String(fec.content(), StandardCharsets.UTF_8);
        assertThat(fecText.lines().filter(l -> l.startsWith("BQ\t")).toList())
            .hasSize(2).allSatisfy(l -> assertThat(l).contains("600,00").doesNotContain("1000,00"));
        assertThat(fecText).contains("\tUSD\r\n");

        // Register in EN & FR renders deposit kind and foreign currency exchange rate
        String regEn = new String(service.export(7L, 2026, AccountingExportService.Format.REGISTER, DocumentLanguage.EN).content(),
            StandardCharsets.UTF_8);
        String regFr = new String(service.export(7L, 2026, AccountingExportService.Format.REGISTER, DocumentLanguage.FR).content(),
            StandardCharsets.UTF_8);
        assertThat(regEn).contains("Deposit invoice", ",USD,", "0.9");
        assertThat(regFr).contains("Facture d'acompte", ";USD;", "0,9");
    }

    @Test
    void coversExportFileEqualsNegativesForeignPaidVariantsRegisterYearFilterAndExpenseLabelFallbacks() {
        AccountingExportService.ExportFile f = new AccountingExportService.ExportFile("a.txt", "text/plain", new byte[]{1, 2});
        assertThat(f.equals("other")).isFalse();
        assertThat(f.equals(new AccountingExportService.ExportFile("b.txt", "text/plain", new byte[]{1, 2}))).isFalse();
        assertThat(f.equals(new AccountingExportService.ExportFile("a.txt", "text/csv", new byte[]{1, 2}))).isFalse();
        assertThat(f.equals(new AccountingExportService.ExportFile("a.txt", "text/plain", new byte[]{9}))).isFalse();

        // Numbered invoice with null issueDate ignored; prior-year invoice skipped in register; foreign paid with & without rate; null buyer in FEC
        Invoice noDate = invoice(30L, "F2026-0030", null, "100");
        Invoice priorYear = invoice(31L, "F2025-0031", LocalDate.of(2025, 11, 1), "100");
        Invoice usdPaidRated = invoice(32L, "F2026-0032", LocalDate.of(2026, 2, 1), "100");
        usdPaidRated.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        usdPaidRated.setExchangeRate(new BigDecimal("0.90"));
        usdPaidRated.setStatus(InvoiceStatus.PAID);
        usdPaidRated.setPaidOn(LocalDate.of(2026, 2, 10));
        usdPaidRated.setBuyer(null);
        Invoice usdPaidNoRate = invoice(33L, "F2026-0033", LocalDate.of(2026, 2, 2), "200");
        usdPaidNoRate.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        usdPaidNoRate.setExchangeRate(null);
        usdPaidNoRate.setStatus(InvoiceStatus.PAID);
        usdPaidNoRate.setPaidOn(LocalDate.of(2026, 2, 12));

        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(7L))
            .thenReturn(List.of(noDate, priorYear, usdPaidRated, usdPaidNoRate));
        when(freelances.findById(7L)).thenReturn(Optional.empty());

        dev.swirlit.indezy.repository.ExpenseRepository expenseRepo = mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        dev.swirlit.indezy.model.Expense nullAmt = new dev.swirlit.indezy.model.Expense();
        nullAmt.setSpentOn(LocalDate.of(2026, 3, 1));
        dev.swirlit.indezy.model.Expense negVatBlankLabelNotes = new dev.swirlit.indezy.model.Expense();
        negVatBlankLabelNotes.setId(50L);
        negVatBlankLabelNotes.setSpentOn(LocalDate.of(2026, 3, 2));
        negVatBlankLabelNotes.setLabel("   ");
        negVatBlankLabelNotes.setNotes("   ");
        negVatBlankLabelNotes.setCategory(dev.swirlit.indezy.model.enums.ExpenseCategory.SOFTWARE);
        negVatBlankLabelNotes.setAmount(new BigDecimal("80.00"));
        negVatBlankLabelNotes.setVat(new BigDecimal("-5.00"));
        when(expenseRepo.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(
            7L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))).thenReturn(List.of(nullAmt, negVatBlankLabelNotes));
        service.setExpenses(expenseRepo);

        String fec = new String(service.export(7L, 2026, AccountingExportService.Format.FEC, DocumentLanguage.FR).content(),
            StandardCharsets.UTF_8);
        assertThat(fec).contains("90,00\t0,00\t\t\t20260210\t100,00\tUSD");
        assertThat(fec).contains("200,00\t0,00\t\t\t20260212\t200,00\tUSD");
        assertThat(fec).contains("Logiciels et abonnements");

        String reg = new String(service.export(7L, 2026, AccountingExportService.Format.REGISTER, DocumentLanguage.EN).content(),
            StandardCharsets.UTF_8);
        assertThat(reg).doesNotContain("F2025-0031").doesNotContain("F2026-0030").contains("F2026-0033");
    }
}
