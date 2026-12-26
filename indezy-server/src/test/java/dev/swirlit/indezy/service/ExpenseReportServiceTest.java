package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.ExpenseReceipt;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.pdf.ExpenseReportDocument;
import dev.swirlit.indezy.pdf.ExpenseReportPdfRenderer;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExpenseReportServiceTest {

    @Mock private ExpenseRepository expenses;
    @Mock private ExpenseReceiptRepository receipts;
    @Mock private FreelanceRepository freelances;
    @Mock private ProjectRepository projects;
    @Mock private ExpenseReportPdfRenderer renderer;

    private ExpenseReportService service;
    private Freelance freelance;

    @BeforeEach
    void setUp() {
        service = new ExpenseReportService(expenses, receipts, freelances, projects, renderer, Transactions.inline());
        freelance = new Freelance();
        freelance.setId(7L);
        freelance.setFirstName("  Alice ");
        freelance.setLastName("   ");
    }

    @Test
    void reportHandlesWorkspaceProjectFiltersReceiptsNullVatAndEmptyList() {
        YearMonth month = YearMonth.of(2026, 11);

        // Missing workspace
        when(freelances.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.report(404L, month, DocumentLanguage.FR, null))
            .isInstanceOf(ResourceNotFoundException.class);

        when(freelances.findById(7L)).thenReturn(Optional.of(freelance));

        // Project missing or belonging to another freelance
        when(projects.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.report(7L, month, DocumentLanguage.FR, 99L))
            .isInstanceOf(ResourceNotFoundException.class);
        Freelance other = new Freelance();
        other.setId(88L);
        Project otherProject = new Project();
        otherProject.setId(98L);
        otherProject.setFreelance(other);
        when(projects.findById(98L)).thenReturn(Optional.of(otherProject));
        assertThatThrownBy(() -> service.report(7L, month, DocumentLanguage.FR, 98L))
            .isInstanceOf(ResourceNotFoundException.class);

        // Empty expenses list skips receipt query; null firstName exercises null-part filter
        freelance.setFirstName(null);
        when(expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(7L, month.atDay(1), month.atEndOfMonth()))
            .thenReturn(List.of());
        when(renderer.render(any())).thenReturn(new byte[] {1, 2});
        ActivityReportService.PdfFile empty = service.report(7L, month, DocumentLanguage.EN, null);
        assertThat(empty.fileName()).isEqualTo("expense-report-2026-11.pdf");
        freelance.setFirstName("  Alice ");

        // Scoped to a project with duplicate receipts, null VAT, mileage, and non-matching expense filtered out
        Project mission = new Project();
        mission.setId(42L);
        mission.setFreelance(freelance);
        mission.setRole("Lead Java Architect");
        when(projects.findById(42L)).thenReturn(Optional.of(mission));

        Expense e1 = new Expense();
        e1.setId(1L);
        e1.setProjectId(42L);
        e1.setSpentOn(LocalDate.of(2026, 11, 5));
        e1.setCategory(ExpenseCategory.TRAVEL);
        e1.setLabel("Lunch");
        e1.setAmount(new BigDecimal("24.00"));
        e1.setVat(null);

        Expense e2 = new Expense();
        e2.setId(2L);
        e2.setProjectId(42L);
        e2.setSpentOn(LocalDate.of(2026, 11, 4));
        e2.setCategory(ExpenseCategory.MILEAGE);
        e2.setDistanceKm(35);
        e2.setVehicleType(VehicleType.CAR);
        e2.setVehicleHorsepower(5);
        e2.setVehicleElectric(true);
        e2.setAmount(new BigDecimal("22.00"));
        e2.setVat(new BigDecimal("0.00"));

        Expense otherProjExp = new Expense();
        otherProjExp.setId(3L);
        otherProjExp.setProjectId(999L);
        otherProjExp.setSpentOn(LocalDate.of(2026, 11, 3));
        otherProjExp.setCategory(ExpenseCategory.TRAVEL);
        otherProjExp.setAmount(new BigDecimal("10.00"));

        when(expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(7L, month.atDay(1), month.atEndOfMonth()))
            .thenReturn(List.of(e1, e2, otherProjExp));
        ExpenseReceipt r1 = new ExpenseReceipt();
        r1.setExpenseId(1L);
        r1.setContentType("image/png");
        r1.setContent(new byte[] {9});
        ExpenseReceipt r1Dup = new ExpenseReceipt();
        r1Dup.setExpenseId(1L);
        r1Dup.setContentType("image/jpeg");
        r1Dup.setContent(new byte[] {8});
        when(receipts.findByExpenseIdIn(List.of(2L, 1L))).thenReturn(List.of(r1, r1Dup));

        ActivityReportService.PdfFile scoped = service.report(7L, month, DocumentLanguage.FR, 42L);
        assertThat(scoped.fileName()).isEqualTo("note-de-frais-2026-11-lead-java-architect.pdf");

        ArgumentCaptor<ExpenseReportDocument> captor = ArgumentCaptor.forClass(ExpenseReportDocument.class);
        verify(renderer, org.mockito.Mockito.times(2)).render(captor.capture());
        ExpenseReportDocument doc = captor.getValue();
        assertThat(doc.lines()).hasSize(2);
        assertThat(doc.lines().get(0).mileage()).isTrue();
        assertThat(doc.lines().get(1).receipt().contentType()).isEqualTo("image/png");
    }

    @Test
    void detailAndFileNameCoverMileageVehiclesLanguagesMissionsAndLongSlugs() {
        // Mileage with electric car in EN & FR, mileage without horsepower/distance, and mission assignment formatting
        Expense mileageEn = new Expense();
        mileageEn.setCategory(ExpenseCategory.MILEAGE);
        mileageEn.setDistanceKm(40);
        mileageEn.setVehicleType(VehicleType.CAR);
        mileageEn.setVehicleHorsepower(6);
        mileageEn.setVehicleElectric(true);
        mileageEn.setLabel("Client visit");
        mileageEn.setNotes("Client visit");
        mileageEn.setProjectRole("Core Banking");
        assertThat(ExpenseReportService.detail(mileageEn, DocumentLanguage.EN, true))
            .contains("40 km").contains("electric").contains("Client visit").contains("assignment Core Banking");

        Expense mileageNoHp = new Expense();
        mileageNoHp.setCategory(ExpenseCategory.MILEAGE);
        mileageNoHp.setDistanceKm(10);
        mileageNoHp.setVehicleType(VehicleType.CAR);
        mileageNoHp.setVehicleHorsepower(null);
        mileageNoHp.setVehicleElectric(false);
        mileageNoHp.setNotes("  ");
        mileageNoHp.setProjectRole("  ");
        assertThat(ExpenseReportService.detail(mileageNoHp, DocumentLanguage.FR, true)).isEqualTo("10 km, 3 CV et moins");

        Expense mileageNoKm = new Expense();
        mileageNoKm.setCategory(ExpenseCategory.MILEAGE);
        mileageNoKm.setLabel("Trip");
        mileageNoKm.setProjectRole("Mission X");
        assertThat(ExpenseReportService.detail(mileageNoKm, DocumentLanguage.FR, true)).isEqualTo("Trip · mission Mission X");
        assertThat(ExpenseReportService.detail(mileageNoKm, DocumentLanguage.FR, false)).isEqualTo("Trip");

        // fileName + slug truncation with hyphen boundary vs unhyphenated > 40 chars vs blank/null
        YearMonth ym = YearMonth.of(2026, 11);
        assertThat(ExpenseReportService.fileName(ym, DocumentLanguage.FR)).isEqualTo("note-de-frais-2026-11.pdf");
        assertThat(ExpenseReportService.fileName(ym, DocumentLanguage.EN, "   ")).isEqualTo("expense-report-2026-11.pdf");
        assertThat(ExpenseReportService.fileName(ym, DocumentLanguage.FR, "Architecte Cloud Kubernetes Plateforme Bancaire Internationale"))
            .isEqualTo("note-de-frais-2026-11-architecte-cloud-kubernetes-plateforme.pdf");
        assertThat(ExpenseReportService.fileName(ym, DocumentLanguage.FR, "a".repeat(50)))
            .isEqualTo("note-de-frais-2026-11-" + "a".repeat(40) + ".pdf");
    }
}
