package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.simulator.SimulatorDtos.AreArceComparison;
import dev.swirlit.indezy.simulator.SimulatorDtos.AreMode;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComparisonResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.HoldingProjection;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.MultiYearProjection;
import dev.swirlit.indezy.simulator.SimulatorDtos.MultiYearStep;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationObjective;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizeResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.ReverseTjmResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.StaffRoiResult;
import dev.swirlit.indezy.tax.TaxParametersRegistry;
import dev.swirlit.indezy.tax.TaxYearRules;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SimulatorEngineTest {

    private final SimulatorEngine engine = new SimulatorEngine();

    private SimulationInput baseInput(LegalStatus status, int tjm, int days) {
        return new SimulationInput(2026, BigDecimal.valueOf(tjm), days, BigDecimal.ZERO, true, status,
            HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT);
    }

    @Test
    void taxParameters2026ReflectOfficialLfssAndLfiRates() {
        TaxYearRules rules2026 = TaxParametersRegistry.of(2026);
        assertThat(rules2026.pass()).isEqualByComparingTo("48060");
        assertThat(rules2026.flatTax().totalPfuPercent()).isEqualByComparingTo("31.4");
        assertThat(rules2026.flatTax().socialLeviesPercent()).isEqualByComparingTo("18.6");
        assertThat(rules2026.acreAreArce().acreExemptionCapPercent()).isEqualByComparingTo("25.0");
        assertThat(rules2026.acreAreArce().acreFilingDeadlineDays()).isEqualTo(60);
        assertThat(rules2026.acreAreArce().arceCapitalSharePercent()).isEqualByComparingTo("60.0");
        assertThat(rules2026.benefits().cesuAnnualCap()).isEqualByComparingTo("2591");
        assertThat(TaxParametersRegistry.of(2027).year()).isEqualTo(2027);
    }

    @Test
    void everyLegalStatusSimulatesCleanlyAndProducesNonNegativeWealth() {
        for (LegalStatus status : LegalStatus.values()) {
            SimulationResult res = engine.simulate(baseInput(status, 650, 210));
            assertThat(res.status()).isEqualTo(status);
            assertThat(res.annualRevenueHt()).isEqualByComparingTo("136500.00");
            assertThat(res.totalNetWealthAnnual()).isPositive();
            assertThat(res.formulaTrail()).isNotEmpty();
        }
    }

    @Test
    void microBreachesCeilingAndVatAlertsWhenRevenueExceedsCaps() {
        SimulationInput franchiseInput = new SimulationInput(2026, BigDecimal.valueOf(500), 200, BigDecimal.ZERO, false,
            LegalStatus.MICRO_BNC, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT);
        SimulationResult res = engine.simulate(franchiseInput);
        assertThat(res.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("MICRO_CEILING_BREACH", "VAT_THRESHOLD_BREACH");
    }

    @Test
    void acre2026ReducesMicroContributionsAndEmits60DayDeadlineAlert() {
        RemunerationInput withAcre = new RemunerationInput(new BigDecimal("0.55"), true, null, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            true, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        SimulationInput base = baseInput(LegalStatus.MICRO_BNC, 400, 150);
        SimulationInput acreInput = new SimulationInput(2026, BigDecimal.valueOf(400), 150, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BNC, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, withAcre, OptimizationsInput.DEFAULT);

        SimulationResult normal = engine.simulate(base);
        SimulationResult acre = engine.simulate(acreInput);

        assertThat(acre.socialContributions()).isLessThan(normal.socialContributions());
        assertThat(acre.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("ACRE_2026_RULE");
    }

    @Test
    void sasuZeroSalaryWithLargeDividendsTriggersPumaAndUnder4QuartersAlerts() {
        RemunerationInput zeroSalary = new RemunerationInput(BigDecimal.ZERO, true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        SimulationInput input = new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, zeroSalary, OptimizationsInput.DEFAULT);

        SimulationResult res = engine.simulate(input);
        assertThat(res.pumaTax()).isPositive();
        assertThat(res.socialProtection().pumaTriggered()).isTrue();
        assertThat(res.socialProtection().retirementQuarters()).isZero();
        assertThat(res.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("PUMA_TRIGGERED", "UNDER_4_RETIREMENT_QUARTERS");
    }

    @Test
    void eurlHighShareCapitalShieldsDividendsFromTnsCharges() {
        RemunerationInput lowCapital = new RemunerationInput(new BigDecimal("0.40"), true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        RemunerationInput highCapital = new RemunerationInput(new BigDecimal("0.40"), true, false, new BigDecimal("300000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);

        SimulationResult resLow = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.EURL_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, lowCapital, OptimizationsInput.DEFAULT));
        SimulationResult resHigh = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.EURL_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, highCapital, OptimizationsInput.DEFAULT));

        assertThat(resHigh.socialContributions()).isLessThan(resLow.socialContributions());
        assertThat(resHigh.netImmediateCashAnnual()).isGreaterThan(resLow.netImmediateCashAnnual());
    }

    @Test
    void optimizationLeversRespectSoloVsEmployeeEligibilityAndBoostWealth() {
        OptimizationsInput perks = new OptimizationsInput(
            true, new BigDecimal("25"), 4, new BigDecimal("400"), 180,
            new BigDecimal("2591"), new BigDecimal("560"), new BigDecimal("600"), BigDecimal.ZERO, 3, new BigDecimal("3000"),
            new BigDecimal("3800"), new BigDecimal("5000"), new BigDecimal("6000"), BigDecimal.ZERO,
            new BigDecimal("5000"), 1, new BigDecimal("4500"), new BigDecimal("2000"),
            new BigDecimal("5000"), new BigDecimal("2000"), new BigDecimal("5000"), new BigDecimal("5000"),
            new BigDecimal("3.0"), new BigDecimal("10000"), false, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, new BigDecimal("2000"), new BigDecimal("4000"));
        ExpensesInput mobility = new ExpensesInput(
            new BigDecimal("2400"), new BigDecimal("1200"), new BigDecimal("600"), new BigDecimal("2400"),
            BigDecimal.ZERO, new BigDecimal("1200"), BigDecimal.ZERO, BigDecimal.ZERO,
            8000, 6, true, BigDecimal.ZERO, null, new BigDecimal("1800"), new BigDecimal("300"), new BigDecimal("600"),
            40, true, 5, 60);

        // Solo SASU -> May/CSE and PEE/PERCOL blocked with alerts
        SimulationResult solo = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(800), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, mobility, RemunerationInput.DEFAULT, perks));
        assertThat(solo.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("MAY_REQUIRES_EMPLOYEE", "EPARGNE_REQUIRES_EMPLOYEE", "TRADEMARK_AUDIT_GUARD", "ART_DISPLAY_RULE");
        assertThat(solo.taxFreePerksAnnual()).isPositive();
        assertThat(solo.retirementAndSavingsAnnual()).isPositive();

        // Portage unlocks May/CSE & PEE/PERCOL cleanly
        SimulationResult portage = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(800), 210, BigDecimal.ZERO, true,
            LegalStatus.PORTAGE, HouseholdInput.DEFAULT, mobility, RemunerationInput.DEFAULT, perks));
        assertThat(portage.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .doesNotContain("MAY_REQUIRES_EMPLOYEE", "EPARGNE_REQUIRES_EMPLOYEE");
        assertThat(portage.retirementAndSavingsAnnual()).isGreaterThan(solo.retirementAndSavingsAnnual());
    }

    @Test
    void compareAutoOptimizeReverseAreArceStaffHoldingAndMultiYearWorkEndToEnd() {
        SimulationInput sasu = baseInput(LegalStatus.SASU_IS, 700, 210);

        ComparisonResponse cmp = engine.compare(sasu, null);
        assertThat(cmp.results()).isNotEmpty();
        assertThat(cmp.bestByCash()).isNotNull();
        assertThat(cmp.bestByWealth()).isNotNull();

        OptimizeResponse opt = engine.autoOptimize(sasu, OptimizationObjective.MAX_NET_SAFE_PROTECTION);
        assertThat(opt.optimized().socialProtection().retirementQuarters()).isEqualTo(4);
        assertThat(opt.optimized().socialProtection().pumaTriggered()).isFalse();

        ReverseTjmResult rev = engine.reverseTjm(sasu, new BigDecimal("5000"));
        assertThat(rev.byStatus()).isNotEmpty();
        assertThat(rev.byStatus().getFirst().requiredTjm()).isPositive();

        RemunerationInput areRem = new RemunerationInput(BigDecimal.ZERO, false, null, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            true, null, new BigDecimal("75"), 540, AreMode.MAINTIEN, true, new BigDecimal("6000"));
        SimulationInput areInput = new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, areRem,
            new OptimizationsInput(true, new BigDecimal("25"), 4, new BigDecimal("400"), 180,
                new BigDecimal("2591"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
                new BigDecimal("3800"), new BigDecimal("6000"), new BigDecimal("8000"), BigDecimal.ZERO,
                BigDecimal.ZERO, 0, new BigDecimal("4500"), BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, true, true, new BigDecimal("2500"),
                new BigDecimal("250000"), new BigDecimal("6.5"), true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));

        AreArceComparison areCmp = engine.compareAreArce(areInput, 24);
        assertThat(areCmp.arceGrossCapital()).isPositive();
        assertThat(areCmp.maintienAreReceived()).isPositive();
        assertThat(areCmp.recommended()).isIn("MAINTIEN", "ARCE");

        StaffRoiResult staffRoi = engine.evaluateStaffRoi(areInput);
        assertThat(staffRoi.employeeTotalEmployerCost()).isPositive();
        assertThat(staffRoi.unlockedPerksAndSavings()).isPositive();

        HoldingProjection holding = engine.evaluateHolding(areInput);
        assertThat(holding.upstreamDividend()).isPositive();
        assertThat(holding.holdingTaxDeferralGain()).isPositive();
        assertThat(holding.sci10YrEquity()).isPositive();

        MultiYearProjection proj = engine.projectMultiYear(sasu, List.of(
            new MultiYearStep(0, LegalStatus.MICRO_BNC, BigDecimal.valueOf(500), 180, true, AreMode.NONE),
            new MultiYearStep(1, LegalStatus.SASU_IS, BigDecimal.valueOf(650), 210, false, AreMode.NONE),
            new MultiYearStep(2, LegalStatus.EURL_IS, BigDecimal.valueOf(700), 210, false, AreMode.NONE)
        ));
        assertThat(proj.years()).hasSize(3);
        assertThat(proj.cumulativeTotalWealth()).isEqualByComparingTo(proj.years().getLast().cumulativeWealth());
    }
}
