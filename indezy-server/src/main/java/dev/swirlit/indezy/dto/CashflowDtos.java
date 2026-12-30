package dev.swirlit.indezy.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** DTOs for the 12-Month Rolling Cashflow, Tax Provisioning & Runway Simulator. */
public final class CashflowDtos {

    private CashflowDtos() {
    }

    public record CashflowItem(
        String kind,
        String label,
        LocalDate expectedOn,
        BigDecimal amount,
        boolean inflow,
        String reference
    ) {
    }

    public record CashflowMonth(
        String month,
        BigDecimal cashIn,
        BigDecimal invoicesIn,
        BigDecimal projectedBillingIn,
        BigDecimal taxOut,
        BigDecimal contributionsOut,
        BigDecimal expensesOut,
        BigDecimal remunerationOut,
        BigDecimal netCashflow,
        BigDecimal endingBalance,
        List<CashflowItem> items
    ) {
        public CashflowMonth {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record TaxReserve(
        BigDecimal vatCollectedPending,
        BigDecimal vatDeductiblePending,
        BigDecimal netVatReserve,
        BigDecimal accruedContributions,
        BigDecimal upcomingTaxes90d,
        BigDecimal totalTaxReserve,
        BigDecimal safeToPayYourself
    ) {
    }

    public record CashflowForecast(
        int months,
        LocalDate generatedOn,
        String legalForm,
        boolean vatExempt,
        BigDecimal startingBalance,
        BigDecimal netCashNext30d,
        BigDecimal netCashNext90d,
        BigDecimal minProjectedBalance,
        String minBalanceMonth,
        int runwayMonths,
        TaxReserve taxReserve,
        List<CashflowMonth> timeline
    ) {
        public CashflowForecast {
            timeline = timeline == null ? List.of() : List.copyOf(timeline);
        }
    }

    public record SimulationRequest(
        @DecimalMin("0") BigDecimal startingBalance,
        @Min(3) @Max(24) Integer months,
        @DecimalMin("0") BigDecimal dailyRateOverride,
        @Min(-12) @Max(24) Integer renewalShiftMonths,
        @Min(0) @Max(52) Integer benchWeeks,
        @Min(0) @Max(20) Integer vacationWeeks,
        @DecimalMin("0") BigDecimal plannedLargeExpense,
        @jakarta.validation.constraints.Size(max = 7) @jakarta.validation.constraints.Pattern(regexp = "\\d{4}-\\d{2}") String plannedExpenseMonth,
        @DecimalMin("0") BigDecimal monthlyRemunerationDraw
    ) {
        public static final SimulationRequest DEFAULT = new SimulationRequest(
            BigDecimal.ZERO, 12, null, 0, 0, 0, BigDecimal.ZERO, null, BigDecimal.ZERO);
    }

    public record SimulationResponse(
        CashflowForecast baseline,
        CashflowForecast simulated,
        BigDecimal endBalanceDelta,
        int runwayDeltaMonths
    ) {
    }
}
