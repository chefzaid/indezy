package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.ExpenseTreatment;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.tax.KilometreScale;
import dev.swirlit.indezy.util.CsvText;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.Month;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Yearly expense summary aggregation, kilometre-scale repricing, and CSV export formatting extracted from
 * {@link ExpenseService}.
 */
final class ExpenseReportingHelper {

    private static final int MONTHS = 12;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private ExpenseReportingHelper() {
    }

    static void priceMileage(ExpenseRepository expenses, Long freelanceId, int year) {
        Map<String, BigDecimal> drivenByVehicle = new HashMap<>();
        for (Expense allowance : expenses.findDrivenBetween(freelanceId, LocalDate.of(year, Month.JANUARY, 1), LocalDate.of(year, Month.DECEMBER, 31))) {
            VehicleType type = allowance.vehicleTypeOrCar();
            Integer horsepower = allowance.getVehicleHorsepower();
            boolean electric = allowance.isVehicleElectric();
            String vehicle = type + ":" + horsepower + ":" + electric;
            BigDecimal before = drivenByVehicle.getOrDefault(vehicle, BigDecimal.ZERO);
            BigDecimal after = before.add(BigDecimal.valueOf(allowance.getDistanceKm()));
            drivenByVehicle.put(vehicle, after);
            if (allowance.getInvoiceId() == null) {
                allowance.setAmount(KilometreScale.amount(type, horsepower, after, electric)
                    .subtract(KilometreScale.amount(type, horsepower, before, electric)));
            }
        }
    }

    static ExpenseDtos.Summary summarize(Freelance freelance, int year, List<Expense> yearExpenses) {
        BillingIdentity billing = Objects.requireNonNullElseGet(freelance.getBilling(), BillingIdentity::new);
        LegalForm form = billing.getLegalForm();
        ExpenseTreatment treatment = ExpenseTreatment.of(form);
        boolean recoversVat = Boolean.FALSE.equals(billing.getVatExempt());
        double reversion = Objects.requireNonNullElse(freelance.getReversionRate(), ExpenseService.DEFAULT_REVERSION_RATE);

        List<BigDecimal> months = new ArrayList<>();
        for (int month = 0; month < MONTHS; month++) {
            months.add(BigDecimal.ZERO.setScale(2));
        }
        Map<ExpenseCategory, BigDecimal> byCategory = new EnumMap<>(ExpenseCategory.class);
        BigDecimal total = BigDecimal.ZERO.setScale(2);
        BigDecimal vat = BigDecimal.ZERO.setScale(2);
        BigDecimal rebilled = BigDecimal.ZERO.setScale(2);
        BigDecimal rebilledVat = BigDecimal.ZERO.setScale(2);
        BigDecimal toRebill = BigDecimal.ZERO.setScale(2);
        for (Expense expense : yearExpenses) {
            int month = expense.getSpentOn().getMonthValue() - 1;
            months.set(month, months.get(month).add(expense.getAmount()));
            byCategory.merge(expense.getCategory(), expense.getAmount(), BigDecimal::add);
            BigDecimal expVat = Objects.requireNonNullElse(expense.getVat(), BigDecimal.ZERO);
            total = total.add(expense.getAmount());
            vat = vat.add(expVat);
            if (expense.isRebillable()) {
                if (expense.getInvoiceId() != null) {
                    rebilled = rebilled.add(expense.getAmount());
                    rebilledVat = rebilledVat.add(expVat);
                } else {
                    toRebill = toRebill.add(expense.getAmount());
                }
            }
        }
        BigDecimal excludingRecovered = recoversVat ? total.subtract(vat) : total;
        BigDecimal deductible = switch (treatment) {
            case DEDUCTIBLE, REIMBURSED -> excludingRecovered;
            case FLAT_ALLOWANCE, RECORDED -> BigDecimal.ZERO.setScale(2);
        };
        BigDecimal kept = excludingRecovered.subtract(recoversVat ? rebilled.subtract(rebilledVat) : rebilled);
        BigDecimal netCost = switch (treatment) {
            case DEDUCTIBLE, REIMBURSED -> kept.multiply(BigDecimal.valueOf(reversion)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            case FLAT_ALLOWANCE, RECORDED -> kept;
        };
        return new ExpenseDtos.Summary(year, form, treatment, total, vat, deductible, netCost, reversion, months, byCategory, rebilled, toRebill);
    }

    static ActivityReportService.PdfFile formatCsv(List<Expense> rows, int year, Integer month, DocumentLanguage language) {
        DocumentLanguage lang = Objects.requireNonNullElse(language, DocumentLanguage.FR);
        boolean french = lang != DocumentLanguage.EN;
        String sep = french ? ";" : ",";
        DateTimeFormatter dateFmt = french ? DateTimeFormatter.ofPattern("dd/MM/yyyy") : DateTimeFormatter.ISO_LOCAL_DATE;
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append(String.join(sep, french ?
            List.of("Date", "Catégorie", "Libellé / Notes", "Mission", "Montant HT (EUR)", "TVA (EUR)", "Montant TTC (EUR)",
                "Taux TVA", "Refacturable", "Refacturé", "Distance (km)") :
            List.of("Date", "Category", "Label / Notes", "Mission", "Excl. VAT (EUR)", "VAT (EUR)", "Incl. VAT (EUR)",
                "VAT rate", "Rebillable", "Rebilled", "Distance (km)"))).append("\r\n");
        BigDecimal totalHt = BigDecimal.ZERO;
        BigDecimal totalVat = BigDecimal.ZERO;
        BigDecimal totalTtc = BigDecimal.ZERO;
        for (Expense expense : rows) {
            BigDecimal vatAmount = Objects.requireNonNullElse(expense.getVat(), BigDecimal.ZERO);
            BigDecimal ht = expense.getAmount().subtract(vatAmount);
            totalHt = totalHt.add(ht);
            totalVat = totalVat.add(vatAmount);
            totalTtc = totalTtc.add(expense.getAmount());
            String note = Stream.of(expense.getLabel(), expense.getNotes())
                .filter(s -> s != null && !s.isBlank()).map(String::strip).distinct().collect(Collectors.joining(" — "));
            csv.append(String.join(sep,
                csvCell(expense.getSpentOn().format(dateFmt), sep),
                csvCell(expense.getCategory().label(lang), sep),
                csvCell(note, sep),
                csvCell(expense.getProjectRole(), sep),
                csvAmount(ht, french),
                csvAmount(vatAmount, french),
                csvAmount(expense.getAmount(), french),
                expense.getVatRate() == null ? "" : csvAmount(expense.getVatRate(), french),
                expense.isRebillable() ? (french ? "Oui" : "Yes") : (french ? "Non" : "No"),
                expense.getInvoiceId() != null ? (french ? "Oui" : "Yes") : (french ? "Non" : "No"),
                expense.getDistanceKm() == null ? "" : expense.getDistanceKm().toString()
            )).append("\r\n");
        }
        csv.append(String.join(sep,
            "Total", "", "", "",
            csvAmount(totalHt, french),
            csvAmount(totalVat, french),
            csvAmount(totalTtc, french),
            "", "", "", "")).append("\r\n");
        String period = month == null ? String.valueOf(year) : String.format("%d-%02d", year, month);
        String name = (french ? "depenses-" : "expenses-") + period + ".csv";
        return new ActivityReportService.PdfFile(name, csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String csvAmount(BigDecimal value, boolean french) {
        String text = value.setScale(2, RoundingMode.HALF_UP).toPlainString();
        return french ? text.replace('.', ',') : text;
    }

    private static String csvCell(String value, String sep) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String safe = CsvText.text(value.replace('\r', ' ').replace('\n', ' '));
        if (safe.contains(sep) || safe.contains("\"")) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }
}
