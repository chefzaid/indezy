package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.MilestoneStatus;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Payloads for FORFAIT project milestones and private effective-TJM time tracking. */
public final class ForfaitTrackingDtos {

    private ForfaitTrackingDtos() {
    }

    public record MilestoneView(
        Long id,
        Long projectId,
        String title,
        BigDecimal percentage,
        BigDecimal amountHt,
        LocalDate dueDate,
        MilestoneStatus status,
        Long invoiceId,
        int sortOrder,
        Long version) {
    }

    public record MilestoneWrite(
        @NotBlank @Size(max = 200) String title,
        @DecimalMin("0.01") @DecimalMax("100") BigDecimal percentage,
        @DecimalMin("0.01") @DecimalMax("9999999.99") BigDecimal amountHt,
        LocalDate dueDate,
        MilestoneStatus status,
        @Min(0) @Max(1000) Integer sortOrder,
        Boolean allowOver100Pct,
        Long version) {
    }

    public record MilestoneSummary(
        BigDecimal fixedBudget,
        BigDecimal totalAllocatedHt,
        BigDecimal totalAllocatedPct,
        BigDecimal invoicedHt,
        BigDecimal paidHt,
        boolean exceedsBudget,
        List<MilestoneView> milestones) {
        public MilestoneSummary {
            milestones = milestones == null ? List.of() : List.copyOf(milestones);
        }
    }

    public record DraftedMilestoneInvoice(
        MilestoneView milestone,
        InvoiceDtos.Invoice invoice) {
    }

    public record TimeEntryView(
        Long id,
        Long projectId,
        LocalDate workedOn,
        BigDecimal days,
        String note) {
    }

    public record TimeEntryWrite(
        @NotNull LocalDate workedOn,
        @NotNull @DecimalMin("0.05") @DecimalMax("5.00") BigDecimal days,
        @Size(max = 300) String note) {
    }

    public record TimeTrackingSummary(
        BigDecimal fixedBudget,
        BigDecimal totalLoggedDays,
        BigDecimal effectiveDailyRate,
        Integer targetDailyRate,
        BigDecimal targetGapPct,
        String health,
        List<TimeEntryView> entries) {
        public TimeTrackingSummary {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }
}
