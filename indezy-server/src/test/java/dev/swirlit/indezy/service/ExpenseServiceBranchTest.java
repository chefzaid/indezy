package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.ExpenseReceipt;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExpenseServiceBranchTest {

    @Test
    void coversCsvExportFormulaSafetyAndSummariesAcrossStatuses() {
        ExpenseRepository expenses = mock(ExpenseRepository.class);
        ExpenseReceiptRepository receipts = mock(ExpenseReceiptRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        ExpenseService service = new ExpenseService(expenses, receipts, freelances, projects, clock, users);

        Expense e1 = new Expense();
        e1.setId(1L);
        e1.setSpentOn(LocalDate.of(2026, 10, 1));
        e1.setCategory(ExpenseCategory.TRAVEL);
        e1.setLabel("=SUM(A1)");
        e1.setNotes("+note;\"quoted\"");
        e1.setProjectRole("-Mission");
        e1.setAmount(new BigDecimal("120.00"));
        e1.setVat(new BigDecimal("20.00"));
        e1.setVatRate(new BigDecimal("20.0"));
        e1.setRebillable(true);
        e1.setInvoiceId(99L);

        Expense e2 = new Expense();
        e2.setId(2L);
        e2.setSpentOn(LocalDate.of(2026, 10, 5));
        e2.setCategory(ExpenseCategory.MILEAGE);
        e2.setLabel("@trip");
        e2.setAmount(new BigDecimal("50.00"));
        e2.setVat(BigDecimal.ZERO);
        e2.setDistanceKm(80);
        e2.setRebillable(true);

        when(expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(eq(1L), any(), any()))
            .thenReturn(List.of(e1, e2));

        String frCsv = new String(service.exportCsv(1L, 2026, 10, DocumentLanguage.FR).content(), StandardCharsets.UTF_8);
        assertThat(frCsv).contains("'=SUM(A1)", "'-Mission", "'@trip", "Oui", "80");
        String enCsv = new String(service.exportCsv(1L, 2026, null, DocumentLanguage.EN).content(), StandardCharsets.UTF_8);
        assertThat(enCsv).contains("Excl. VAT (EUR)", "Yes", "No");

        // Summary: SASU recovering VAT vs Micro VAT-exempt
        BillingIdentity sasu = new BillingIdentity();
        sasu.setLegalForm(LegalForm.SASU);
        sasu.setVatExempt(false);
        Freelance f = new Freelance();
        f.setId(1L);
        f.setBilling(sasu);
        when(freelances.findById(1L)).thenReturn(Optional.of(f));
        ExpenseDtos.Summary s1 = service.summary(1L, 2026);
        assertThat(s1.deductible()).isPositive();
        assertThat(s1.rebilled()).isEqualByComparingTo("120.00");
        assertThat(s1.toRebill()).isEqualByComparingTo("50.00");

        sasu.setLegalForm(LegalForm.MICRO_ENTREPRISE);
        sasu.setVatExempt(true);
        ExpenseDtos.Summary s2 = service.summary(1L, 2026);
        assertThat(s2.deductible()).isEqualByComparingTo("0.00");
    }

    @Test
    void coversReceiptUploadsValidationsMileagePricingAndErrors() throws Exception {
        ExpenseRepository expenses = mock(ExpenseRepository.class);
        ExpenseReceiptRepository receipts = mock(ExpenseReceiptRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        MalwareScanner scanner = mock(MalwareScanner.class);
        Transactions tx = mock(Transactions.class);
        when(tx.write(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        when(tx.read(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);

        ExpenseService service = new ExpenseService(expenses, receipts, freelances, projects, clock, users);
        service.setReceiptUploadSupport(scanner, tx);

        assertThatThrownBy(() -> service.uploadReceipt(1L, null)).isInstanceOf(IllegalArgumentException.class);
        MockMultipartFile empty = new MockMultipartFile("f", "r.png", "image/png", new byte[0]);
        assertThatThrownBy(() -> service.uploadReceipt(1L, empty)).isInstanceOf(IllegalArgumentException.class);

        ByteArrayOutputStream pngBytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", pngBytes);
        MockMultipartFile png = new MockMultipartFile("f", "r.png", "image/png", pngBytes.toByteArray());
        when(scanner.scan(any())).thenReturn(Optional.of("EICAR"));
        assertThatThrownBy(() -> service.uploadReceipt(1L, png)).isInstanceOf(IllegalArgumentException.class);

        when(scanner.scan(any())).thenReturn(Optional.empty());
        when(receipts.countByFreelanceIdAndExpenseIdIsNull(1L)).thenReturn((long) ExpenseService.MAX_UNATTACHED_RECEIPTS);
        assertThatThrownBy(() -> service.uploadReceipt(1L, png)).isInstanceOf(InvalidStateException.class);

        when(receipts.countByFreelanceIdAndExpenseIdIsNull(1L)).thenReturn(0L);
        when(receipts.save(any())).thenAnswer(inv -> {
            ExpenseReceipt r = inv.getArgument(0);
            r.setId(42L);
            return r;
        });
        assertThat(service.uploadReceipt(1L, png).id()).isEqualTo(42L);
        service.dropUnattachedReceipts();
        verify(receipts).deleteUnattachedBefore(any());

        // Validation error branches in write/writeCommon/receiptFor/unbilled
        ExpenseDtos.Draft noAmount = new ExpenseDtos.Draft(LocalDate.of(2026, 10, 1), "L", ExpenseCategory.TRAVEL,
            null, null, null, null, null, 1L, false, null, null);
        assertThatThrownBy(() -> service.create(1L, noAmount)).isInstanceOf(IllegalArgumentException.class);

        ExpenseDtos.Draft badVatRate = new ExpenseDtos.Draft(LocalDate.of(2026, 10, 1), "L", ExpenseCategory.TRAVEL,
            BigDecimal.TEN, null, new BigDecimal("17"), null, null, 1L, false, null, null);
        assertThatThrownBy(() -> service.create(1L, badVatRate)).isInstanceOf(IllegalArgumentException.class);

        ExpenseDtos.Draft vatTooHigh = new ExpenseDtos.Draft(LocalDate.of(2026, 10, 1), "L", ExpenseCategory.TRAVEL,
            BigDecimal.TEN, new BigDecimal("20"), null, null, null, 1L, false, null, null);
        assertThatThrownBy(() -> service.create(1L, vatTooHigh)).isInstanceOf(IllegalArgumentException.class);

        ExpenseDtos.Draft rebillNoProj = new ExpenseDtos.Draft(LocalDate.of(2026, 10, 1), "L", ExpenseCategory.TRAVEL,
            BigDecimal.TEN, BigDecimal.ONE, null, null, null, 1L, true, null, null);
        assertThatThrownBy(() -> service.create(1L, rebillNoProj)).isInstanceOf(IllegalArgumentException.class);

        ExpenseDtos.Draft noReceipt = new ExpenseDtos.Draft(LocalDate.of(2026, 10, 1), "L", ExpenseCategory.TRAVEL,
            BigDecimal.TEN, BigDecimal.ONE, null, null, null, null, false, null, null);
        assertThatThrownBy(() -> service.create(1L, noReceipt)).isInstanceOf(IllegalArgumentException.class);
        assertMileageLifecycle(service, expenses, freelances, projects, users);
    }

    private static void assertMileageLifecycle(ExpenseService service, ExpenseRepository expenses,
                                               FreelanceRepository freelances, ProjectRepository projects,
                                               UserRepository users) {
        Freelance f = new Freelance();
        f.setId(1L);
        f.setEmail("z@ex.com");
        User mopedUser = new User();
        mopedUser.setEmail("z@ex.com");
        mopedUser.setVehicleType(VehicleType.MOPED);
        Project proj = new Project();
        proj.setId(5L);
        proj.setRole("Dev");
        proj.setFreelance(f);
        when(freelances.findById(1L)).thenReturn(Optional.of(f));
        when(users.findByEmail("z@ex.com")).thenReturn(Optional.of(mopedUser));
        when(projects.findById(5L)).thenReturn(Optional.of(proj));
        when(expenses.save(any())).thenAnswer(inv -> {
            Expense e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(10L);
            }
            return e;
        });
        when(expenses.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        Expense driven = new Expense();
        driven.setId(10L);
        driven.setFreelanceId(1L);
        driven.setSpentOn(LocalDate.of(2025, 12, 20));
        driven.setCategory(ExpenseCategory.MILEAGE);
        driven.setDistanceKm(50);
        driven.setVehicleType(VehicleType.MOPED);
        driven.setAmount(BigDecimal.TEN);
        when(expenses.findDrivenBetween(eq(1L), any(), any())).thenReturn(List.of(driven));
        when(expenses.findByIdAndFreelanceId(10L, 1L)).thenReturn(Optional.of(driven));

        ExpenseDtos.Draft mileage = new ExpenseDtos.Draft(LocalDate.of(2026, 1, 10), "Trip", ExpenseCategory.MILEAGE,
            null, null, null, 5L, "note", null, true, 60, null);
        assertThat(service.importExpense(1L, mileage).distanceKm()).isEqualTo(60);
        assertThat(service.update(1L, 10L, mileage).distanceKm()).isEqualTo(60);
        service.delete(1L, 10L);

        driven.setInvoiceId(88L);
        assertThatThrownBy(() -> service.delete(1L, 10L)).isInstanceOf(InvalidStateException.class);
        assertThat(ExpenseService.hasVehicle(mopedUser)).isTrue();

        // summary() tolerates null VAT on expenses without NPE and exportCsv tolerates null language (defaults to FR)
        Expense nullVatExp = new Expense();
        nullVatExp.setId(20L);
        nullVatExp.setSpentOn(LocalDate.of(2026, 3, 15));
        nullVatExp.setCategory(ExpenseCategory.TRAVEL);
        nullVatExp.setAmount(new BigDecimal("120.00"));
        nullVatExp.setVat(null);
        nullVatExp.setRebillable(true);
        nullVatExp.setInvoiceId(99L);
        nullVatExp.setLabel("Train;\"TGV\"");
        when(expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(eq(1L), any(), any()))
            .thenReturn(List.of(nullVatExp));

        ExpenseDtos.Summary summary = service.summary(1L, 2026);
        assertThat(summary.total()).isEqualByComparingTo("120.00");
        assertThat(summary.vat()).isEqualByComparingTo("0.00");
        assertThat(summary.rebilled()).isEqualByComparingTo("120.00");

        ActivityReportService.PdfFile csv = service.exportCsv(1L, 2026, 3, null);
        assertThat(csv.fileName()).isEqualTo("depenses-2026-03.csv");
        assertThat(new String(csv.content(), java.nio.charset.StandardCharsets.UTF_8)).contains("\"Train;\"\"TGV\"\"\"");
    }

    @Test
    void coversListReceiptsPdfUploadVehicleErrorsPortageSummaryAndUpdatePaths() throws Exception {
        ExpenseRepository expenses = mock(ExpenseRepository.class);
        ExpenseReceiptRepository receipts = mock(ExpenseReceiptRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        ExpenseService service = new ExpenseService(expenses, receipts, freelances, projects, clock, users);

        // 1. list() with year == null (empty) and year != null (with duplicate receipt summaries)
        when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of());
        assertThat(service.list(1L, null)).isEmpty();
        Expense e = new Expense();
        e.setId(5L);
        e.setFreelanceId(1L);
        e.setSpentOn(LocalDate.of(2026, 5, 1));
        e.setCategory(ExpenseCategory.SOFTWARE);
        e.setAmount(new BigDecimal("120.00"));
        when(expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(eq(1L), any(), any())).thenReturn(List.of(e));
        ExpenseReceiptRepository.Summary s1 = mock(ExpenseReceiptRepository.Summary.class);
        when(s1.getExpenseId()).thenReturn(5L);
        when(s1.getId()).thenReturn(11L);
        when(s1.getFileName()).thenReturn("a.pdf");
        when(s1.getContentType()).thenReturn("application/pdf");
        when(s1.getSizeBytes()).thenReturn(10L);
        when(receipts.findSummariesByExpenseIdIn(List.of(5L))).thenReturn(List.of(s1, s1));
        assertThat(service.list(1L, 2026)).singleElement().satisfies(dto -> assertThat(dto.receipt().id()).isEqualTo(11L));

        // 2. uploadReceipt without scanner/tx: oversize, bad MIME, and valid PDF; receipt() found & 404
        MockMultipartFile tooBig = new MockMultipartFile("f", "big.pdf", "application/pdf", new byte[ExpenseReceipt.MAX_BYTES + 1]);
        assertThatThrownBy(() -> service.uploadReceipt(1L, tooBig)).isInstanceOf(IllegalArgumentException.class);
        MockMultipartFile badType = new MockMultipartFile("f", "x.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.uploadReceipt(1L, badType)).isInstanceOf(IllegalArgumentException.class);

        ByteArrayOutputStream pdfOut = new ByteArrayOutputStream();
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(pdfOut);
        }
        MockMultipartFile pdfFile = new MockMultipartFile("f", "inv.pdf", "application/pdf", pdfOut.toByteArray());
        when(receipts.countByFreelanceIdAndExpenseIdIsNull(1L)).thenReturn(0L);
        when(receipts.save(any())).thenAnswer(inv -> {
            ExpenseReceipt r = inv.getArgument(0);
            r.setId(77L);
            return r;
        });
        assertThat(service.uploadReceipt(1L, pdfFile).id()).isEqualTo(77L);

        ExpenseReceipt foundRec = new ExpenseReceipt();
        foundRec.setId(77L);
        when(receipts.findByIdAndFreelanceId(77L, 1L)).thenReturn(Optional.of(foundRec));
        assertThat(service.receipt(1L, 77L)).isSameAs(foundRec);
        when(receipts.findByIdAndFreelanceId(99L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.receipt(1L, 99L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
    }

    @Test
    void coversCreateUpdateDeleteGuardsVehicleCheckAndPortageOrNullBillingSummaries() {
        ExpenseRepository expenses = mock(ExpenseRepository.class);
        ExpenseReceiptRepository receipts = mock(ExpenseReceiptRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        ExpenseService service = new ExpenseService(expenses, receipts, freelances, projects, clock, users);
        Expense e = new Expense();
        e.setId(5L);
        e.setFreelanceId(1L);
        e.setSpentOn(LocalDate.of(2026, 5, 1));
        e.setCategory(ExpenseCategory.SOFTWARE);
        e.setAmount(new BigDecimal("120.00"));
        when(expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(eq(1L), any(), any())).thenReturn(List.of(e));

        // 3. create with receipt + VAT rate calculation + foreign project guard; update non-driven & delete non-driven
        ExpenseReceiptRepository.Summary freeRec = mock(ExpenseReceiptRepository.Summary.class);
        when(freeRec.getId()).thenReturn(77L);
        when(freeRec.getExpenseId()).thenReturn(null);
        when(freeRec.getFileName()).thenReturn("inv.pdf");
        when(freeRec.getContentType()).thenReturn("application/pdf");
        when(freeRec.getSizeBytes()).thenReturn(50L);
        when(receipts.findSummary(77L, 1L)).thenReturn(Optional.of(freeRec));
        when(receipts.attach(77L, 5L)).thenReturn(1);
        when(expenses.save(any())).thenAnswer(inv -> {
            Expense saved = inv.getArgument(0);
            saved.setId(5L);
            return saved;
        });
        when(expenses.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        ExpenseDtos.Draft withVatRate = new ExpenseDtos.Draft(LocalDate.of(2026, 5, 1), "  ", ExpenseCategory.SOFTWARE,
            new BigDecimal("120.00"), null, new BigDecimal("20"), null, "  ", 77L, false, null, null);
        ExpenseDtos.Expense created = service.create(1L, withVatRate);
        assertThat(created.vat()).isEqualByComparingTo("20.00");
        assertThat(created.label()).isNull();

        when(expenses.findByIdAndFreelanceId(5L, 1L)).thenReturn(Optional.of(e));
        assertThat(service.update(1L, 5L, withVatRate).id()).isEqualTo(5L);
        service.delete(1L, 5L);

        // Foreign project rejected; receipt owned by another expense rejected; missing vehicle rejected
        Freelance otherFl = new Freelance();
        otherFl.setId(99L);
        Project foreignProj = new Project();
        foreignProj.setId(8L);
        foreignProj.setFreelance(otherFl);
        when(projects.findById(8L)).thenReturn(Optional.of(foreignProj));
        ExpenseDtos.Draft badProj = new ExpenseDtos.Draft(LocalDate.of(2026, 5, 1), "X", ExpenseCategory.TRAVEL,
            BigDecimal.TEN, BigDecimal.ZERO, null, 8L, null, 77L, false, null, null);
        assertThatThrownBy(() -> service.create(1L, badProj))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        when(freeRec.getExpenseId()).thenReturn(999L);
        assertThatThrownBy(() -> service.create(1L, withVatRate))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        Freelance fl = new Freelance();
        fl.setId(1L);
        fl.setEmail("u@ex.com");
        User noVehicle = new User();
        noVehicle.setVehicleType(VehicleType.CAR);
        assertThat(ExpenseService.hasVehicle(noVehicle)).isFalse();
        when(freelances.findById(1L)).thenReturn(Optional.of(fl));
        when(users.findByEmail("u@ex.com")).thenReturn(Optional.of(noVehicle));
        ExpenseDtos.Draft mileageDraft = new ExpenseDtos.Draft(LocalDate.of(2026, 5, 1), "Trip", ExpenseCategory.MILEAGE,
            null, null, null, null, null, null, false, 40, null);
        assertThatThrownBy(() -> service.create(1L, mileageDraft)).isInstanceOf(IllegalArgumentException.class);

        // Summary with null billing (RECORDED) & PORTAGE (REIMBURSED) + non-rebillable expense
        fl.setBilling(null);
        assertThat(service.summary(1L, 2026).deductible()).isEqualByComparingTo("0.00");
        BillingIdentity portage = new BillingIdentity();
        portage.setLegalForm(LegalForm.PORTAGE);
        fl.setBilling(portage);
        assertThat(service.summary(1L, 2026).deductible()).isEqualByComparingTo("120.00");
        when(freelances.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.summary(999L, 2026))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
    }

    @Test
    void coversRemainingImportMileageSameYearBilledCsvAndNullFreelanceProjectBranches() {
        ExpenseRepository expenses = mock(ExpenseRepository.class);
        ExpenseReceiptRepository receipts = mock(ExpenseReceiptRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        ExpenseService service = new ExpenseService(expenses, receipts, freelances, projects, clock, users);

        when(expenses.save(any())).thenAnswer(inv -> {
            Expense s = inv.getArgument(0);
            if (s.getId() == null) {
                s.setId(50L);
            }
            return s;
        });
        when(expenses.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        // Non-driven importExpense skips priceMileage
        ExpenseDtos.Draft plain = new ExpenseDtos.Draft(LocalDate.of(2026, 6, 1), "Hotel", ExpenseCategory.TRAVEL,
            new BigDecimal("100.00"), BigDecimal.ZERO, null, null, null, null, false, null, null);
        assertThat(service.importExpense(1L, plain).distanceKm()).isNull();

        // Update driven expense in same year (keeps recorded vehicle via vehicleHorsepower when vehicleType is null)
        Expense drivenSameYear = new Expense();
        drivenSameYear.setId(51L);
        drivenSameYear.setFreelanceId(1L);
        drivenSameYear.setSpentOn(LocalDate.of(2026, 4, 10));
        drivenSameYear.setCategory(ExpenseCategory.MILEAGE);
        drivenSameYear.setDistanceKm(30);
        drivenSameYear.setVehicleType(null);
        drivenSameYear.setVehicleHorsepower(5);
        drivenSameYear.setAmount(null);
        Expense billedAllowance = new Expense();
        billedAllowance.setId(52L);
        billedAllowance.setCategory(ExpenseCategory.MILEAGE);
        billedAllowance.setDistanceKm(100);
        billedAllowance.setVehicleHorsepower(5);
        billedAllowance.setInvoiceId(77L);
        billedAllowance.setAmount(new BigDecimal("63.60"));
        when(expenses.findByIdAndFreelanceId(51L, 1L)).thenReturn(Optional.of(drivenSameYear));
        when(expenses.findDrivenBetween(eq(1L), any(), any())).thenReturn(List.of(billedAllowance, drivenSameYear));
        ExpenseDtos.Draft mileageSameYr = new ExpenseDtos.Draft(LocalDate.of(2026, 4, 20), "  ", ExpenseCategory.MILEAGE,
            null, null, null, null, null, null, false, 40, null);
        assertThat(service.update(1L, 51L, mileageSameYr).distanceKm()).isEqualTo(40);
        assertThat(billedAllowance.getAmount()).isEqualByComparingTo("63.60");

        // Update non-driven expense INTO driven mileage using profile car with null vehicleType -> defaults to CAR
        Freelance fl = new Freelance();
        fl.setId(1L);
        fl.setEmail("car@ex.com");
        User carUser = new User();
        carUser.setEmail("car@ex.com");
        carUser.setVehicleType(null);
        carUser.setVehicleHorsepower(5);
        when(freelances.findById(1L)).thenReturn(Optional.of(fl));
        when(users.findByEmail("car@ex.com")).thenReturn(Optional.of(carUser));
        Expense wasPlain = new Expense();
        wasPlain.setId(53L);
        wasPlain.setFreelanceId(1L);
        wasPlain.setSpentOn(LocalDate.of(2026, 5, 1));
        wasPlain.setCategory(ExpenseCategory.TRAVEL);
        wasPlain.setAmount(BigDecimal.TEN);
        when(expenses.findByIdAndFreelanceId(53L, 1L)).thenReturn(Optional.of(wasPlain));
        assertThat(service.update(1L, 53L, mileageSameYr).vehicleType()).isEqualTo(VehicleType.CAR);

        // Update existing MILEAGE with null distanceKm and existing MILEAGE with null vehicleType & horsepower -> re-reads profile vehicle
        Expense mileageNoKm = new Expense();
        mileageNoKm.setId(54L);
        mileageNoKm.setFreelanceId(1L);
        mileageNoKm.setSpentOn(LocalDate.of(2026, 5, 2));
        mileageNoKm.setCategory(ExpenseCategory.MILEAGE);
        mileageNoKm.setDistanceKm(null);
        mileageNoKm.setAmount(BigDecimal.TEN);
        when(expenses.findByIdAndFreelanceId(54L, 1L)).thenReturn(Optional.of(mileageNoKm));
        assertThat(service.update(1L, 54L, mileageSameYr).vehicleType()).isEqualTo(VehicleType.CAR);

        Expense mileageNoVehicle = new Expense();
        mileageNoVehicle.setId(55L);
        mileageNoVehicle.setFreelanceId(1L);
        mileageNoVehicle.setSpentOn(LocalDate.of(2026, 5, 3));
        mileageNoVehicle.setCategory(ExpenseCategory.MILEAGE);
        mileageNoVehicle.setDistanceKm(20);
        mileageNoVehicle.setVehicleType(null);
        mileageNoVehicle.setVehicleHorsepower(null);
        mileageNoVehicle.setAmount(BigDecimal.TEN);
        when(expenses.findByIdAndFreelanceId(55L, 1L)).thenReturn(Optional.of(mileageNoVehicle));
        assertThat(service.update(1L, 55L, mileageSameYr).vehicleType()).isEqualTo(VehicleType.CAR);
    }

    @Test
    void coversExportCsvNonRebillableQuotesAndNullFreelanceProjectGuard() {
        ExpenseRepository expenses = mock(ExpenseRepository.class);
        ExpenseReceiptRepository receipts = mock(ExpenseReceiptRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        ExpenseService service = new ExpenseService(expenses, receipts, freelances, projects, clock, users);

        // exportCsv: blank label + non-blank notes, non-rebillable + unbilled in FR & EN, csvCell with empty string & quotes-only
        Expense csvExp = new Expense();
        csvExp.setId(60L);
        csvExp.setSpentOn(LocalDate.of(2026, 7, 1));
        csvExp.setCategory(ExpenseCategory.SOFTWARE);
        csvExp.setLabel("   ");
        csvExp.setNotes("SaaS \"Pro\"");
        csvExp.setProjectRole("");
        csvExp.setAmount(new BigDecimal("60.00"));
        csvExp.setVat(new BigDecimal("10.00"));
        csvExp.setVatRate(new BigDecimal("20.0"));
        csvExp.setRebillable(false);
        when(expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(eq(1L), any(), any()))
            .thenReturn(List.of(csvExp));
        String fr = new String(service.exportCsv(1L, 2026, 7, DocumentLanguage.FR).content(), StandardCharsets.UTF_8);
        String en = new String(service.exportCsv(1L, 2026, 7, DocumentLanguage.EN).content(), StandardCharsets.UTF_8);
        assertThat(fr).contains("\"SaaS \"\"Pro\"\"\"").contains(";Non;Non;");
        assertThat(en).contains("\"SaaS \"\"Pro\"\"\"").contains(",No,No,");

        // Project with null freelance rejected in writeCommon
        Project orphanProj = new Project();
        orphanProj.setId(91L);
        when(projects.findById(91L)).thenReturn(Optional.of(orphanProj));
        ExpenseDtos.Draft orphanDraft = new ExpenseDtos.Draft(LocalDate.of(2026, 7, 1), "X", ExpenseCategory.TRAVEL,
            BigDecimal.TEN, BigDecimal.ZERO, null, 91L, null, null, false, null, null);
        assertThatThrownBy(() -> service.importExpense(1L, orphanDraft))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
    }

    @Test
    void importExportedPreservesHistoricalMileageWithoutProfileVehicleAndClearsUnmappedRebillable() {
        ExpenseRepository expenses = mock(ExpenseRepository.class);
        ExpenseReceiptRepository receipts = mock(ExpenseReceiptRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        ExpenseService service = new ExpenseService(expenses, receipts, freelances, projects, clock, users);

        when(expenses.save(any())).thenAnswer(inv -> {
            Expense saved = inv.getArgument(0);
            saved.setId(88L);
            return saved;
        });
        ExpenseDtos.Expense mileage = new ExpenseDtos.Expense(1L, LocalDate.of(2025, 3, 15), "Client trip",
            ExpenseCategory.MILEAGE, new BigDecimal("63.40"), BigDecimal.ZERO, BigDecimal.ZERO,
            999L, "Old Mission", "Historical trip", null, true, null,
            100, 5, true, dev.swirlit.indezy.model.enums.VehicleType.CAR, 0L);

        ExpenseDtos.Expense restored = service.importExported(1L, mileage, null);
        assertThat(restored.amount()).isEqualByComparingTo("63.40");
        assertThat(restored.distanceKm()).isEqualTo(100);
        assertThat(restored.vehicleHorsepower()).isEqualTo(5);
        assertThat(restored.rebillable()).isFalse();

        // Concurrent receipt steal rejected when atomic attach updates 0 rows
        ExpenseReceiptRepository.Summary freeRec = mock(ExpenseReceiptRepository.Summary.class);
        when(freeRec.getId()).thenReturn(78L);
        when(freeRec.getExpenseId()).thenReturn(null);
        when(freeRec.getFileName()).thenReturn("r.pdf");
        when(freeRec.getContentType()).thenReturn("application/pdf");
        when(freeRec.getSizeBytes()).thenReturn(10L);
        when(receipts.findSummary(78L, 1L)).thenReturn(Optional.of(freeRec));
        when(receipts.attach(78L, 88L)).thenReturn(0);
        ExpenseDtos.Draft draft = new ExpenseDtos.Draft(LocalDate.of(2026, 5, 1), "Tool", ExpenseCategory.SOFTWARE,
            BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO, null, null, 78L, false, null, null);
        assertThatThrownBy(() -> service.create(1L, draft))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
    }
}
