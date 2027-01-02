package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.SubcontractingDtos.EntryView;
import dev.swirlit.indezy.dto.SubcontractingDtos.EntryWrite;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractingSummary;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractorView;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractorWrite;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectSubcontractor;
import dev.swirlit.indezy.model.SubcontractorEntry;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.SubcontractorEntryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SubcontractingServiceTest {

    @Mock
    private ProjectRepository projects;
    @Mock
    private ProjectSubcontractorRepository subcontractors;
    @Mock
    private SubcontractorEntryRepository entries;
    @Mock
    private InvoiceRepository invoices;
    @Mock
    private ExpenseRepository expenses;

    private SubcontractingService service;
    private Project project;

    @BeforeEach
    void setUp() {
        service = new SubcontractingService(projects, subcontractors, entries, invoices, expenses);
        Freelance f = new Freelance();
        f.setId(1L);
        project = new Project();
        project.setId(10L);
        project.setFreelance(f);
        project.setRole("Lead Architecture");
        project.setDailyRate(800);
        project.setDurationInMonths(2);

        lenient().when(projects.findById(10L)).thenReturn(Optional.of(project));
        lenient().when(invoices.findByProjectId(10L)).thenReturn(List.of());
        lenient().when(subcontractors.save(any())).thenAnswer(inv -> {
            ProjectSubcontractor s = inv.getArgument(0);
            if (s.getId() == null) {
                s.setId(100L);
            }
            return s;
        });
        lenient().when(subcontractors.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(entries.saveAndFlush(any())).thenAnswer(inv -> {
            SubcontractorEntry e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(200L);
            }
            return e;
        });
        lenient().when(expenses.saveAndFlush(any())).thenAnswer(inv -> {
            Expense e = inv.getArgument(0);
            e.setId(300L);
            return e;
        });
    }

    @Test
    void summaryComputesGrossFromInvoicesForfaitRegieAndZeroFallback() {
        ProjectSubcontractor sub = new ProjectSubcontractor();
        sub.setId(100L);
        sub.setProject(project);
        sub.setFreelanceId(1L);
        sub.setPartnerName("Partner Dev");
        SubcontractorEntry entry = new SubcontractorEntry();
        entry.setId(200L);
        entry.setSubcontractor(sub);
        entry.setEntryMonth("2026-05");
        entry.setDays(new BigDecimal("10.00"));
        entry.setCostHt(new BigDecimal("5000.00"));

        when(subcontractors.findByProjectIdOrderByIdAsc(10L)).thenReturn(List.of(sub));
        when(entries.findBySubcontractorIdInOrderByEntryMonthDescIdDesc(List.of(100L))).thenReturn(List.of(entry));

        // 1. From issued invoices (with partial credit note deducted and FX converted to EUR)
        Invoice inv = new Invoice();
        inv.setFreelanceId(1L);
        inv.setProjectId(10L);
        inv.setStatus(InvoiceStatus.PAID);
        inv.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        inv.setExchangeRate(new BigDecimal("0.900000"));
        InvoiceLine l = new InvoiceLine();
        l.setQuantity(new BigDecimal("20"));
        l.setUnitPrice(new BigDecimal("1000")); // 20,000 USD * 0.9 = 18,000 EUR
        l.setVatRate(BigDecimal.ZERO);
        inv.setLines(List.of(l));

        Invoice creditNote = new Invoice();
        creditNote.setFreelanceId(1L);
        creditNote.setProjectId(10L);
        creditNote.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        creditNote.setStatus(InvoiceStatus.ISSUED);
        InvoiceLine cnLine = new InvoiceLine();
        cnLine.setQuantity(new BigDecimal("2"));
        cnLine.setUnitPrice(new BigDecimal("1000")); // credit notes store positive lines -> subtracted (-2,000 EUR)
        cnLine.setVatRate(BigDecimal.ZERO);
        creditNote.setLines(List.of(cnLine));

        when(invoices.findByProjectId(10L)).thenReturn(List.of(inv, creditNote));

        SubcontractingSummary s1 = service.summary(1L, 10L);
        assertThat(s1.grossRevenueHt()).isEqualByComparingTo("16000.00");
        assertThat(s1.netMarginHt()).isEqualByComparingTo("11000.00");

        // 2. FORFAIT fallback
        when(invoices.findByProjectId(10L)).thenReturn(List.of());
        project.setPricingKind(OfferPricingKind.FORFAIT);
        project.setFixedBudget(20_000);
        assertThat(service.summary(1L, 10L).grossRevenueHt()).isEqualByComparingTo("20000.00");

        // 3. REGIE fallback (800 * 2 * 20 = 32000)
        project.setPricingKind(OfferPricingKind.REGIE);
        assertThat(service.summary(1L, 10L).grossRevenueHt()).isEqualByComparingTo("32000.00");

        // 4. Zero revenue fallback
        project.setDailyRate(0);
        when(subcontractors.findByProjectIdOrderByIdAsc(10L)).thenReturn(List.of());
        assertThat(service.summary(1L, 10L).netMarginPct()).isEqualByComparingTo("0.0");
    }

    @Test
    void crudSubcontractorEntriesCostDerivationLinkedExpenseAndExports() {
        SubcontractorView created = service.createSubcontractor(1L, 10L, new SubcontractorWrite(
            null, null, "  Partner SAS  ", new BigDecimal("500"), null, "DevOps", "Good", null));
        assertThat(created.partnerName()).isEqualTo("Partner SAS");

        ProjectSubcontractor sub = new ProjectSubcontractor();
        sub.setId(100L);
        sub.setProject(project);
        sub.setFreelanceId(1L);
        sub.setPartnerName("Partner SAS");
        sub.setDailyCostHt(new BigDecimal("500.00"));
        sub.setVersion(2L);
        when(subcontractors.findById(100L)).thenReturn(Optional.of(sub));
        when(entries.findBySubcontractorIdInOrderByEntryMonthDescIdDesc(List.of(100L))).thenReturn(List.of());

        // Optimistic lock guard
        assertThatThrownBy(() -> service.updateSubcontractor(1L, 10L, 100L,
            new SubcontractorWrite(null, null, "X", null, null, null, null, 1L)))
            .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(service.updateSubcontractor(1L, 10L, 100L,
            new SubcontractorWrite(null, null, "Updated", new BigDecimal("550"), null, "SRE", "  ", 2L)).role())
            .isEqualTo("SRE");

        // Entry derived from days * dailyCostHt + linkToExpense
        EntryView e1 = service.addEntry(1L, 10L, 100L, new EntryWrite(
            "2026-06", new BigDecimal("5"), null, "F-SUB-1", LocalDate.of(2026, 6, 30), true, new BigDecimal("20")));
        assertThat(e1.costHt()).isEqualByComparingTo("2750.00");
        assertThat(e1.expenseId()).isEqualTo(300L);

        // Entry derived from fixedCostHt
        sub.setDailyCostHt(null);
        sub.setFixedCostHt(new BigDecimal("3000.00"));
        EntryView e2 = service.addEntry(1L, 10L, 100L, new EntryWrite("2026-07", null, null, null, null, false, null));
        assertThat(e2.costHt()).isEqualByComparingTo("3000.00");

        // Entry with explicit costHt
        EntryView e3 = service.addEntry(1L, 10L, 100L, new EntryWrite("2026-08", null, new BigDecimal("1200"), null, null, false, null));
        assertThat(e3.costHt()).isEqualByComparingTo("1200.00");

        // Malformed month rejected with 400 FieldRejectedException (not 500 DateTimeParseException)
        assertThatThrownBy(() -> service.addEntry(1L, 10L, 100L, new EntryWrite("2026-13", null, new BigDecimal("500"), null, null, true, null)))
            .isInstanceOf(FieldRejectedException.class);

        // Missing costHt & no daily/fixed configured -> rejected
        sub.setFixedCostHt(null);
        assertThatThrownBy(() -> service.addEntry(1L, 10L, 100L, new EntryWrite("2026-09", null, null, null, null, false, null)))
            .isInstanceOf(FieldRejectedException.class);

        // Delete entry & subcontractor + exports
        SubcontractorEntry storedEntry = new SubcontractorEntry();
        storedEntry.setId(200L);
        storedEntry.setFreelanceId(1L);
        storedEntry.setSubcontractor(sub);
        when(entries.findById(200L)).thenReturn(Optional.of(storedEntry));
        service.deleteEntry(1L, 10L, 100L, 200L);
        verify(entries).delete(storedEntry);

        when(entries.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.deleteEntry(1L, 10L, 100L, 999L)).isInstanceOf(ResourceNotFoundException.class);

        when(subcontractors.findByFreelanceIdOrderByProjectIdAscIdAsc(1L)).thenReturn(List.of(sub));
        when(entries.findByFreelanceIdOrderByEntryMonthDescIdDesc(1L)).thenReturn(List.of(storedEntry));
        assertThat(service.exportSubcontractors(1L)).hasSize(1);
        assertThat(service.exportEntries(1L)).hasSize(1);

        service.deleteSubcontractor(1L, 10L, 100L);
        verify(subcontractors).delete(sub);
    }

    @Test
    void coversDraftOtherProjectEurInvoicesDefaultDurationExpenseDefaultsAndOwnershipErrors() {
        Invoice draft = new Invoice();
        draft.setFreelanceId(1L);
        draft.setProjectId(10L);
        draft.setStatus(InvoiceStatus.DRAFT);
        Invoice otherProj = new Invoice();
        otherProj.setFreelanceId(2L);
        otherProj.setProjectId(10L);
        otherProj.setStatus(InvoiceStatus.ISSUED);
        Invoice eurInv = new Invoice();
        eurInv.setFreelanceId(1L);
        eurInv.setProjectId(10L);
        eurInv.setStatus(InvoiceStatus.ISSUED);
        InvoiceLine line = new InvoiceLine();
        line.setQuantity(new BigDecimal("10"));
        line.setUnitPrice(new BigDecimal("500"));
        line.setVatRate(BigDecimal.ZERO);
        eurInv.setLines(List.of(line));
        when(invoices.findByProjectId(10L)).thenReturn(List.of(draft, otherProj, eurInv));
        when(subcontractors.findByProjectIdOrderByIdAsc(10L)).thenReturn(List.of());
        assertThat(service.summary(1L, 10L).grossRevenueHt()).isEqualByComparingTo("5000.00");

        // FORFAIT without fixedBudget & REGIE without durationInMonths
        when(invoices.findByProjectId(10L)).thenReturn(List.of());
        project.setPricingKind(OfferPricingKind.FORFAIT);
        project.setFixedBudget(null);
        project.setDurationInMonths(null);
        assertThat(service.summary(1L, 10L).grossRevenueHt()).isEqualByComparingTo("16000.00");
        project.setDailyRate(null);
        assertThat(service.summary(1L, 10L).grossRevenueHt()).isEqualByComparingTo("0.00");

        // Linked expense with default VAT (20%), null paidOn (end of month), null supplierInvoiceRef
        ProjectSubcontractor sub = new ProjectSubcontractor();
        sub.setId(100L);
        sub.setProject(project);
        sub.setFreelanceId(1L);
        sub.setPartnerName("Partner");
        when(subcontractors.findById(100L)).thenReturn(Optional.of(sub));
        EntryView linked = service.addEntry(1L, 10L, 100L,
            new EntryWrite("2026-04", null, new BigDecimal("1000"), null, null, true, null));
        assertThat(linked.expenseId()).isEqualTo(300L);

        // Wrong freelance / wrong project / wrong subcontractor rejected
        assertThatThrownBy(() -> service.summary(999L, 10L)).isInstanceOf(ResourceNotFoundException.class);
        sub.setFreelanceId(999L);
        assertThatThrownBy(() -> service.deleteSubcontractor(1L, 10L, 100L)).isInstanceOf(ResourceNotFoundException.class);
        sub.setFreelanceId(1L);
        SubcontractorEntry wrongSub = new SubcontractorEntry();
        wrongSub.setId(201L);
        wrongSub.setFreelanceId(1L);
        ProjectSubcontractor otherSub = new ProjectSubcontractor();
        otherSub.setId(101L);
        wrongSub.setSubcontractor(otherSub);
        when(entries.findById(201L)).thenReturn(Optional.of(wrongSub));
        assertThatThrownBy(() -> service.deleteEntry(1L, 10L, 100L, 201L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversNullVersionFixedCostWriteDaysWithoutDailyCostAndNullRelationsGuards() {
        // createSubcontractor with null dailyCostHt and non-null fixedCostHt
        SubcontractorView fixedOnly = service.createSubcontractor(1L, 10L, new SubcontractorWrite(
            null, null, "Fixed Co", null, new BigDecimal("4000"), null, null, null));
        assertThat(fixedOnly.fixedCostHt()).isEqualByComparingTo("4000.00");

        // updateSubcontractor with null req.version, and with null entity version + non-null req.version
        ProjectSubcontractor sub = new ProjectSubcontractor();
        sub.setId(100L);
        sub.setProject(project);
        sub.setFreelanceId(1L);
        sub.setPartnerName("Fixed Co");
        sub.setVersion(2L);
        when(subcontractors.findById(100L)).thenReturn(Optional.of(sub));
        when(entries.findBySubcontractorIdInOrderByEntryMonthDescIdDesc(List.of(100L))).thenReturn(List.of());
        service.updateSubcontractor(1L, 10L, 100L, new SubcontractorWrite(null, null, "Fixed Co", null, null, null, null, null));
        sub.setVersion(null);
        service.updateSubcontractor(1L, 10L, 100L, new SubcontractorWrite(null, null, "Fixed Co", null, null, null, null, 5L));

        // addEntry with days != null when dailyCostHt == null and fixedCostHt == null -> rejected
        sub.setDailyCostHt(null);
        sub.setFixedCostHt(null);
        assertThatThrownBy(() -> service.addEntry(1L, 10L, 100L, new EntryWrite("2026-06", new BigDecimal("5"), null, null, null, false, null)))
            .isInstanceOf(FieldRejectedException.class);

        // requireProject with null freelance; requireSub with null project or other project; deleteEntry with wrong freelance or null sub
        Project noFreelance = new Project();
        noFreelance.setId(11L);
        noFreelance.setFreelance(null);
        when(projects.findById(11L)).thenReturn(Optional.of(noFreelance));
        assertThatThrownBy(() -> service.summary(1L, 11L)).isInstanceOf(ResourceNotFoundException.class);

        sub.setProject(null);
        assertThatThrownBy(() -> service.deleteSubcontractor(1L, 10L, 100L)).isInstanceOf(ResourceNotFoundException.class);
        sub.setProject(noFreelance);
        assertThatThrownBy(() -> service.deleteSubcontractor(1L, 10L, 100L)).isInstanceOf(ResourceNotFoundException.class);

        sub.setProject(project);
        SubcontractorEntry wrongFl = new SubcontractorEntry();
        wrongFl.setId(202L);
        wrongFl.setFreelanceId(999L);
        wrongFl.setSubcontractor(sub);
        SubcontractorEntry nullSub = new SubcontractorEntry();
        nullSub.setId(203L);
        nullSub.setFreelanceId(1L);
        nullSub.setSubcontractor(null);
        when(entries.findById(202L)).thenReturn(Optional.of(wrongFl));
        when(entries.findById(203L)).thenReturn(Optional.of(nullSub));
        assertThatThrownBy(() -> service.deleteEntry(1L, 10L, 100L, 202L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.deleteEntry(1L, 10L, 100L, 203L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void rejectsForeignContactIdWhenContactRepositoryIsWired() {
        dev.swirlit.indezy.repository.ContactRepository contacts =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        service.setContacts(contacts);
        Freelance other = new Freelance();
        other.setId(99L);
        dev.swirlit.indezy.model.Contact foreign = new dev.swirlit.indezy.model.Contact();
        foreign.setId(77L);
        foreign.setFreelance(other);
        when(contacts.findById(77L)).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> service.createSubcontractor(1L, 10L, new SubcontractorWrite(
            77L, null, "Foreign Partner", new BigDecimal("500"), null, null, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);
    }
}
