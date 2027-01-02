package dev.swirlit.indezy.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Payloads for lightweight mission subcontracting / co-contracting ("Sous-traitance & Groupement"). */
public final class SubcontractingDtos {

    private SubcontractingDtos() {
    }

    public record EntryView(
        Long id,
        Long subcontractorId,
        String month,
        BigDecimal days,
        BigDecimal costHt,
        String supplierInvoiceRef,
        LocalDate paidOn,
        Long expenseId) {
    }

    public record EntryWrite(
        @NotBlank @Pattern(regexp = "\\d{4}-\\d{2}") String month,
        @DecimalMin("0.05") @DecimalMax("31") BigDecimal days,
        @DecimalMin("0.01") @DecimalMax("9999999.99") BigDecimal costHt,
        @Size(max = 100) String supplierInvoiceRef,
        LocalDate paidOn,
        Boolean linkToExpense,
        @DecimalMin("0") @DecimalMax("100") BigDecimal vatRate) {
    }

    public record SubcontractorView(
        Long id,
        Long projectId,
        Long contactId,
        Long networkMemberId,
        String partnerName,
        BigDecimal dailyCostHt,
        BigDecimal fixedCostHt,
        String role,
        String notes,
        BigDecimal totalDays,
        BigDecimal totalCostHt,
        List<EntryView> entries,
        Long version) {
        public SubcontractorView {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }

        @Override
        public String toString() {
            return "SubcontractorView[id=" + id + ", projectId=" + projectId + ", contactId=" + contactId +
                ", entries=" + entries.size() + ", version=" + version + "]";
        }
    }

    public record SubcontractorWrite(
        Long contactId,
        Long networkMemberId,
        @NotBlank @Size(max = 160) String partnerName,
        @DecimalMin("0") @DecimalMax("9999999.99") BigDecimal dailyCostHt,
        @DecimalMin("0") @DecimalMax("9999999.99") BigDecimal fixedCostHt,
        @Size(max = 160) String role,
        @Size(max = 1000) String notes,
        Long version) {
        @Override
        public String toString() {
            return "SubcontractorWrite[contactId=" + contactId + ", version=" + version + "]";
        }
    }

    public record SubcontractingSummary(
        BigDecimal grossRevenueHt,
        BigDecimal totalSubcontractedCostHt,
        BigDecimal netMarginHt,
        BigDecimal netMarginPct,
        List<SubcontractorView> subcontractors) {
        public SubcontractingSummary {
            subcontractors = subcontractors == null ? List.of() : List.copyOf(subcontractors);
        }
    }
}
