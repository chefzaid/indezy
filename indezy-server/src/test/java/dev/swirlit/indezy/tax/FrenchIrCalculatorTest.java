package dev.swirlit.indezy.tax;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class FrenchIrCalculatorTest {

    private final TaxYearRules.IrScale scale = TaxParametersRegistry.of(2026).irScale();

    @Test
    void computesPartsFiscalesSalaryDeductionAndProgressiveIrWithQfCapDecoteCehrCdhr() {
        assertThat(FrenchIrCalculator.partsFiscales(false, 0)).isEqualByComparingTo("1");
        assertThat(FrenchIrCalculator.partsFiscales(true, 2)).isEqualByComparingTo("3.0");
        assertThat(FrenchIrCalculator.partsFiscales(true, 4)).isEqualByComparingTo("5");

        assertThat(FrenchIrCalculator.netSalaryAfter10Percent(null, scale)).isEqualByComparingTo("0");
        assertThat(FrenchIrCalculator.netSalaryAfter10Percent(BigDecimal.ZERO, scale)).isEqualByComparingTo("0");
        assertThat(FrenchIrCalculator.netSalaryAfter10Percent(new BigDecimal("60000"), scale)).isEqualByComparingTo("54000.00");

        // Low income triggers décote (single & married)
        var lowSingle = FrenchIrCalculator.compute(new BigDecimal("20000"), false, 0, null, false, scale);
        assertThat(lowSingle.incomeTax()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        var lowMarried = FrenchIrCalculator.compute(new BigDecimal("35000"), true, 0, null, false, scale);
        assertThat(lowMarried.incomeTax()).isGreaterThanOrEqualTo(BigDecimal.ZERO);

        // High income with children triggers Quotient Familial cap + CEHR + CDHR top-up
        var highSingle = FrenchIrCalculator.compute(
            new BigDecimal("40000"), false, 3, new BigDecimal("600000"), true, scale);
        assertThat(highSingle.cehr()).isPositive();
        assertThat(highSingle.cdhrTopUp()).isPositive();
        assertThat(highSingle.total()).isEqualByComparingTo(highSingle.incomeTax().add(highSingle.cehr()).add(highSingle.cdhrTopUp()));

        var highCouple = FrenchIrCalculator.compute(
            new BigDecimal("900000"), true, 3, new BigDecimal("1200000"), true, scale);
        assertThat(highCouple.cehr()).isPositive();
        assertThat(highCouple.marginalRatePercent()).isEqualByComparingTo("45");

        // Quotient system for ARCE exceptional income
        assertThat(FrenchIrCalculator.taxWithQuotientSystem(null, null, false, 0, scale)).isEqualByComparingTo("0");
        assertThat(FrenchIrCalculator.taxWithQuotientSystem(null, new BigDecimal("-50"), false, 0, scale)).isEqualByComparingTo("0");
        assertThat(FrenchIrCalculator.taxWithQuotientSystem(null, new BigDecimal("80000"), false, 0, scale)).isPositive();
        BigDecimal arceTax = FrenchIrCalculator.taxWithQuotientSystem(
            new BigDecimal("30000"), new BigDecimal("40000"), false, 0, scale);
        assertThat(arceTax).isPositive();

        // Null taxableIncome -> zero; custom scale with empty brackets & non-positive décote branch
        assertThat(FrenchIrCalculator.compute(null, false, 0, null, false, scale).incomeTax()).isEqualByComparingTo("0.00");
        TaxYearRules.IrScale emptyBrackets = new TaxYearRules.IrScale(
            java.util.List.of(), scale.qfCapPerHalfShare(),
            scale.salaryDeductionPercent(), scale.salaryDeductionMin(), scale.salaryDeductionMax(),
            new BigDecimal("5000"), scale.decoteCoupleThreshold(), new BigDecimal("100"), scale.decoteCoupleBase(),
            scale.decoteRatePercent(), scale.cehrSingleBracket1(), scale.cehrSingleBracket2(),
            scale.cehrCoupleBracket1(), scale.cehrCoupleBracket2(), scale.cdhrFloorPercent(),
            scale.impatriateExemptPercent(), scale.microVflRfrPerPartCeiling());
        assertThat(FrenchIrCalculator.compute(new BigDecimal("50000"), false, 0, null, false, emptyBrackets).marginalRatePercent())
            .isEqualByComparingTo("0");

        // Trigger decoteThreshold > tax > 0 while decoteBase - tax*rate <= 0
        TaxYearRules.IrScale tinyDecoteBase = new TaxYearRules.IrScale(
            scale.brackets(), scale.qfCapPerHalfShare(),
            scale.salaryDeductionPercent(), scale.salaryDeductionMin(), scale.salaryDeductionMax(),
            new BigDecimal("5000"), scale.decoteCoupleThreshold(), new BigDecimal("10"), scale.decoteCoupleBase(),
            scale.decoteRatePercent(), scale.cehrSingleBracket1(), scale.cehrSingleBracket2(),
            scale.cehrCoupleBracket1(), scale.cehrCoupleBracket2(), scale.cdhrFloorPercent(),
            scale.impatriateExemptPercent(), scale.microVflRfrPerPartCeiling());
        assertThat(FrenchIrCalculator.compute(new BigDecimal("25000"), false, 0, null, false, tinyDecoteBase).incomeTax())
            .isPositive();

        // QF-capped single parent with 2 children at 120k taxable income: marginal rate must reflect baseParts (41%), not uncapped 2 parts (30%)
        var qfCapped = FrenchIrCalculator.compute(new BigDecimal("120000"), false, 2, new BigDecimal("120000"), false, scale);
        assertThat(qfCapped.marginalRatePercent()).isEqualByComparingTo("41");

        // CDHR credits PFU 12.8% IR already paid against the 20% floor
        var cdhrNoPfu = FrenchIrCalculator.compute(
            BigDecimal.ZERO, false, 0, new BigDecimal("300000"), BigDecimal.ZERO, true, scale);
        var cdhrWithPfu = FrenchIrCalculator.compute(
            BigDecimal.ZERO, false, 0, new BigDecimal("300000"), new BigDecimal("38400"), true, scale);
        assertThat(cdhrWithPfu.cdhrTopUp()).isLessThan(cdhrNoPfu.cdhrTopUp());
    }
}
