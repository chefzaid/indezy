package dev.swirlit.indezy.tax;

import java.math.BigDecimal;
import java.util.List;

/**
 * Immutable statutory French tax, social security and fiscal optimization parameters for a single calendar year.
 * Figures cite official impots.gouv.fr, service-public.gouv.fr, urssaf.fr and BOFiP publications.
 */
public record TaxYearRules(
    int year,
    boolean provisional,
    BigDecimal pass,
    BigDecimal pmss,
    BigDecimal smicHourlyGross,
    BigDecimal smicAnnualGross,
    IrScale irScale,
    CorporateTax corporateTax,
    FlatTaxRules flatTax,
    AcreAreArceRules acreAreArce,
    PumaRules puma,
    PortageRules portage,
    EmployeeBenefitsRules benefits,
    GrandDeplacementScale grandDeplacement,
    MealDeductionRules mealDeduction,
    VehicleTaxRules vehicles,
    InnovationArtRules innovationArt,
    HoldingTaxRules holding,
    RealEstateRules realEstate,
    PersonalNichesRules personalNiches,
    TaxZonesRules taxZones
) {

    public record IrBracket(BigDecimal upperLimit, BigDecimal ratePercent) {
    }

    public record IrScale(
        List<IrBracket> brackets,
        BigDecimal qfCapPerHalfShare,
        BigDecimal salaryDeductionPercent,
        BigDecimal salaryDeductionMin,
        BigDecimal salaryDeductionMax,
        BigDecimal decoteSingleThreshold,
        BigDecimal decoteCoupleThreshold,
        BigDecimal decoteSingleBase,
        BigDecimal decoteCoupleBase,
        BigDecimal decoteRatePercent,
        BigDecimal cehrSingleBracket1,
        BigDecimal cehrSingleBracket2,
        BigDecimal cehrCoupleBracket1,
        BigDecimal cehrCoupleBracket2,
        BigDecimal cdhrFloorPercent,
        BigDecimal impatriateExemptPercent,
        BigDecimal microVflRfrPerPartCeiling
    ) {
        public IrScale {
            brackets = List.copyOf(brackets);
        }
    }

    public record CorporateTax(BigDecimal reducedLimit, BigDecimal reducedRatePercent, BigDecimal standardRatePercent) {
    }

    /** LFSS 2026 PFU = 31.4% (12.8% IR + 18.6% social levies); dividend Barème keeps 40% abatement & 6.8% deductible CSG. */
    public record FlatTaxRules(
        BigDecimal irPercent,
        BigDecimal socialLeviesPercent,
        BigDecimal dividendBaremeAbatementPercent,
        BigDecimal csgDeductiblePercent,
        BigDecimal eurlDividendCapitalThresholdPercent
    ) {
        public BigDecimal totalPfuPercent() {
            return irPercent.add(socialLeviesPercent);
        }
    }

    public record AcreAreArceRules(
        BigDecimal acreExemptionCapPercent,
        BigDecimal acreIncomeCapPassShare,
        BigDecimal acreUpperExitPassShare,
        int acreFilingDeadlineDays,
        BigDecimal arceCapitalSharePercent,
        BigDecimal arceRetirementLevyPercent,
        BigDecimal areMicroAbatementPercent,
        BigDecimal areDeductionCoefficient
    ) {
    }

    public record PumaRules(
        BigDecimal salaryExemptionPassShare,
        BigDecimal capitalTriggerPassShare,
        BigDecimal ratePercent,
        BigDecimal maxBasePassMultiple
    ) {
    }

    public record PortageRules(
        BigDecimal defaultFeePercent,
        BigDecimal financialReservePercent,
        BigDecimal businessBringerBonusPercent,
        BigDecimal paidLeavePercent,
        BigDecimal employerPayrollPercent,
        BigDecimal employeePayrollPercent
    ) {
    }

    public record EmployeeBenefitsRules(
        BigDecimal giftVoucherCapPerEvent,
        BigDecimal mealVoucherEmployerMaxPerDay,
        BigDecimal cesuAnnualCap,
        BigDecimal cesuFamilyTaxCreditPercent,
        BigDecimal ancvSocialCap,
        BigDecimal ancvFiscalCap,
        BigDecimal fmdSoloCap,
        BigDecimal fmdCombinedCap,
        BigDecimal remoteMonthlyPerWeeklyDay,
        BigDecimal remoteMonthlyMax,
        BigDecimal crecheTaxCreditPercent,
        BigDecimal peeEmployerMaxPassShare,
        BigDecimal percolEmployerMaxPassShare,
        BigDecimal interessementPayrollCapPercent,
        BigDecimal interessementIndividualPassShare,
        BigDecimal ppvStandardCap,
        BigDecimal ppvEnhancedCap,
        BigDecimal perMadelinBasePassShare,
        BigDecimal perSalariePercent,
        BigDecimal perMadelinMaxCap,
        BigDecimal perSalarieMaxCap
    ) {
    }

    public record GrandDeplacementScale(
        BigDecimal mealAllowance,
        BigDecimal lodgingParisIdf,
        BigDecimal lodgingProvince,
        BigDecimal discountAfterMonth3Percent,
        BigDecimal discountAfterMonth24Percent
    ) {
    }

    public record MealDeductionRules(BigDecimal homeMealValue, BigDecimal dailyCeiling) {
    }

    public record VehicleTaxRules(
        BigDecimal andCapElectric,
        BigDecimal andCapLowCo2,
        BigDecimal andCapMidCo2,
        BigDecimal andCapHighCo2,
        BigDecimal evAenAbatementPercent,
        BigDecimal evAenForfaitCap,
        BigDecimal evAenRealAbatementPercent,
        BigDecimal evAenRealCap,
        BigDecimal companyBikeTaxCreditPercent
    ) {
    }

    public record InnovationArtRules(
        BigDecimal artFloorAmount,
        BigDecimal artRevenuePercent,
        int artDeductionYears,
        BigDecimal mecenatCreditPercent,
        BigDecimal mecenatFloorAmount,
        BigDecimal mecenatRevenuePercent,
        BigDecimal cirRatePercent,
        BigDecimal ciiRatePercent,
        BigDecimal ciiExpenseCap
    ) {
    }

    public record HoldingTaxRules(
        BigDecimal mereFilleQpfcPercent,
        BigDecimal integrationFiscaleQpfcPercent,
        BigDecimal tmpQuarterlyRatePercent,
        BigDecimal ipBoxRatePercent,
        BigDecimal trademarkMicroBncAbatementPercent
    ) {
    }

    public record RealEstateRules(
        BigDecimal sciBuildingSharePercent,
        int sciAmortizationYears,
        BigDecimal usufruit5YrPercent,
        BigDecimal usufruit10YrPercent,
        BigDecimal usufruit15YrPercent,
        BigDecimal microFoncierAbatementPercent,
        BigDecimal microFoncierCap
    ) {
    }

    public record PersonalNichesRules(
        BigDecimal standardCap,
        BigDecimal extendedCap,
        BigDecimal girardinYieldPercent,
        BigDecimal donsCreditPercent,
        BigDecimal donsColucheCreditPercent,
        BigDecimal donsColucheCap
    ) {
    }

    public record TaxZonesRules(
        int zfrrFullYears,
        BigDecimal zfrrYear6Percent,
        BigDecimal zfrrYear7Percent,
        BigDecimal zfrrYear8Percent,
        BigDecimal zfuAnnualProfitCap
    ) {
    }
}
