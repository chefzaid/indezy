package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.ExpenseReceipt;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.pdf.ExpenseReportDocument;
import dev.swirlit.indezy.pdf.ExpenseReportPdfRenderer;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A month's expense report as a PDF (see docs/features.md#expense-reports): the month's expenses, or one mission's, with
 * their amounts before VAT, VAT and VAT included and their totals, under the freelancer's company as the invoices print
 * it, each receipt appended after it under the expense's number.
 */
@Service
@RequiredArgsConstructor
public class ExpenseReportService {

    private final ExpenseRepository expenses;
    private final ExpenseReceiptRepository receipts;
    private final FreelanceRepository freelances;
    private final ProjectRepository projects;
    private final ExpenseReportPdfRenderer renderer;
    private final Transactions transactions;

    /**
     * The report of the workspace's month; {@code projectId}: one of its missions' expenses only, null for all of them. Read
     * in a short transaction, drawn after it (the receipts merged, which takes a moment) with no connection held.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile report(Long freelanceId, YearMonth month, DocumentLanguage language, Long projectId) {
        ExpenseReportDocument document = transactions.read(() -> document(freelanceId, month, language, projectId));
        return new ActivityReportService.PdfFile(fileName(month, language, document.missionRole()), renderer.render(document));
    }

    private ExpenseReportDocument document(Long freelanceId, YearMonth month, DocumentLanguage language, Long projectId) {
        Freelance freelance = freelances.findById(freelanceId).orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));
        String missionRole = null;
        if (projectId != null) {
            Project project = projects.findById(projectId).filter(found -> found.getFreelance().getId().equals(freelanceId))
                .orElseThrow(() -> new ResourceNotFoundException("Project not found with id: " + projectId));
            missionRole = project.getRole();
        }
        List<Expense> found = expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(freelanceId, month.atDay(1), month.atEndOfMonth())
            .stream().filter(expense -> projectId == null || projectId.equals(expense.getProjectId()))
            .sorted(Comparator.comparing(Expense::getSpentOn).thenComparing(Expense::getId)).toList();
        Map<Long, ExpenseReceipt> byExpense = found.isEmpty() ? Map.of() : receipts.findByExpenseIdIn(found.stream().map(Expense::getId).toList())
            .stream().collect(Collectors.toMap(ExpenseReceipt::getExpenseId, Function.identity(), (first, second) -> first));
        List<ExpenseReportDocument.Line> lines = new ArrayList<>();
        for (Expense expense : found) {
            ExpenseReceipt receipt = byExpense.get(expense.getId());
            BigDecimal vat = expense.getVat() == null ? BigDecimal.ZERO : expense.getVat();
            lines.add(new ExpenseReportDocument.Line(lines.size() + 1, expense.getSpentOn(), expense.getCategory().label(language),
                detail(expense, language, projectId == null), expense.getAmount().subtract(vat), vat, expense.getAmount(), expense.isRebillable(),
                expense.getCategory() == ExpenseCategory.MILEAGE,
                receipt == null ? null : new ExpenseReportDocument.Receipt(receipt.getContentType(), receipt.getContent())));
        }
        String consultant = Stream.of(freelance.getFirstName(), freelance.getLastName()).filter(part -> part != null && !part.isBlank())
            .map(String::strip).collect(Collectors.joining(" "));
        return new ExpenseReportDocument(language, consultant, month, missionRole, lines, ActivityReportService.company(freelance, language));
    }

    /** What the expense was: its label and notes, a mileage allowance's distance and vehicle, and its mission when the report has several. */
    static String detail(Expense expense, DocumentLanguage language, boolean withMission) {
        boolean french = language != DocumentLanguage.EN;
        List<String> parts = new ArrayList<>();
        if (expense.getCategory() == ExpenseCategory.MILEAGE && expense.getDistanceKm() != null) {
            String vehicle = ProfessionalKilometresService.vehicle(expense.vehicleTypeOrCar(), expense.getVehicleHorsepower(), french);
            String electric = french ? ", électrique" : ", electric";
            parts.add(expense.getDistanceKm() + " km" + (vehicle.isBlank() ? "" : ", " + vehicle) +
                (expense.isVehicleElectric() ? electric : ""));
        }
        Stream.of(expense.getLabel(), expense.getNotes()).filter(part -> part != null && !part.isBlank()).map(String::strip)
            .distinct().forEach(parts::add);
        if (withMission && expense.getProjectRole() != null && !expense.getProjectRole().isBlank()) {
            parts.add((french ? "mission " : "assignment ") + expense.getProjectRole().strip());
        }
        return String.join(" · ", parts);
    }

    /** {@code note-de-frais-2026-11.pdf}, or {@code expense-report-2026-11.pdf} in English. */
    static String fileName(YearMonth month, DocumentLanguage language) {
        return fileName(month, language, null);
    }

    /** Includes a normalized ASCII mission slug when scoped to a single mission. */
    static String fileName(YearMonth month, DocumentLanguage language, String missionRole) {
        String base = (language == DocumentLanguage.EN ? "expense-report-" : "note-de-frais-") + month;
        String slug = slug(missionRole);
        return base + (slug.isEmpty() ? "" : "-" + slug) + ".pdf";
    }

    private static String slug(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String clean = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "")
            .toLowerCase(java.util.Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("(?:^-)|(?:-$)", "");
        if (clean.length() <= 40) {
            return clean;
        }
        int cut = clean.lastIndexOf('-', 40);
        return cut > 0 ? clean.substring(0, cut) : clean.substring(0, 40);
    }
}
