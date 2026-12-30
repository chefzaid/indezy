package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.ForwardedExpenseDraft;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.ExpenseFrequency;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Payloads for recurring expenses (abonnements), email-to-expense drafts, and French meal allowances. */
public final class RecurringExpenseDtos {

    private RecurringExpenseDtos() {
    }

    public record RecurringView(
        Long id,
        String label,
        ExpenseCategory category,
        BigDecimal amountTtc,
        BigDecimal vatRate,
        ExpenseFrequency frequency,
        int dayOfMonth,
        Long projectId,
        boolean rebillable,
        boolean active,
        String lastGeneratedMonth,
        boolean dueThisMonth,
        Long version) {
    }

    public record RecurringWrite(
        @NotBlank @Size(max = 200) String label,
        @NotNull ExpenseCategory category,
        @NotNull @DecimalMin("0.01") @DecimalMax("999999.99") BigDecimal amountTtc,
        @DecimalMin("0") @DecimalMax("20") BigDecimal vatRate,
        @NotNull ExpenseFrequency frequency,
        @Min(1) @Max(28) Integer dayOfMonth,
        Long projectId,
        Boolean rebillable,
        Boolean active,
        Long version) {
    }

    public record ConfirmRecurringRequest(
        @jakarta.validation.constraints.Pattern(regexp = "^\\d{4}-(0[1-9]|1[0-2])$") @Size(max = 7) String month,
        Long receiptId,
        Long version) {

        public ConfirmRecurringRequest(String month, Long receiptId) {
            this(month, receiptId, null);
        }
    }

    public record ForwardingAddress(boolean enabled, String address) {

        @Override
        public String toString() {
            return "ForwardingAddress[enabled=" + enabled + "]";
        }
    }

    public record ForwardedDraftView(
        Long id,
        String senderEmail,
        String subject,
        LocalDate spentOn,
        String label,
        ExpenseCategory category,
        BigDecimal amountTtc,
        BigDecimal vatRate,
        Long receiptId,
        ForwardedExpenseDraft.Status status,
        Long version) {

        @Override
        public String toString() {
            return "ForwardedDraftView[id=" + id + ", spentOn=" + spentOn + ", category=" + category +
                ", amountTtc=" + amountTtc + ", status=" + status + "]";
        }
    }

    public record ConfirmForwardedRequest(
        LocalDate spentOn,
        @Size(max = 200) String label,
        ExpenseCategory category,
        @DecimalMin("0.01") @DecimalMax("999999.99") BigDecimal amountTtc,
        @DecimalMin("0") @DecimalMax("20") BigDecimal vatRate,
        Long projectId,
        Boolean rebillable,
        Long version) {

        public ConfirmForwardedRequest(LocalDate spentOn, String label, ExpenseCategory category, BigDecimal amountTtc,
                                       BigDecimal vatRate, Long projectId, Boolean rebillable) {
            this(spentOn, label, category, amountTtc, vatRate, projectId, rebillable, null);
        }
    }

    public record MealAllowanceBreakdown(
        BigDecimal receiptTtc,
        BigDecimal homeMealValue,
        BigDecimal dailyCap,
        BigDecimal deductibleAmount,
        BigDecimal nonDeductibleAmount) {
    }
}
