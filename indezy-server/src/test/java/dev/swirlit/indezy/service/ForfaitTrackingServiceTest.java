package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ForfaitTrackingDtos.DraftedMilestoneInvoice;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneSummary;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneView;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneWrite;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeEntryView;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeEntryWrite;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeTrackingSummary;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectMilestone;
import dev.swirlit.indezy.model.ProjectTimeEntry;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.MilestoneStatus;
import dev.swirlit.indezy.model.enums.VatTreatment;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectMilestoneRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ProjectTimeEntryRepository;
import dev.swirlit.indezy.repository.UserRepository;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ForfaitTrackingServiceTest {

    @Mock
    private ProjectRepository projects;
    @Mock
    private ProjectMilestoneRepository milestones;
    @Mock
    private ProjectTimeEntryRepository timeEntries;
    @Mock
    private InvoiceRepository invoices;
    @Mock
    private InvoiceService invoiceService;
    @Mock
    private UserRepository users;

    private ForfaitTrackingService service;
    private Freelance freelance;
    private Project project;

    @BeforeEach
    void setUp() {
        service = new ForfaitTrackingService(projects, milestones, timeEntries, invoices, invoiceService, users);
        freelance = new Freelance();
        freelance.setId(1L);
        freelance.setEmail("dev@indezy.test");
        BillingIdentity b = new BillingIdentity();
        b.setVatExempt(false);
        freelance.setBilling(b);

        Client client = new Client();
        client.setId(5L);
        client.setCompanyName("Acme");

        project = new Project();
        project.setId(10L);
        project.setFreelance(freelance);
        project.setClient(client);
        project.setRole("Refonte API");
        project.setFixedBudget(10_000);

        lenient().when(projects.findById(10L)).thenReturn(Optional.of(project));
        lenient().when(milestones.save(any())).thenAnswer(inv -> {
            ProjectMilestone m = inv.getArgument(0);
            if (m.getId() == null) {
                m.setId(100L);
            }
            return m;
        });
        lenient().when(milestones.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(timeEntries.save(any())).thenAnswer(inv -> {
            ProjectTimeEntry e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(200L);
            }
            return e;
        });
    }

    @Test
    void milestoneCrudListingCapCheckAndInvoiceDrafting() {
        ProjectMilestone m1 = new ProjectMilestone();
        m1.setId(1L);
        m1.setProject(project);
        m1.setFreelanceId(1L);
        m1.setTitle("Acompte");
        m1.setPercentage(new BigDecimal("40.00"));
        m1.setAmountHt(new BigDecimal("4000.00"));
        m1.setInvoiceId(501L);
        m1.setStatus(MilestoneStatus.INVOICED);

        ProjectMilestone m2 = new ProjectMilestone();
        m2.setId(2L);
        m2.setProject(project);
        m2.setFreelanceId(1L);
        m2.setTitle("Livraison");
        m2.setAmountHt(new BigDecimal("7000.00"));
        m2.setInvoiceId(502L);
        m2.setStatus(MilestoneStatus.PLANNED);

        Invoice paid = new Invoice();
        paid.setId(501L);
        paid.setStatus(InvoiceStatus.PAID);
        Invoice issued = new Invoice();
        issued.setId(502L);
        issued.setStatus(InvoiceStatus.ISSUED);

        when(milestones.findByProjectIdOrderBySortOrderAscIdAsc(10L)).thenReturn(List.of(m1, m2));
        when(invoices.findAllById(List.of(501L, 502L))).thenReturn(List.of(paid, issued));

        MilestoneSummary summary = service.listMilestones(1L, 10L);
        assertThat(summary.paidHt()).isEqualByComparingTo("4000.00");
        assertThat(summary.invoicedHt()).isEqualByComparingTo("11000.00");
        assertThat(summary.exceedsBudget()).isTrue();

        // Create by percentage (30%), cap check rejects >100% unless allowOver100Pct=true
        when(milestones.findByProjectIdOrderBySortOrderAscIdAsc(10L)).thenReturn(List.of(m1));
        MilestoneView created = service.createMilestone(1L, 10L, new MilestoneWrite(
            "Recette", new BigDecimal("30"), null, LocalDate.of(2026, 7, 1), MilestoneStatus.READY, null, false, null));
        assertThat(created.amountHt()).isEqualByComparingTo("3000.00");
        assertThat(created.status()).isEqualTo(MilestoneStatus.READY);

        assertThatThrownBy(() -> service.createMilestone(1L, 10L, new MilestoneWrite(
            "Over", new BigDecimal("70"), null, null, null, null, false, null)))
            .isInstanceOf(FieldRejectedException.class);
        assertThat(service.createMilestone(1L, 10L, new MilestoneWrite(
            "OverAllowed", new BigDecimal("70"), null, null, MilestoneStatus.PAID, 5, true, null)).status())
            .isEqualTo(MilestoneStatus.PLANNED);

        // Missing amount and percentage, or non-positive percentage rejected
        assertThatThrownBy(() -> service.createMilestone(1L, 10L, new MilestoneWrite(
            "Empty", null, null, null, null, null, false, null)))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.createMilestone(1L, 10L, new MilestoneWrite(
            "ZeroPct", BigDecimal.ZERO, null, null, null, null, false, null)))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.createMilestone(1L, 10L, new MilestoneWrite(
            "NegPct", new BigDecimal("-10"), null, null, null, null, false, null)))
            .isInstanceOf(FieldRejectedException.class);

        // Update guards: optimistic lock + linked invoice
        ProjectMilestone editable = new ProjectMilestone();
        editable.setId(3L);
        editable.setProject(project);
        editable.setFreelanceId(1L);
        editable.setVersion(2L);
        editable.setTitle("Draft");
        editable.setAmountHt(new BigDecimal("2000"));
        editable.setStatus(MilestoneStatus.PLANNED);
        when(milestones.findById(3L)).thenReturn(Optional.of(editable));

        assertThatThrownBy(() -> service.updateMilestone(1L, 10L, 3L, new MilestoneWrite(
            "Stale", null, new BigDecimal("2500"), null, null, null, false, 99L)))
            .isInstanceOf(OptimisticLockingFailureException.class);

        MilestoneView updated = service.updateMilestone(1L, 10L, 3L, new MilestoneWrite(
            "Updated", null, new BigDecimal("2500"), LocalDate.of(2026, 8, 1), MilestoneStatus.READY, 2, false, 2L));
        assertThat(updated.percentage()).isEqualByComparingTo("25.00");

        // Draft invoice for milestone
        InvoiceDtos.Invoice invDto = new InvoiceDtos.Invoice(
            900L, InvoiceKind.INVOICE, "F2026-9", InvoiceStatus.DRAFT, false, null, null, null, null,
            5L, "Acme", 10L, "Refonte API", null, null, null, null, null, DocumentLanguage.FR, null,
            List.of(), new BigDecimal("2500"), new BigDecimal("500"), new BigDecimal("3000"), null, null,
            null, InvoiceCurrency.EUR, null, new BigDecimal("2500"), new BigDecimal("3000"), null, 0L,
            BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("3000"), VatTreatment.STANDARD_FR);
        when(invoiceService.create(eq(1L), any())).thenReturn(invDto);

        DraftedMilestoneInvoice drafted = service.draftInvoice(1L, 10L, 3L);
        assertThat(drafted.milestone().invoiceId()).isEqualTo(900L);
        assertThat(drafted.milestone().status()).isEqualTo(MilestoneStatus.INVOICED);

        Invoice draft900 = new Invoice();
        draft900.setId(900L);
        draft900.setStatus(InvoiceStatus.DRAFT);
        when(invoices.findById(900L)).thenReturn(Optional.of(draft900));

        // Cannot edit, delete, or re-draft once linked to an active invoice
        assertThatThrownBy(() -> service.updateMilestone(1L, 10L, 3L, new MilestoneWrite(
            "Blocked", null, new BigDecimal("2500"), null, null, null, false, null)))
            .isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.deleteMilestone(1L, 10L, 3L)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.draftInvoice(1L, 10L, 3L)).isInstanceOf(InvalidStateException.class);

        // Delete unlinked milestone & export
        editable.setInvoiceId(null);
        service.deleteMilestone(1L, 10L, 3L);
        verify(milestones).delete(editable);

        when(milestones.findByFreelanceIdOrderByProjectIdAscSortOrderAscIdAsc(1L)).thenReturn(List.of(m1));
        assertThat(service.exportMilestones(1L)).hasSize(1);
    }

    @Test
    void creditedMilestoneInvoiceReturnsToReadyAllowsReDraftingAndUsesConfiguredVatRate() {
        freelance.getBilling().setVatExempt(false);
        freelance.getBilling().setVatRate(10.0);

        ProjectMilestone credited = new ProjectMilestone();
        credited.setId(4L);
        credited.setProject(project);
        credited.setFreelanceId(1L);
        credited.setTitle("Phase 1");
        credited.setPercentage(new BigDecimal("50.00"));
        credited.setAmountHt(new BigDecimal("5000.00"));
        credited.setInvoiceId(601L);
        credited.setStatus(MilestoneStatus.INVOICED);

        Invoice creditedInv = new Invoice();
        creditedInv.setId(601L);
        creditedInv.setStatus(InvoiceStatus.CREDITED);

        when(milestones.findByProjectIdOrderBySortOrderAscIdAsc(10L)).thenReturn(List.of(credited));
        when(invoices.findAllById(List.of(601L))).thenReturn(List.of(creditedInv));

        MilestoneSummary summary = service.listMilestones(1L, 10L);
        assertThat(summary.invoicedHt()).isEqualByComparingTo("0.00");
        assertThat(summary.milestones()).singleElement().satisfies(v -> assertThat(v.status()).isEqualTo(MilestoneStatus.READY));

        // Re-drafting after credit note succeeds and applies the configured 10% VAT rate
        when(milestones.findById(4L)).thenReturn(Optional.of(credited));
        when(invoices.findById(601L)).thenReturn(Optional.of(creditedInv));
        InvoiceDtos.Invoice newInv = new InvoiceDtos.Invoice(
            901L, InvoiceKind.INVOICE, null, InvoiceStatus.DRAFT, false, null, null, null, null,
            5L, "Acme", 10L, "Refonte API", null, null, null, null, null, DocumentLanguage.FR, null,
            List.of(), new BigDecimal("5000"), new BigDecimal("500"), new BigDecimal("5500"), null, null,
            null, InvoiceCurrency.EUR, null, new BigDecimal("5000"), new BigDecimal("5500"), null, 0L,
            BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("5500"), VatTreatment.STANDARD_FR);
        org.mockito.ArgumentCaptor<InvoiceDtos.Draft> draftCap = org.mockito.ArgumentCaptor.forClass(InvoiceDtos.Draft.class);
        when(invoiceService.create(eq(1L), draftCap.capture())).thenReturn(newInv);

        DraftedMilestoneInvoice redrafted = service.draftInvoice(1L, 10L, 4L);
        assertThat(redrafted.milestone().invoiceId()).isEqualTo(901L);
        assertThat(draftCap.getValue().lines()).singleElement()
            .satisfies(line -> assertThat(line.vatRate()).isEqualByComparingTo("10.00"));
    }

    @Test
    void timeTrackingComputesHealthyWatchDangerNeutralAndSupportsCrud() {
        User u = new User();
        u.setTargetDailyRate(700);
        when(users.findByEmail("dev@indezy.test")).thenReturn(Optional.of(u));

        ProjectTimeEntry e1 = new ProjectTimeEntry();
        e1.setId(200L);
        e1.setProject(project);
        e1.setFreelanceId(1L);
        e1.setWorkedOn(LocalDate.of(2026, 6, 1));
        e1.setDays(new BigDecimal("10.00")); // 10,000 / 10 = 1000 >= 700 -> HEALTHY
        when(timeEntries.findByProjectIdOrderByWorkedOnDescIdDesc(10L)).thenReturn(List.of(e1));

        TimeTrackingSummary healthy = service.listTimeEntries(1L, 10L);
        assertThat(healthy.effectiveDailyRate()).isEqualByComparingTo("1000.00");
        assertThat(healthy.health()).isEqualTo("HEALTHY");

        // WATCH (between 85% and 100% of target)
        project.setDailyRate(700);
        e1.setDays(new BigDecimal("16.00")); // 10000 / 16 = 625 (89% of 700)
        assertThat(service.listTimeEntries(1L, 10L).health()).isEqualTo("WATCH");

        // DANGER (<85% of target)
        e1.setDays(new BigDecimal("25.00")); // 10000 / 25 = 400
        assertThat(service.listTimeEntries(1L, 10L).health()).isEqualTo("DANGER");

        // Non-positive project dailyRate & user targetDailyRate -> neutral health with null target
        project.setDailyRate(0);
        u.setTargetDailyRate(0);
        assertThat(service.listTimeEntries(1L, 10L).health()).isEqualTo("NEUTRAL");

        // NEUTRAL (no entries)
        when(timeEntries.findByProjectIdOrderByWorkedOnDescIdDesc(10L)).thenReturn(List.of());
        assertThat(service.listTimeEntries(1L, 10L).health()).isEqualTo("NEUTRAL");

        // Add, delete, export
        TimeEntryView added = service.addTimeEntry(1L, 10L,
            new TimeEntryWrite(LocalDate.of(2026, 6, 5), new BigDecimal("1.5"), "  Dev API  "));
        assertThat(added.note()).isEqualTo("Dev API");

        when(timeEntries.findById(200L)).thenReturn(Optional.of(e1));
        service.deleteTimeEntry(1L, 10L, 200L);
        verify(timeEntries).delete(e1);

        when(timeEntries.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.deleteTimeEntry(1L, 10L, 999L)).isInstanceOf(ResourceNotFoundException.class);

        when(timeEntries.findByFreelanceIdOrderByWorkedOnDescIdDesc(1L)).thenReturn(List.of(e1));
        assertThat(service.exportTimeEntries(1L)).hasSize(1);
    }

    @Test
    void rejectsNonPositivePercentageWithAmountCoversMiddlemanVatExemptAndEdgeGuards() {
        // Negative/zero percentage paired with explicit amountHt must be rejected
        assertThatThrownBy(() -> service.createMilestone(1L, 10L, new MilestoneWrite(
            "BadPct", new BigDecimal("-5"), new BigDecimal("2000"), null, null, null, false, null)))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.createMilestone(1L, 10L, new MilestoneWrite(
            "ZeroPctWithAmt", BigDecimal.ZERO, new BigDecimal("2000"), null, null, null, false, null)))
            .isInstanceOf(FieldRejectedException.class);

        // Middleman billing, vatExempt=true, and null percentage (no percentage suffix)
        Client esn = new Client();
        esn.setId(88L);
        esn.setCompanyName("ESN Partner");
        project.setMiddleman(esn);
        project.setFixedBudget(null);
        freelance.getBilling().setVatExempt(true);

        ProjectMilestone mNoPct = new ProjectMilestone();
        mNoPct.setId(9L);
        mNoPct.setProject(project);
        mNoPct.setFreelanceId(1L);
        mNoPct.setTitle("Fixed Step");
        mNoPct.setAmountHt(new BigDecimal("1500.00"));
        mNoPct.setStatus(MilestoneStatus.READY);
        when(milestones.findById(9L)).thenReturn(Optional.of(mNoPct));

        InvoiceDtos.Invoice draftResp = new InvoiceDtos.Invoice(
            910L, InvoiceKind.INVOICE, null, InvoiceStatus.DRAFT, false, null, null, null, null,
            88L, "ESN Partner", 10L, "Refonte API", null, null, null, null, null, DocumentLanguage.FR, null,
            List.of(), new BigDecimal("1500"), BigDecimal.ZERO, new BigDecimal("1500"), null, null,
            null, InvoiceCurrency.EUR, null, new BigDecimal("1500"), new BigDecimal("1500"), null, 0L,
            BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("1500"), VatTreatment.STANDARD_FR);
        org.mockito.ArgumentCaptor<InvoiceDtos.Draft> cap = org.mockito.ArgumentCaptor.forClass(InvoiceDtos.Draft.class);
        when(invoiceService.create(eq(1L), cap.capture())).thenReturn(draftResp);

        service.draftInvoice(1L, 10L, 9L);
        assertThat(cap.getValue().clientId()).isEqualTo(88L);
        assertThat(cap.getValue().lines()).singleElement().satisfies(line -> {
            assertThat(line.vatRate()).isEqualByComparingTo("0");
            assertThat(line.description()).isEqualTo("Refonte API — Fixed Step");
        });

        // No client and no middleman -> InvalidStateException
        project.setMiddleman(null);
        project.setClient(null);
        mNoPct.setInvoiceId(null);
        assertThatThrownBy(() -> service.draftInvoice(1L, 10L, 9L)).isInstanceOf(InvalidStateException.class);

        // No budget -> listMilestones + listTimeEntries NEUTRAL + blank time note becomes null + wrong freelance 404
        when(milestones.findByProjectIdOrderBySortOrderAscIdAsc(10L)).thenReturn(List.of(mNoPct));
        assertThat(service.listMilestones(1L, 10L).fixedBudget()).isEqualByComparingTo("0.00");
        assertThat(service.createMilestone(1L, 10L, new MilestoneWrite(
            "NoBudget", null, new BigDecimal("500"), null, MilestoneStatus.INVOICED, null, false, null)).percentage()).isNull();

        when(timeEntries.findByProjectIdOrderByWorkedOnDescIdDesc(10L)).thenReturn(List.of());
        when(users.findByEmail("dev@indezy.test")).thenReturn(Optional.empty());
        assertThat(service.listTimeEntries(1L, 10L).health()).isEqualTo("NEUTRAL");
        assertThat(service.addTimeEntry(1L, 10L, new TimeEntryWrite(LocalDate.of(2026, 6, 6), BigDecimal.ONE, "   ")).note()).isNull();

        assertThatThrownBy(() -> service.listMilestones(999L, 10L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void deletedDraftInvoiceUnlocksMilestoneAndNullVatRateDefaultsToTwentyPercent() {
        freelance.getBilling().setVatExempt(false);
        freelance.getBilling().setVatRate(null);

        ProjectMilestone orphaned = new ProjectMilestone();
        orphaned.setId(11L);
        orphaned.setProject(project);
        orphaned.setFreelanceId(1L);
        orphaned.setTitle("Jalon orphelin");
        orphaned.setPercentage(new BigDecimal("20.00"));
        orphaned.setAmountHt(new BigDecimal("2000.00"));
        orphaned.setInvoiceId(777L);
        orphaned.setStatus(MilestoneStatus.INVOICED);

        when(milestones.findByProjectIdOrderBySortOrderAscIdAsc(10L)).thenReturn(List.of(orphaned));
        when(invoices.findAllById(List.of(777L))).thenReturn(List.of());

        MilestoneSummary summary = service.listMilestones(1L, 10L);
        assertThat(summary.invoicedHt()).isEqualByComparingTo("0.00");
        assertThat(summary.milestones()).singleElement().satisfies(v -> assertThat(v.status()).isEqualTo(MilestoneStatus.READY));

        // Deleted draft unlocks editing, re-drafting, and deleting
        when(milestones.findById(11L)).thenReturn(Optional.of(orphaned));
        when(invoices.findById(777L)).thenReturn(Optional.empty());

        MilestoneView edited = service.updateMilestone(1L, 10L, 11L, new MilestoneWrite(
            "Jalon repris", new BigDecimal("25"), null, null, MilestoneStatus.PAID, null, false, null));
        assertThat(edited.title()).isEqualTo("Jalon repris");
        assertThat(edited.amountHt()).isEqualByComparingTo("2500.00");

        InvoiceDtos.Invoice redraftedInv = new InvoiceDtos.Invoice(
            902L, InvoiceKind.INVOICE, null, InvoiceStatus.DRAFT, false, null, null, null, null,
            5L, "Acme", 10L, "Refonte API", null, null, null, null, null, DocumentLanguage.FR, null,
            List.of(), new BigDecimal("2500"), new BigDecimal("500"), new BigDecimal("3000"), null, null,
            null, InvoiceCurrency.EUR, null, new BigDecimal("2500"), new BigDecimal("3000"), null, 0L,
            BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("3000"), VatTreatment.STANDARD_FR);
        org.mockito.ArgumentCaptor<InvoiceDtos.Draft> draftCap = org.mockito.ArgumentCaptor.forClass(InvoiceDtos.Draft.class);
        when(invoiceService.create(eq(1L), draftCap.capture())).thenReturn(redraftedInv);

        DraftedMilestoneInvoice drafted = service.draftInvoice(1L, 10L, 11L);
        assertThat(drafted.milestone().invoiceId()).isEqualTo(902L);
        assertThat(draftCap.getValue().lines()).singleElement()
            .satisfies(line -> assertThat(line.vatRate()).isEqualByComparingTo("20.00"));

        // If 902L is deleted too, deleteMilestone succeeds
        when(invoices.findById(902L)).thenReturn(Optional.empty());
        service.deleteMilestone(1L, 10L, 11L);
        verify(milestones).delete(orphaned);

        // Edge guards: wrong project/freelance on milestone & time entry, zero target/budget
        Project other = new Project();
        other.setId(99L);
        ProjectMilestone foreignM = new ProjectMilestone();
        foreignM.setId(12L);
        foreignM.setProject(other);
        foreignM.setFreelanceId(1L);
        when(milestones.findById(12L)).thenReturn(Optional.of(foreignM));
        assertThatThrownBy(() -> service.deleteMilestone(1L, 10L, 12L)).isInstanceOf(ResourceNotFoundException.class);

        ProjectTimeEntry foreignT = new ProjectTimeEntry();
        foreignT.setId(201L);
        foreignT.setProject(other);
        foreignT.setFreelanceId(1L);
        when(timeEntries.findById(201L)).thenReturn(Optional.of(foreignT));
        assertThatThrownBy(() -> service.deleteTimeEntry(1L, 10L, 201L)).isInstanceOf(ResourceNotFoundException.class);

        project.setFixedBudget(0);
        project.setDailyRate(0);
        User zeroRateUser = new User();
        zeroRateUser.setTargetDailyRate(0);
        when(users.findByEmail("dev@indezy.test")).thenReturn(Optional.of(zeroRateUser));
        ProjectTimeEntry entry = new ProjectTimeEntry();
        entry.setId(202L);
        entry.setProject(project);
        entry.setFreelanceId(1L);
        entry.setDays(BigDecimal.ONE);
        when(timeEntries.findByProjectIdOrderByWorkedOnDescIdDesc(10L)).thenReturn(List.of(entry));
        TimeTrackingSummary zeroBudget = service.listTimeEntries(1L, 10L);
        assertThat(zeroBudget.effectiveDailyRate()).isNull();
        assertThat(zeroBudget.targetDailyRate()).isNull();
        assertThat(zeroBudget.health()).isEqualTo("NEUTRAL");
    }

    @Test
    void coversNullPercentageCapNullVersionNullEmailAndForeignOwnershipGuards() {
        project.setFixedBudget(10_000);
        ProjectMilestone noPct = new ProjectMilestone();
        noPct.setId(13L);
        noPct.setProject(project);
        noPct.setFreelanceId(1L);
        noPct.setTitle("Base");
        noPct.setPercentage(null);
        noPct.setAmountHt(new BigDecimal("12000.00"));
        noPct.setStatus(MilestoneStatus.PLANNED);
        when(milestones.findByProjectIdOrderBySortOrderAscIdAsc(10L)).thenReturn(List.of(noPct));
        assertThat(service.listMilestones(1L, 10L).exceedsBudget()).isTrue();
        noPct.setAmountHt(new BigDecimal("2000.00"));
        assertThat(service.listMilestones(1L, 10L).exceedsBudget()).isFalse();
        assertThat(service.createMilestone(1L, 10L, new MilestoneWrite(
            "Add", new BigDecimal("50"), null, null, null, null, false, null)).percentage())
            .isEqualByComparingTo("50.00");

        noPct.setVersion(null);
        when(milestones.findById(13L)).thenReturn(Optional.of(noPct));
        MilestoneView unchangedStatus = service.updateMilestone(1L, 10L, 13L, new MilestoneWrite(
            "Edited", null, new BigDecimal("3000"), null, MilestoneStatus.INVOICED, null, false, 1L));
        assertThat(unchangedStatus.status()).isEqualTo(MilestoneStatus.PLANNED);

        assertThat(service.addTimeEntry(1L, 10L, new TimeEntryWrite(LocalDate.of(2026, 6, 7), BigDecimal.ONE, null)).note()).isNull();
        freelance.setEmail(null);
        project.setDailyRate(null);
        ProjectTimeEntry entry = new ProjectTimeEntry();
        entry.setId(202L);
        entry.setProject(project);
        entry.setFreelanceId(1L);
        entry.setDays(BigDecimal.ONE);
        when(timeEntries.findByProjectIdOrderByWorkedOnDescIdDesc(10L)).thenReturn(List.of(entry));
        TimeTrackingSummary noTarget = service.listTimeEntries(1L, 10L);
        assertThat(noTarget.effectiveDailyRate()).isEqualByComparingTo("10000.00");
        assertThat(noTarget.health()).isEqualTo("NEUTRAL");

        ProjectMilestone otherFreelanceM = new ProjectMilestone();
        otherFreelanceM.setId(14L);
        otherFreelanceM.setProject(project);
        otherFreelanceM.setFreelanceId(99L);
        when(milestones.findById(14L)).thenReturn(Optional.of(otherFreelanceM));
        assertThatThrownBy(() -> service.deleteMilestone(1L, 10L, 14L)).isInstanceOf(ResourceNotFoundException.class);

        ProjectTimeEntry nullProjT = new ProjectTimeEntry();
        nullProjT.setId(203L);
        nullProjT.setFreelanceId(1L);
        nullProjT.setProject(null);
        when(timeEntries.findById(203L)).thenReturn(Optional.of(nullProjT));
        assertThatThrownBy(() -> service.deleteTimeEntry(1L, 10L, 203L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversRemainingBudgetOverrunResolveAmountFallbackAndOwnershipBranches() {
        // totalPct <= 100 but totalHt > fixedBudget -> exceedsBudget = true
        ProjectMilestone pctBelowButOverBudget = new ProjectMilestone();
        pctBelowButOverBudget.setId(21L);
        pctBelowButOverBudget.setProject(project);
        pctBelowButOverBudget.setFreelanceId(1L);
        pctBelowButOverBudget.setTitle("Over");
        pctBelowButOverBudget.setPercentage(new BigDecimal("50.00"));
        pctBelowButOverBudget.setAmountHt(new BigDecimal("12000.00"));
        pctBelowButOverBudget.setStatus(MilestoneStatus.PLANNED);
        when(milestones.findByProjectIdOrderBySortOrderAscIdAsc(10L)).thenReturn(List.of(pctBelowButOverBudget));
        assertThat(service.listMilestones(1L, 10L).exceedsBudget()).isTrue();

        // amountHt == 0 with valid pct > 0 falls through to percentage calculation; pct > 0 with null/zero budget rejected
        MilestoneView fromPct = service.createMilestone(1L, 10L, new MilestoneWrite(
            "FallbackPct", new BigDecimal("20"), BigDecimal.ZERO, null, null, null, false, null));
        assertThat(fromPct.amountHt()).isEqualByComparingTo("2000.00");

        project.setFixedBudget(0);
        assertThatThrownBy(() -> service.createMilestone(1L, 10L, new MilestoneWrite(
            "NoBudgetPct", new BigDecimal("20"), null, null, null, null, false, null)))
            .isInstanceOf(FieldRejectedException.class);
        assertThat(service.createMilestone(1L, 10L, new MilestoneWrite(
            "ZeroBudgetAmt", null, new BigDecimal("500"), null, null, null, false, null)).percentage()).isNull();
        project.setFixedBudget(null);
        assertThatThrownBy(() -> service.createMilestone(1L, 10L, new MilestoneWrite(
            "NullBudgetPct", new BigDecimal("20"), null, null, null, null, false, null)))
            .isInstanceOf(FieldRejectedException.class);

        // Update excludes self from cap check
        project.setFixedBudget(10_000);
        when(milestones.findById(21L)).thenReturn(Optional.of(pctBelowButOverBudget));
        MilestoneView selfUpdate = service.updateMilestone(1L, 10L, 21L, new MilestoneWrite(
            "SelfCap", new BigDecimal("80"), null, null, null, null, false, null));
        assertThat(selfUpdate.percentage()).isEqualByComparingTo("80.00");

        // User with null targetDailyRate + time entry wrong freelanceId + milestone null project + project null freelance
        User nullTargetUser = new User();
        nullTargetUser.setTargetDailyRate(null);
        when(users.findByEmail("dev@indezy.test")).thenReturn(Optional.of(nullTargetUser));
        project.setDailyRate(null);
        when(timeEntries.findByProjectIdOrderByWorkedOnDescIdDesc(10L)).thenReturn(List.of());
        assertThat(service.listTimeEntries(1L, 10L).targetDailyRate()).isNull();

        ProjectTimeEntry wrongOwnerT = new ProjectTimeEntry();
        wrongOwnerT.setId(204L);
        wrongOwnerT.setFreelanceId(99L);
        wrongOwnerT.setProject(project);
        when(timeEntries.findById(204L)).thenReturn(Optional.of(wrongOwnerT));
        assertThatThrownBy(() -> service.deleteTimeEntry(1L, 10L, 204L)).isInstanceOf(ResourceNotFoundException.class);

        ProjectMilestone nullProjM = new ProjectMilestone();
        nullProjM.setId(22L);
        nullProjM.setFreelanceId(1L);
        nullProjM.setProject(null);
        when(milestones.findById(22L)).thenReturn(Optional.of(nullProjM));
        assertThatThrownBy(() -> service.deleteMilestone(1L, 10L, 22L)).isInstanceOf(ResourceNotFoundException.class);

        when(milestones.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.deleteMilestone(1L, 10L, 404L)).isInstanceOf(ResourceNotFoundException.class);

        Project noOwner = new Project();
        noOwner.setId(55L);
        when(projects.findById(55L)).thenReturn(Optional.of(noOwner));
        assertThatThrownBy(() -> service.listMilestones(1L, 55L)).isInstanceOf(ResourceNotFoundException.class);
        when(projects.findById(56L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.listMilestones(1L, 56L)).isInstanceOf(ResourceNotFoundException.class);
    }
}
