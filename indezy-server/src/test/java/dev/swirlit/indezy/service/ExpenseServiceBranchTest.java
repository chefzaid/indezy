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
}
