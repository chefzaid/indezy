package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.VehicleType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** Input, output and persistence DTOs for the comprehensive French freelance Simulators suite. */
public final class SimulatorDtos {

    private SimulatorDtos() {
    }

    public enum LegalStatus {
        MICRO_BNC,
        MICRO_BNC_CIPAV,
        MICRO_BIC_SERVICES,
        EI_IR,
        EI_IS,
        EURL_IS,
        EURL_IR,
        SARL_MINORITAIRE,
        SASU_IS,
        SASU_IR,
        SELARL_IS,
        SELAS_IS,
        PORTAGE,
        CAE,
        CUMUL_MICRO_SASU,
        CUMUL_PORTAGE_MICRO,
        CUMUL_CDI_MICRO,
        CUMUL_CDI_SASU,
        HOLDING_SASU_IS,
        HOLDING_EURL_IS
    }

    /** Cross-cutting territorial and innovation tax regimes (ZFRR/ZFRR+ 2024-2029, ZFU-TE, JEI). */
    public enum TaxZoneRegime {
        NONE,
        ZFRR,
        ZFU_TE,
        JEI
    }

    public enum OptimizationObjective {
        MAX_NET_CASH,
        MAX_TOTAL_WEALTH,
        MAX_NET_SAFE_PROTECTION,
        MAX_NET_UNDER_ARE
    }

    public enum AreMode {
        NONE,
        MAINTIEN,
        ARCE
    }

    public record HouseholdInput(
        Boolean married,
        @Min(0) @Max(20) Integer children,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal spouseTaxableIncome,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal otherPersonalIncome,
        Boolean impatriateRegime,
        @DecimalMin("0") @DecimalMax("1") BigDecimal customPfuRate,
        Boolean applyCdhr,
        Boolean microVersementLiberatoire,
        @DecimalMin("0") @DecimalMax("100000000") BigDecimal rfrN2,
        Boolean useCustomPasRate,
        @DecimalMin("0") @DecimalMax("100") BigDecimal personalPasRate,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal cdiGrossAnnual
    ) {
        public static final HouseholdInput DEFAULT = new HouseholdInput(
            false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false, null, false, false, null, false, null, BigDecimal.ZERO);

        public boolean isMarried() {
            return Boolean.TRUE.equals(married);
        }

        public int childCount() {
            return children == null ? 0 : Math.max(0, children);
        }

        public BigDecimal spouseIncome() {
            return spouseTaxableIncome == null ? BigDecimal.ZERO : spouseTaxableIncome.max(BigDecimal.ZERO);
        }

        public BigDecimal otherIncome() {
            return otherPersonalIncome == null ? BigDecimal.ZERO : otherPersonalIncome.max(BigDecimal.ZERO);
        }

        public BigDecimal cdiGross() {
            return cdiGrossAnnual == null ? BigDecimal.ZERO : cdiGrossAnnual.max(BigDecimal.ZERO);
        }

        public HouseholdInput withAddedOtherIncome(BigDecimal extra) {
            return new HouseholdInput(married, children, spouseTaxableIncome, otherIncome().add(extra),
                impatriateRegime, customPfuRate, applyCdhr, microVersementLiberatoire, rfrN2,
                useCustomPasRate, personalPasRate, cdiGrossAnnual);
        }
    }

    public record ExpensesInput(
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal accountant,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal bankAndInsurance,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal cfe,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal saasAndHardware,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal officeAndCoworking,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal travelAndMeals,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal otherDeductible,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal subcontracting,
        @Min(0) @Max(200000) Integer kmPerYear,
        @Min(1) @Max(20) Integer vehicleHorsepower,
        Boolean vehicleElectric,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal companyVehicleAnnualCost,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal companyVehicleAndCap,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal companyBikeLeaseAnnual,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal homeOfficeRentMonthly,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal homeOfficeUtilitiesAnnual,
        @Min(0) @Max(365) Integer grandDeplacementDays,
        Boolean grandDeplacementParis,
        @Min(1) @Max(72) Integer grandDeplacementMonthNumber,
        @Min(0) @Max(365) Integer mealAloneDays,
        Boolean forceStatusOverhead,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal businessMealsAnnual,
        @DecimalMin("0") @DecimalMax("10000") BigDecimal soloMealAvgTtc,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal telecomInternetAnnual,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal hardwareUnder500Annual,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal hardwareEquipmentPurchaseHt,
        @Min(1) @Max(10) Integer hardwareAmortizationYears,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal trainingAnnual,
        VehicleType vehicleType,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal companyVehiclePurchasePrice,
        @Min(0) @Max(1000) Integer companyVehicleCo2Grams,
        Boolean companyVehicleElectricEcoScore
    ) {
        public static final ExpensesInput DEFAULT = new ExpensesInput(
            new BigDecimal("2400"), new BigDecimal("1200"), new BigDecimal("600"), new BigDecimal("2400"),
            BigDecimal.ZERO, new BigDecimal("1200"), BigDecimal.ZERO, BigDecimal.ZERO,
            0, 5, false, BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            0, true, 1, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR,
            BigDecimal.ZERO, 0, true);

        public static final ExpensesInput ZERO_ALL = new ExpensesInput(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            0, 5, false, BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            0, true, 1, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR,
            BigDecimal.ZERO, 0, true);

        /** Annual straight-line amortization of hardware >= 500 EUR HT (default 3 years). */
        public BigDecimal annualHardwareAmortization() {
            BigDecimal purchase = nz(hardwareEquipmentPurchaseHt);
            if (purchase.signum() <= 0) {
                return BigDecimal.ZERO;
            }
            int years = hardwareAmortizationYears == null ? 3 : Math.max(1, Math.min(10, hardwareAmortizationYears));
            return purchase.divide(BigDecimal.valueOf(years), 2, java.math.RoundingMode.HALF_UP);
        }

        public BigDecimal baseOperatingTotal() {
            return nz(accountant).add(nz(bankAndInsurance)).add(nz(cfe)).add(nz(saasAndHardware))
                .add(nz(officeAndCoworking)).add(nz(travelAndMeals)).add(nz(otherDeductible)).add(nz(subcontracting))
                .add(nz(businessMealsAnnual)).add(nz(telecomInternetAnnual)).add(nz(hardwareUnder500Annual))
                .add(annualHardwareAmortization()).add(nz(trainingAnnual));
        }

        /**
         * Status-aware operating expenses: unless {@code forceStatusOverhead} is true, Micro-entreprise omits
         * corporate CPA fees and Portage/CAE omit both corporate CPA fees and CFE (covered by management fees).
         */
        public BigDecimal effectiveOperatingTotal(LegalStatus status) {
            if (Boolean.TRUE.equals(forceStatusOverhead)) {
                return baseOperatingTotal();
            }
            BigDecimal acc = SimulatorOptimizations.isMicro(status) || SimulatorOptimizations.isPortageLike(status) ?
                BigDecimal.ZERO : nz(accountant);
            BigDecimal cfeCost = SimulatorOptimizations.isPortageLike(status) ? BigDecimal.ZERO : nz(cfe);
            return acc.add(nz(bankAndInsurance)).add(cfeCost).add(nz(saasAndHardware))
                .add(nz(officeAndCoworking)).add(nz(travelAndMeals)).add(nz(otherDeductible)).add(nz(subcontracting))
                .add(nz(businessMealsAnnual)).add(nz(telecomInternetAnnual)).add(nz(hardwareUnder500Annual))
                .add(annualHardwareAmortization()).add(nz(trainingAnnual));
        }

        /** Recoverable VAT on eligible 20% and 10% expense categories (including Year 1 full VAT on amortized hardware). */
        public BigDecimal potentialVatAnnual(LegalStatus status) {
            BigDecimal acc = !Boolean.TRUE.equals(forceStatusOverhead) &&
                (SimulatorOptimizations.isMicro(status) || SimulatorOptimizations.isPortageLike(status)) ?
                BigDecimal.ZERO : nz(accountant);
            BigDecimal vat20Base = acc.add(nz(saasAndHardware)).add(nz(telecomInternetAnnual))
                .add(nz(hardwareUnder500Annual)).add(nz(hardwareEquipmentPurchaseHt))
                .add(nz(officeAndCoworking)).add(nz(otherDeductible)).add(nz(subcontracting));
            BigDecimal vat10Base = nz(businessMealsAnnual).add(nz(travelAndMeals));
            return vat20Base.multiply(new BigDecimal("0.20"))
                .add(vat10Base.multiply(new BigDecimal("0.10")))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        }

        private static BigDecimal nz(BigDecimal v) {
            return v == null ? BigDecimal.ZERO : v.max(BigDecimal.ZERO);
        }
    }

    public record RemunerationInput(
        @DecimalMin("0") @DecimalMax("1") BigDecimal salaryShare,
        Boolean distributeDividends,
        Boolean preferBaremeForDividends,
        @DecimalMin("0") @DecimalMax("100000000") BigDecimal shareCapital,
        @DecimalMin("0") @DecimalMax("100000000") BigDecimal ccaBalance,
        @DecimalMin("0") @DecimalMax("100") BigDecimal ccaInterestRate,
        @DecimalMin("0") @DecimalMax("100") BigDecimal accidentWorkRate,
        @DecimalMin("0") @DecimalMax("100") BigDecimal portageFeeRate,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal portageFeeMonthlyCap,
        @DecimalMin("0") @DecimalMax("1") BigDecimal portageExpenseShare,
        Boolean acreEligible,
        @DecimalMin("0") @DecimalMax("1") BigDecimal acreRateOverride,
        @DecimalMin("0") @DecimalMax("10000") BigDecimal areDailyAmount,
        @Min(0) @Max(1095) Integer areRemainingDays,
        AreMode areMode,
        Boolean hasEmployee,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal employeeAnnualGross
    ) {
        public static final RemunerationInput DEFAULT = new RemunerationInput(
            new BigDecimal("0.55"), true, null, new BigDecimal("1000"), BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("1.0"), new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);

        public BigDecimal effectiveSalaryShare() {
            return salaryShare == null ? new BigDecimal("0.55") : salaryShare.max(BigDecimal.ZERO).min(BigDecimal.ONE);
        }

        public boolean shouldDistributeDividends() {
            return !Boolean.FALSE.equals(distributeDividends);
        }
    }

    public record OptimizationsInput(
        Boolean mayCseEnabled,
        @DecimalMin("0") @DecimalMax("100000") BigDecimal maySaasMonthly,
        @Min(0) @Max(20) Integer chequesCadeauxEvents,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal chequesCultureAnnual,
        @Min(0) @Max(365) Integer titresRestaurantDays,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal cesuAnnual,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal ancvAnnual,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal fmdAnnual,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal transitPassAnnual,
        @Min(0) @Max(7) Integer remoteDaysPerWeek,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal crecheAnnual,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal peeEmployerAbondement,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal percolEmployerAbondement,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal interessementAmount,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal ppvAmount,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal perIndividuelContribution,
        @Min(0) @Max(12) Integer rachatTrimestresCount,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal rachatTrimestresCostPerQuarter,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal madelinMutuellePrevoyance,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal artPurchaseAnnual,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal mecenatAnnual,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal cirEligibleExpenses,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal ciiEligibleExpenses,
        @DecimalMin("0") @DecimalMax("100") BigDecimal trademarkRoyaltyRate,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal ipBoxEligibleProfit,
        Boolean holdingEnabled,
        Boolean holdingIntegrationFiscale,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal holdingOverheadAnnual,
        @DecimalMin("0") @DecimalMax("100000000") BigDecimal sciPurchasePrice,
        @DecimalMin("0") @DecimalMax("100") BigDecimal sciGrossYieldPercent,
        Boolean sciIsMode,
        @DecimalMin("0") @DecimalMax("100000000") BigDecimal usufruitAmount,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal personalNichesAmount,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal girardinAmount,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal perMadelinContribution,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal perUnusedCarryForward,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal donsPersonalAmount,
        Boolean donsColuche,
        @Min(1) @Max(50) Integer usufruitDurationYears,
        @DecimalMin("0") @DecimalMax("100") BigDecimal usufruitGrossYieldPercent,
        @DecimalMin("0") @DecimalMax("100") BigDecimal treasuryYieldPercent,
        LegalStatus holdingOpCoStatus,
        @DecimalMin("0") @DecimalMax("1000000") BigDecimal mayBudgetAnnual
    ) {
        public static final OptimizationsInput DEFAULT = new OptimizationsInput(
            false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false,
            10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);

        /** Returns a copy with personal-level IR levers zeroed (used on the first leg of a Cumul simulation). */
        public OptimizationsInput withoutPersonalLevers() {
            return new OptimizationsInput(
                mayCseEnabled, maySaasMonthly, chequesCadeauxEvents, chequesCultureAnnual, titresRestaurantDays,
                cesuAnnual, ancvAnnual, fmdAnnual, transitPassAnnual, remoteDaysPerWeek, crecheAnnual,
                peeEmployerAbondement, percolEmployerAbondement, interessementAmount, ppvAmount,
                BigDecimal.ZERO, 0, rachatTrimestresCostPerQuarter, madelinMutuellePrevoyance,
                artPurchaseAnnual, mecenatAnnual, cirEligibleExpenses, ciiEligibleExpenses,
                trademarkRoyaltyRate, ipBoxEligibleProfit, holdingEnabled, holdingIntegrationFiscale, holdingOverheadAnnual,
                sciPurchasePrice, sciGrossYieldPercent, sciIsMode, usufruitAmount, BigDecimal.ZERO, BigDecimal.ZERO,
                perMadelinContribution, BigDecimal.ZERO, BigDecimal.ZERO, false,
                usufruitDurationYears, usufruitGrossYieldPercent, treasuryYieldPercent, holdingOpCoStatus, mayBudgetAnnual);
        }
    }

    public record SimulationInput(
        @Min(2025) @Max(2035) Integer taxYear,
        @DecimalMin("0") @DecimalMax("50000") BigDecimal tjm,
        @Min(0) @Max(365) Integer billedDays,
        @DecimalMin("0") @DecimalMax("10000000") BigDecimal forfaitRevenue,
        Boolean vatOptIn,
        LegalStatus status,
        @Valid HouseholdInput household,
        @Valid ExpensesInput expenses,
        @Valid RemunerationInput remuneration,
        @Valid OptimizationsInput optimizations,
        @Min(1) @Max(20) Integer activityYear,
        TaxZoneRegime taxZone
    ) {
        public int effectiveYear() {
            return taxYear == null ? 2026 : taxYear;
        }

        /** Activity year (1 = creation year with 0 EUR CFE, 2 = 50% CFE, 3+ = mature; defaults to 3 when omitted). */
        public int effectiveActivityYear() {
            return activityYear == null ? 3 : Math.max(1, activityYear);
        }

        public TaxZoneRegime effectiveTaxZone() {
            return taxZone == null ? TaxZoneRegime.NONE : taxZone;
        }

        public BigDecimal annualRevenueHt() {
            BigDecimal daily = (tjm == null ? new BigDecimal("600") : tjm.max(BigDecimal.ZERO))
                .multiply(BigDecimal.valueOf(billedDays == null ? 210 : Math.max(0, billedDays)));
            BigDecimal forfait = forfaitRevenue == null ? BigDecimal.ZERO : forfaitRevenue.max(BigDecimal.ZERO);
            return daily.add(forfait);
        }

        public HouseholdInput safeHousehold() {
            return household == null ? HouseholdInput.DEFAULT : household;
        }

        public ExpensesInput safeExpenses() {
            return expenses == null ? ExpensesInput.DEFAULT : expenses;
        }

        public RemunerationInput safeRemuneration() {
            return remuneration == null ? RemunerationInput.DEFAULT : remuneration;
        }

        public OptimizationsInput safeOptimizations() {
            return optimizations == null ? OptimizationsInput.DEFAULT : optimizations;
        }
    }

    public record FormulaLine(String category, String label, BigDecimal base, BigDecimal ratePercent, BigDecimal amount, String reference) {
    }

    public record ComplianceAlert(String severity, String code, String message, String reference) {
    }

    public record SocialProtectionScore(
        int retirementQuarters,
        BigDecimal estimatedAnnualPensionPoints,
        boolean unemploymentCovered,
        boolean dailyAllowancesCovered,
        boolean pumaTriggered,
        BigDecimal pumaAmount
    ) {
    }

    public record OptimizationDelta(String code, String label, BigDecimal netGainAnnual, boolean eligible, String note) {
    }

    /** Actionable next-lever recommendation with exact marginal annual wealth gain and UI field target. */
    public record RecommendedLever(
        String code,
        String label,
        String fieldKey,
        BigDecimal suggestedAmount,
        BigDecimal estimatedNetGainAnnual,
        String rationale,
        String reference
    ) {
    }

    /** Exact marginal before/after analysis for active optimization levers plus ranked recommendations. */
    public record LeversAnalysis(
        List<OptimizationDelta> activeLeverDeltas,
        List<RecommendedLever> recommendedLevers
    ) {
        public LeversAnalysis {
            activeLeverDeltas = List.copyOf(activeLeverDeltas);
            recommendedLevers = List.copyOf(recommendedLevers);
        }
    }

    /** Head-to-head comparison between personal-car IK reimbursement and a Company Vehicle (EV 70% AEN / AND / TVS). */
    public record VehicleComparison(
        BigDecimal ikAnnualAmount,
        BigDecimal ikNetWealthImpact,
        BigDecimal companyVehicleAnnualCost,
        BigDecimal companyVehicleAndReintegration,
        BigDecimal companyVehicleTvs,
        BigDecimal companyVehicleTaxableAen,
        BigDecimal companyVehicleNetWealthImpact,
        String recommended,
        BigDecimal annualAdvantage,
        List<FormulaLine> trail
    ) {
        public VehicleComparison {
            trail = List.copyOf(trail);
        }
    }

    /** One point along the 0..100% salary/dividend optimization sweep curve. */
    public record SweepPoint(
        BigDecimal salarySharePercent,
        BigDecimal salaryGross,
        BigDecimal dividendsGross,
        BigDecimal netImmediateCashAnnual,
        BigDecimal totalNetWealthAnnual,
        BigDecimal socialAndTaxesTotal,
        BigDecimal pumaTax,
        int retirementQuarters
    ) {
    }

    /** Statutory vertical marker on the salary/dividend sweep chart (4 quarters, PUMa floor, ACRE cap, optimum). */
    public record SweepMarker(String code, String label, BigDecimal salarySharePercent) {
    }

    public record SweepResponse(
        LegalStatus status,
        List<SweepPoint> points,
        List<SweepMarker> markers,
        BigDecimal optimalWealthSharePercent,
        BigDecimal optimalSafeSharePercent
    ) {
        public SweepResponse {
            points = List.copyOf(points);
            markers = List.copyOf(markers);
        }
    }

    public record CrossoverRequest(@Valid @NotNull SimulationInput input, @Size(max = 25) List<LegalStatus> statuses) {
        public CrossoverRequest {
            statuses = statuses == null ? null : List.copyOf(statuses);
        }
    }

    public record CrossoverSeries(
        LegalStatus status,
        List<BigDecimal> netCashByRevenue,
        List<BigDecimal> totalWealthByRevenue
    ) {
        public CrossoverSeries {
            netCashByRevenue = List.copyOf(netCashByRevenue);
            totalWealthByRevenue = List.copyOf(totalWealthByRevenue);
        }
    }

    public record CrossoverResponse(
        List<BigDecimal> revenuePointsHt,
        List<CrossoverSeries> series,
        List<LegalStatus> bestStatusByRevenue
    ) {
        public CrossoverResponse {
            revenuePointsHt = List.copyOf(revenuePointsHt);
            series = List.copyOf(series);
            bestStatusByRevenue = List.copyOf(bestStatusByRevenue);
        }
    }

    /** Personal Prélèvement à la Source (PAS) effective rate and estimated September N+1 IR regularization. */
    public record PasSummary(
        BigDecimal effectiveIrRatePercent,
        BigDecimal appliedPasRatePercent,
        BigDecimal pasWithheldAnnual,
        BigDecimal actualIrAnnual,
        BigDecimal estimatedPasRegularization,
        boolean customPasMode
    ) {
        public static final PasSummary ZERO = new PasSummary(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false);
    }

    /** Detailed professional expenses, tax-free reimbursements, VAT recovery and true net personal cost breakdown. */
    public record ExpensesBreakdown(
        BigDecimal totalOperatingHt,
        BigDecimal totalDeductibleHt,
        BigDecimal hardwareAnnualAmortization,
        BigDecimal soloMealsDeductible,
        BigDecimal ikAmount,
        BigDecimal grandDeplacementAmount,
        BigDecimal homeOfficeReimbursed,
        BigDecimal taxFreeReimbursementsTotal,
        BigDecimal recoverableVatAnnual,
        BigDecimal lostVatInMicroAnnual,
        BigDecimal estimatedTaxSavingsAnnual,
        BigDecimal realNetPersonalCostAnnual,
        BigDecimal taxFundedPercent
    ) {
        public static final ExpensesBreakdown ZERO = new ExpensesBreakdown(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    public record SimulationResult(
        LegalStatus status,
        int taxYear,
        BigDecimal annualRevenueHt,
        BigDecimal operatingExpenses,
        BigDecimal socialContributions,
        BigDecimal corporateTax,
        BigDecimal incomeTax,
        BigDecimal flatTaxAndPs,
        BigDecimal pumaTax,
        BigDecimal netImmediateCashAnnual,
        BigDecimal netImmediateCashMonthly,
        BigDecimal taxFreePerksAnnual,
        BigDecimal retirementAndSavingsAnnual,
        BigDecimal retainedCompanyCashAnnual,
        BigDecimal totalNetWealthAnnual,
        BigDecimal effectiveRetentionPercent,
        BigDecimal cdiEquivalentGrossAnnual,
        BigDecimal salaryGross,
        BigDecimal salaryNetBeforeIr,
        BigDecimal dividendsGross,
        BigDecimal dividendsNet,
        SocialProtectionScore socialProtection,
        PasSummary pasSummary,
        ExpensesBreakdown expensesBreakdown,
        List<FormulaLine> formulaTrail,
        List<ComplianceAlert> alerts,
        List<OptimizationDelta> optimizationDeltas
    ) {
        public SimulationResult {
            formulaTrail = List.copyOf(formulaTrail);
            alerts = List.copyOf(alerts);
            optimizationDeltas = List.copyOf(optimizationDeltas);
        }
    }

    public record CompareRequest(@Valid @NotNull SimulationInput input, @Size(max = 25) List<LegalStatus> statuses) {
        public CompareRequest {
            statuses = statuses == null ? null : List.copyOf(statuses);
        }
    }

    public record ComparisonResponse(
        int taxYear,
        List<SimulationResult> results,
        LegalStatus bestByCash,
        LegalStatus bestByWealth
    ) {
        public ComparisonResponse {
            results = List.copyOf(results);
        }
    }

    public record OptimizeRequest(@Valid @NotNull SimulationInput input, OptimizationObjective objective) {
    }

    public record OptimizeResponse(
        OptimizationObjective objective,
        BigDecimal optimalSalaryShare,
        Boolean optimalBaremeDividends,
        SimulationResult baseline,
        SimulationResult optimized,
        BigDecimal wealthGainAnnual
    ) {
    }

    public record ReverseRequest(@Valid @NotNull SimulationInput input, @DecimalMin("500") @DecimalMax("100000") BigDecimal targetNetMonthly) {
    }

    public record StatusTjm(LegalStatus status, BigDecimal requiredTjm, BigDecimal requiredAnnualCaHt, BigDecimal effectiveRetentionPercent) {
    }

    public record ReverseTjmResult(BigDecimal targetNetMonthly, int billedDays, List<StatusTjm> byStatus) {
        public ReverseTjmResult {
            byStatus = List.copyOf(byStatus);
        }
    }

    public record AreArceRequest(@Valid @NotNull SimulationInput input, @Min(12) @Max(36) Integer horizonMonths) {
    }

    public record AreArceComparison(
        int horizonMonths,
        BigDecimal arceGrossCapital,
        BigDecimal arceNetCashTotal,
        BigDecimal arceReliquatRights,
        BigDecimal maintienAreReceived,
        BigDecimal maintienCorporateRetained,
        BigDecimal maintienTotalWealth,
        BigDecimal arceTotalWealth,
        String recommended,
        List<FormulaLine> arceTrail,
        List<FormulaLine> maintienTrail,
        List<ComplianceAlert> alerts
    ) {
        public AreArceComparison {
            arceTrail = List.copyOf(arceTrail);
            maintienTrail = List.copyOf(maintienTrail);
            alerts = List.copyOf(alerts);
        }
    }

    public record StaffRoiResult(
        BigDecimal employeeGrossAnnual,
        BigDecimal employeeTotalEmployerCost,
        BigDecimal unlockedPerksAndSavings,
        BigDecimal unlockedTaxSavings,
        BigDecimal netFinancialImpact,
        boolean netPositive,
        List<FormulaLine> trail
    ) {
        public StaffRoiResult {
            trail = List.copyOf(trail);
        }
    }

    public record HoldingProjection(
        BigDecimal operatingProfitBeforeIs,
        BigDecimal operatingIs,
        BigDecimal upstreamDividend,
        BigDecimal holdingQpfcTax,
        BigDecimal holdingOverhead,
        BigDecimal netCashInHolding,
        BigDecimal personalIfDistributedNow,
        BigDecimal holdingTaxDeferralGain,
        BigDecimal breakEvenSurplus,
        BigDecimal sciYear1Cashflow,
        BigDecimal sci10YrEquity,
        List<FormulaLine> trail,
        List<ComplianceAlert> alerts
    ) {
        public HoldingProjection {
            trail = List.copyOf(trail);
            alerts = List.copyOf(alerts);
        }
    }

    public record MultiYearStep(
        @Min(0) @Max(20) int yearOffset,
        LegalStatus status,
        @DecimalMin("0") @DecimalMax("50000") BigDecimal tjm,
        @Min(0) @Max(365) Integer billedDays,
        Boolean acreEligible,
        AreMode areMode) {
    }

    public record MultiYearRequest(@Valid @NotNull SimulationInput baseInput, @Size(max = 10) List<@Valid MultiYearStep> steps) {
        public MultiYearRequest {
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }

    public record YearProjection(
        int calendarYear,
        LegalStatus status,
        BigDecimal annualRevenueHt,
        BigDecimal netImmediateCash,
        BigDecimal perksAndSavings,
        BigDecimal retainedCash,
        BigDecimal totalWealthYear,
        BigDecimal cumulativeWealth,
        int retirementQuarters
    ) {
    }

    public record MultiYearProjection(
        List<YearProjection> years,
        BigDecimal cumulativeCash,
        BigDecimal cumulativeRetained,
        BigDecimal cumulativePerksAndSavings,
        BigDecimal cumulativeTotalWealth,
        int totalRetirementQuarters,
        List<ComplianceAlert> alerts
    ) {
        public MultiYearProjection {
            years = List.copyOf(years);
            alerts = alerts == null ? List.of() : List.copyOf(alerts);
        }
    }

    public record PrefillResponse(
        BigDecimal tjm,
        int billedDays,
        BigDecimal annualExpenses,
        int kmPerYear,
        int vehicleHorsepower,
        boolean vehicleElectric,
        String legalForm,
        boolean vatExempt,
        BigDecimal accidentWorkRate
    ) {
    }

    public record ScenarioRequest(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 500) String description,
        @Min(2025) @Max(2035) Integer taxYear,
        Boolean favorite,
        @Valid @NotNull SimulationInput input,
        Long version
    ) {
    }

    public record ScenarioDto(
        Long id,
        String name,
        String description,
        int taxYear,
        boolean favorite,
        SimulationInput input,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        Long version
    ) {
        @Override
        public String toString() {
            return "ScenarioDto[id=" + id + "]";
        }
    }

    public record AiReviewResponse(String summary, List<String> traps, List<String> cpaQuestions, List<String> nextActions) {
        public AiReviewResponse {
            traps = List.copyOf(traps);
            cpaQuestions = List.copyOf(cpaQuestions);
            nextActions = List.copyOf(nextActions);
        }
    }
}
