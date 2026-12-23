package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.ExpenseTreatment;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.VehicleType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** A workspace's business expenses and what they change in its net income. */
public final class ExpenseDtos {

    /** The longest distance a mileage allowance covers, in kilometres. */
    public static final int MAX_DISTANCE_KM = 99_999;

    private ExpenseDtos() {
    }

    /**
     * An expense as written: when, its category, how much VAT included, its VAT rate or its VAT, optionally its mission and
     * notes; the label it was once required with is optional, kept on the expenses that have one. With a rate (one of the
     * French ones, {@code ExpenseService.VAT_RATES}), the VAT is computed from the amount and the {@code vat} given is
     * ignored; without one, the VAT is the one given. The receipt, uploaded first, is required except for a mileage
     * allowance. A rebillable expense, of a mission, goes on that mission's invoice of its month. A mileage allowance with
     * its distance ({@code distanceKm}) has its amount from the kilometre scale for the profile's car, the {@code amount}
     * given ignored; any other expense requires its amount.
     */
    public record Draft(
        @NotNull LocalDate spentOn,
        @Size(max = 200) String label,
        @NotNull ExpenseCategory category,
        @DecimalMin("0.01") @DecimalMax("999999.99") @Digits(integer = 6, fraction = 2) BigDecimal amount,
        @DecimalMin("0") @Digits(integer = 6, fraction = 2) BigDecimal vat,
        @DecimalMin("0") @DecimalMax("20") @Digits(integer = 2, fraction = 1) BigDecimal vatRate,
        Long projectId,
        @Size(max = 500) String notes,
        Long receiptId,
        Boolean rebillable,
        @Min(1) @Max(MAX_DISTANCE_KM) Integer distanceKm,
        Long version) {
    }

    /**
     * What a receipt shows, read by the AI to prefill its expense: null where it shows nothing an expense could have. The
     * VAT is computed from the rate when there is one, as an expense's is.
     */
    public record ReceiptReading(LocalDate spentOn, BigDecimal amount, BigDecimal vat, BigDecimal vatRate, String merchant,
                                 ExpenseCategory category) {
    }

    /** An expense's receipt or invoice, without its content. */
    public record Receipt(Long id, String fileName, String contentType, long sizeBytes) {
    }

    public record Expense(Long id, LocalDate spentOn, String label, ExpenseCategory category, BigDecimal amount, BigDecimal vat,
                          BigDecimal vatRate, Long projectId, String projectRole, String notes, Receipt receipt,
                          boolean rebillable, Long invoiceId, Integer distanceKm, Integer vehicleHorsepower, boolean vehicleElectric,
                          VehicleType vehicleType, Long version) {
    }

    /**
     * A year's expenses: their total VAT included and their VAT, by month and by category, and what they change in the
     * net income under the workspace's status. {@code deductible} is what lowers the taxable profit or is reimbursed
     * (the total less the VAT recovered when the seller charges VAT; zero in a micro-entreprise; the rebilled ones
     * included, their rebilling being turnover), {@code netCost} what they cost once charges and tax are counted, at the
     * reversion rate, the expenses rebilled to a client ({@code rebilled}, VAT included) left out as paid back.
     */
    public record Summary(int year, LegalForm legalForm, ExpenseTreatment treatment, BigDecimal total, BigDecimal vat,
                          BigDecimal deductible, BigDecimal netCost, double reversionRate, List<BigDecimal> months,
                          Map<ExpenseCategory, BigDecimal> byCategory, BigDecimal rebilled, BigDecimal toRebill) {

        public Summary {
            months = List.copyOf(months);
            byCategory = Map.copyOf(byCategory);
        }
    }
}
