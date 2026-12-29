package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.simulator.SimulatorDtos.AreArceComparison;
import dev.swirlit.indezy.simulator.SimulatorDtos.AreMode;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComparisonResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.CrossoverResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesBreakdown;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.HoldingProjection;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.LeversAnalysis;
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
import dev.swirlit.indezy.simulator.SimulatorDtos.SweepResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.TaxZoneRegime;
import dev.swirlit.indezy.simulator.SimulatorDtos.VehicleComparison;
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
            HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null);
    }

    @Test
    void taxParameters2026ReflectOfficialLfssAndLfiRates() {
        TaxYearRules rules2026 = TaxParametersRegistry.of(2026);
        assertThat(rules2026.pass()).isEqualByComparingTo("48060");
        assertThat(rules2026.irScale().decoteSingleThreshold()).isEqualByComparingTo("1982");
        assertThat(rules2026.irScale().decoteCoupleThreshold()).isEqualByComparingTo("3277");
        assertThat(rules2026.irScale().decoteSingleBase()).isEqualByComparingTo("897");
        assertThat(rules2026.irScale().decoteCoupleBase()).isEqualByComparingTo("1483");
        assertThat(rules2026.irScale().microVflRfrPerPartCeiling()).isEqualByComparingTo("29315");
        assertThat(rules2026.flatTax().totalPfuPercent()).isEqualByComparingTo("31.4");
        assertThat(rules2026.flatTax().socialLeviesPercent()).isEqualByComparingTo("18.6");
        assertThat(rules2026.acreAreArce().acreExemptionCapPercent()).isEqualByComparingTo("25.0");
        assertThat(rules2026.acreAreArce().acreUpperExitPassShare()).isEqualByComparingTo("1.00");
        assertThat(rules2026.acreAreArce().acreFilingDeadlineDays()).isEqualTo(60);
        assertThat(rules2026.acreAreArce().arceCapitalSharePercent()).isEqualByComparingTo("60.0");
        assertThat(rules2026.benefits().cesuAnnualCap()).isEqualByComparingTo("2591");
        assertThat(rules2026.benefits().perMadelinMaxCap()).isEqualByComparingTo("88911");
        assertThat(rules2026.benefits().perSalarieMaxCap()).isEqualByComparingTo("37680");
        assertThat(rules2026.vehicles().evAenAbatementPercent()).isEqualByComparingTo("70");
        assertThat(rules2026.vehicles().evAenForfaitCap()).isEqualByComparingTo("4641.60");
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
            LegalStatus.MICRO_BNC, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null);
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
            LegalStatus.MICRO_BNC, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, withAcre, OptimizationsInput.DEFAULT, null, null);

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
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, zeroSalary, OptimizationsInput.DEFAULT, null, null);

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
            LegalStatus.EURL_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, lowCapital, OptimizationsInput.DEFAULT, null, null));
        SimulationResult resHigh = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.EURL_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, highCapital, OptimizationsInput.DEFAULT, null, null));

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
            BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, new BigDecimal("2000"), new BigDecimal("4000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        ExpensesInput mobility = new ExpensesInput(
            new BigDecimal("2400"), new BigDecimal("1200"), new BigDecimal("600"), new BigDecimal("2400"),
            BigDecimal.ZERO, new BigDecimal("1200"), BigDecimal.ZERO, BigDecimal.ZERO,
            8000, 6, true, BigDecimal.ZERO, null, new BigDecimal("1800"), new BigDecimal("300"), new BigDecimal("600"),
            40, true, 5, 60, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR, BigDecimal.ZERO, 0, true);

        // Solo SASU -> employee-only levers blocked with clear legal compliance alerts
        SimulationResult solo = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(800), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, mobility, RemunerationInput.DEFAULT, perks, null, null));
        assertThat(solo.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("MAY_REQUIRES_EMPLOYEE", "EPARGNE_REQUIRES_EMPLOYEE", "DAILY_PERKS_REQUIRE_EMPLOYEE",
                "CRECHE_REQUIRES_EMPLOYEE", "GRAND_DEPLACEMENT_REEL_MANDATAIRE",
                "CESU_CIF_REQUIRES_EMPLOYEE", "COMPANY_BIKE_IS_REQUIRES_EMPLOYEE",
                "TRADEMARK_AUDIT_GUARD", "ART_DISPLAY_RULE");
        assertThat(solo.taxFreePerksAnnual()).isPositive();
        assertThat(solo.retirementAndSavingsAnnual()).isPositive();

        // Default comparison excludes CUMUL_MICRO_SASU so single-activity statuses are compared fairly
        ComparisonResponse defaultCmp = engine.compare(baseInput(LegalStatus.SASU_IS, 750, 210), null);
        assertThat(defaultCmp.results()).extracting(SimulationResult::status)
            .doesNotContain(LegalStatus.CUMUL_MICRO_SASU);
        // Explicitly simulating CUMUL_MICRO_SASU emits a RISK alert on art. L64 LPF
        SimulationResult cumul = engine.simulate(baseInput(LegalStatus.CUMUL_MICRO_SASU, 750, 210));
        assertThat(cumul.alerts()).anyMatch(a -> "RISK".equals(a.severity()) && "CUMUL_DISTINCT_ACTIVITY".equals(a.code()));

        // Dedicated May.fr budget works in Portage & company with employee, blocked when solo
        OptimizationsInput mayBudgetOpt = new OptimizationsInput(false, BigDecimal.ZERO, 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO,
            LegalStatus.SASU_IS, new BigDecimal("4000"));
        SimulationResult portageMay = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.PORTAGE, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, mayBudgetOpt, null, null));
        assertThat(portageMay.taxFreePerksAnnual()).isEqualByComparingTo("4000.00");
        SimulationResult soloMay = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, mayBudgetOpt, null, null));
        assertThat(soloMay.taxFreePerksAnnual()).isEqualByComparingTo("0.00");
        assertThat(soloMay.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("MAY_REQUIRES_EMPLOYEE");
        RemunerationInput withStaff = new RemunerationInput(new BigDecimal("0.40"), true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, true, new BigDecimal("6000"));
        SimulationResult companyMay = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, withStaff, mayBudgetOpt, null, null));
        assertThat(companyMay.taxFreePerksAnnual()).isEqualByComparingTo("4000.00");
        assertThat(companyMay.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("MAY_COLLECTIVE_RULE");

        // Portage unlocks May/CSE & PEE/PERCOL cleanly
        SimulationResult portage = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(800), 210, BigDecimal.ZERO, true,
            LegalStatus.PORTAGE, HouseholdInput.DEFAULT, mobility, RemunerationInput.DEFAULT, perks, null, null));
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
                new BigDecimal("250000"), new BigDecimal("6.5"), true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO), null, null);

        AreArceComparison areCmp = engine.compareAreArce(areInput, 24);
        assertThat(areCmp.arceGrossCapital()).isPositive();
        assertThat(areCmp.maintienAreReceived()).isPositive();
        assertThat(areCmp.recommended()).isIn("MAINTIEN_ARE", "ARCE");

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

    @Test
    void coversMicroVlImpatriateCaePortageCapAreOptimizeHoldingSciIrAndDefaults() {
        // Null status / zero days default + Micro BIC with versement libératoire & spouse income
        HouseholdInput vlSpouse = new HouseholdInput(true, 1, new BigDecimal("45000"), new BigDecimal("5000"),
            true, new BigDecimal("30.0"), true, true, null, false, null, BigDecimal.ZERO);
        RemunerationInput caeAcre = new RemunerationInput(new BigDecimal("0.50"), false, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, null, new BigDecimal("500"), new BigDecimal("0.08"),
            true, new BigDecimal("25.0"), BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);

        SimulationResult microVl = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(350), 150, BigDecimal.ZERO,
            false, LegalStatus.MICRO_BIC_SERVICES, vlSpouse, ExpensesInput.DEFAULT, caeAcre, OptimizationsInput.DEFAULT, null, null));
        assertThat(microVl.incomeTax()).isPositive();

        // CAE default fee + Portage monthly fee cap + EURL ACRE + SASU ACRE + Hybrid zero slices
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(600), 210, BigDecimal.ZERO, true,
            LegalStatus.CAE, vlSpouse, ExpensesInput.DEFAULT, caeAcre, OptimizationsInput.DEFAULT, null, null)).annualRevenueHt()).isPositive();
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(600), 210, BigDecimal.ZERO, true,
            LegalStatus.EURL_IS, vlSpouse, ExpensesInput.DEFAULT, caeAcre, OptimizationsInput.DEFAULT, null, null)).socialContributions()).isPositive();
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(600), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, vlSpouse, ExpensesInput.DEFAULT, caeAcre, OptimizationsInput.DEFAULT, null, null)).salaryGross()).isPositive();
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.ZERO, 0, BigDecimal.ZERO, true,
            null, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null))
            .effectiveRetentionPercent()).isEqualByComparingTo("0.0");

        // Auto-optimize under ARE + compare custom list + reverseTjm default days
        assertThat(engine.autoOptimize(baseInput(LegalStatus.SASU_IS, 700, 210), OptimizationObjective.MAX_NET_UNDER_ARE)
            .optimized()).isNotNull();
        assertThat(engine.autoOptimize(baseInput(LegalStatus.SASU_IS, 700, 210), null).optimized()).isNotNull();
        assertThat(engine.compare(baseInput(LegalStatus.SASU_IS, 600, 200), List.of(LegalStatus.SASU_IS)).results()).hasSize(1);
        assertThat(engine.reverseTjm(new SimulationInput(2026, BigDecimal.valueOf(600), 0, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null),
            new BigDecimal("4000")).billedDays()).isEqualTo(210);

        // ARE-ARCE on MICRO, staff ROI with 0 gross, holding without integration & SCI at IR, default multi-year steps
        assertThat(engine.compareAreArce(baseInput(LegalStatus.MICRO_BNC, 500, 200), 24).arceGrossCapital()).isPositive();
        assertThat(engine.evaluateStaffRoi(baseInput(LegalStatus.SASU_IS, 600, 200)).employeeGrossAnnual()).isPositive();
        OptimizationsInput sciIr = new OptimizationsInput(false, null, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, true, false,
            BigDecimal.ZERO, new BigDecimal("200000"), BigDecimal.ZERO, false, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        assertThat(engine.evaluateHolding(new SimulationInput(2026, BigDecimal.valueOf(800), 210, BigDecimal.ZERO, true,
            LegalStatus.HOLDING_SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, sciIr, null, null))
            .sci10YrEquity()).isPositive();
        assertThat(engine.projectMultiYear(baseInput(LegalStatus.SASU_IS, 600, 200), null).years()).hasSize(5);
    }

    @Test
    void autoOptimizeReplacesInvalidBaselineAndMicroSubtractsOtherIncomeBaselineIr() {
        // 1. Baseline with 0% salary in SASU triggers PUMa and 0 quarters, yet has higher cash than valid mixes.
        // MAX_NET_SAFE_PROTECTION must still pick a valid candidate (>=4 quarters, no PUMa), never the invalid baseline.
        RemunerationInput zeroSalary = new RemunerationInput(BigDecimal.ZERO, true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        SimulationInput unsafeSasu = new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, zeroSalary, OptimizationsInput.DEFAULT, null, null);

        OptimizeResponse safe = engine.autoOptimize(unsafeSasu, OptimizationObjective.MAX_NET_SAFE_PROTECTION);
        assertThat(safe.baseline().socialProtection().pumaTriggered()).isTrue();
        assertThat(safe.optimized().socialProtection().retirementQuarters()).isEqualTo(4);
        assertThat(safe.optimized().socialProtection().pumaTriggered()).isFalse();
        assertThat(safe.optimalSalaryShare()).isPositive();

        // 2. MAX_NET_UNDER_ARE with non-zero baseline salary in SASU must choose 0% salary.
        OptimizeResponse underAre = engine.autoOptimize(baseInput(LegalStatus.SASU_IS, 700, 210), OptimizationObjective.MAX_NET_UNDER_ARE);
        assertThat(underAre.optimalSalaryShare()).isEqualByComparingTo("0.00");

        // 3. Micro IR with 0 CA and non-zero otherIncome must attribute 0 incremental IR to the micro activity.
        HouseholdInput withOther = new HouseholdInput(false, 0, BigDecimal.ZERO, new BigDecimal("40000"),
            false, null, false, false, null, false, null, BigDecimal.ZERO);
        SimulationInput zeroMicro = new SimulationInput(2026, BigDecimal.ZERO, 0, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BNC, withOther, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null);
        assertThat(engine.simulate(zeroMicro).incomeTax()).isEqualByComparingTo("0.00");
    }

    @Test
    void compareAreArceChargesOnlyIncrementalHouseholdIrWhenSpouseHasIncome() {
        // Married couple where spouse earns 60k EUR; ARE is 70 EUR/day for 365 days over 12 months (~25.5k gross).
        // Maintien ARE net MUST NOT subtract the spouse's entire household IR (only incremental IR due to ARE).
        HouseholdInput marriedWithSpouse = new HouseholdInput(true, 0, new BigDecimal("60000"), BigDecimal.ZERO,
            false, null, false, false, null, false, null, BigDecimal.ZERO);
        RemunerationInput areRem = new RemunerationInput(BigDecimal.ZERO, false, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            true, null, new BigDecimal("70"), 365, AreMode.MAINTIEN, false, BigDecimal.ZERO);
        SimulationInput input = new SimulationInput(2026, BigDecimal.valueOf(600), 200, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, marriedWithSpouse, ExpensesInput.DEFAULT, areRem, OptimizationsInput.DEFAULT, null, null);

        AreArceComparison cmp = engine.compareAreArce(input, 12);
        // Gross ARE = 70 * 365 = 25,550 EUR; incremental tax at 11%-30% marginal bracket is well below 7,500 EUR,
        // so net ARE must be > 18,000 EUR (before the fix, spouse's IR dragged it way down).
        assertThat(cmp.maintienAreReceived()).isGreaterThan(new BigDecimal("18000"));
        assertThat(cmp.recommended()).isIn("MAINTIEN_ARE", "ARCE");
    }

    @Test
    void coversExtrapolatedTnsBaremeDividendsCumulBelowCeilingAndMultiYearNullFields() {
        // High revenue (> 3 PASS) triggers extrapolateTnsAbove3Pass + CCA interest + barème dividend auto-choice
        RemunerationInput highTnsRem = new RemunerationInput(new BigDecimal("0.90"), true, null, new BigDecimal("10000"),
            new BigDecimal("20000"), new BigDecimal("4.0"), BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        SimulationResult highEurl = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(1500), 220, BigDecimal.ZERO,
            true, LegalStatus.EURL_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, highTnsRem, OptimizationsInput.DEFAULT, null, null));
        assertThat(highEurl.socialContributions()).isPositive();

        // Low-income married household triggers auto-barème on dividends (preferBareme = null, baremeTotal < pfuTotal)
        HouseholdInput lowMarried = new HouseholdInput(true, 2, BigDecimal.ZERO, BigDecimal.ZERO,
            false, null, false, false, null, false, null, BigDecimal.ZERO);
        RemunerationInput lowSalaryDivs = new RemunerationInput(BigDecimal.ZERO, true, null, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        SimulationResult baremeSasu = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(200), 100, BigDecimal.ZERO,
            true, LegalStatus.SASU_IS, lowMarried, ExpensesInput.DEFAULT, lowSalaryDivs, OptimizationsInput.DEFAULT, null, null));
        assertThat(baremeSasu.formulaTrail()).anyMatch(line -> line.label().contains("Barème progressif"));

        // Cumul statuses below micro ceiling hit single-slice fallback
        assertThat(engine.simulate(baseInput(LegalStatus.CUMUL_MICRO_SASU, 200, 150)).status())
            .isEqualTo(LegalStatus.CUMUL_MICRO_SASU);
        assertThat(engine.simulate(baseInput(LegalStatus.CUMUL_PORTAGE_MICRO, 200, 150)).status())
            .isEqualTo(LegalStatus.CUMUL_PORTAGE_MICRO);

        // Multi-year step with null fields inherits from baseInput; autoOptimize MAX_NET_CASH & empty compare list
        MultiYearProjection proj = engine.projectMultiYear(baseInput(LegalStatus.HOLDING_SASU_IS, 700, 210),
            List.of(new MultiYearStep(0, null, null, null, null, null)));
        assertThat(proj.years()).hasSize(1);
        assertThat(engine.autoOptimize(baseInput(LegalStatus.HOLDING_SASU_IS, 700, 210), OptimizationObjective.MAX_NET_CASH)
            .optimized().netImmediateCashAnnual()).isPositive();
        assertThat(engine.autoOptimize(baseInput(LegalStatus.HOLDING_SASU_IS, 700, 210), OptimizationObjective.MAX_NET_UNDER_ARE)
            .optimalSalaryShare()).isEqualByComparingTo("0.00");
        assertThat(engine.compare(baseInput(LegalStatus.SASU_IS, 600, 200), List.of()).results()).hasSize(6);
        assertThat(engine.reverseTjm(new SimulationInput(2026, BigDecimal.valueOf(600), null, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null),
            new BigDecimal("3500")).billedDays()).isEqualTo(210);
    }

    @Test
    void regressionHoldingProfitBeforeIsMicroAreWealthStaffPayrollCostAndSasuIrRoyalty() {
        // 1. evaluateHolding with distributeDividends=false must still include retained cash in operatingProfitBeforeIs
        RemunerationInput retainOnly = new RemunerationInput(new BigDecimal("0.30"), false, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        HoldingProjection holding = engine.evaluateHolding(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, retainOnly, OptimizationsInput.DEFAULT, null, null));
        assertThat(holding.upstreamDividend()).isPositive();
        assertThat(holding.operatingProfitBeforeIs()).isEqualByComparingTo(holding.upstreamDividend().add(holding.operatingIs()));

        // 2. compareAreArce for Micro includes Micro net business wealth in maintienTotalWealth & uses 50% abatement for BIC
        RemunerationInput microAreRem = new RemunerationInput(new BigDecimal("0.55"), true, null, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            true, null, new BigDecimal("80"), 540, AreMode.MAINTIEN, false, BigDecimal.ZERO);
        AreArceComparison bncAre = engine.compareAreArce(new SimulationInput(2026, BigDecimal.valueOf(200), 150, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BNC, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, microAreRem, OptimizationsInput.DEFAULT, null, null), 24);
        AreArceComparison bicAre = engine.compareAreArce(new SimulationInput(2026, BigDecimal.valueOf(200), 150, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BIC_SERVICES, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, microAreRem, OptimizationsInput.DEFAULT, null, null), 24);
        assertThat(bncAre.maintienTotalWealth()).isGreaterThan(bncAre.maintienAreReceived());
        assertThat(bicAre.maintienAreReceived()).isGreaterThan(bncAre.maintienAreReceived());

        // 3. evaluateStaffRoi deducts employee payroll cost so hiring with zero perks while retaining cash is negative,
        //    and direct simulate() deducts employee payroll cost when hasEmployee=true
        StaffRoiResult noPerksRetainRoi = engine.evaluateStaffRoi(new SimulationInput(2026, BigDecimal.valueOf(700), 210,
            BigDecimal.ZERO, true, LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, retainOnly,
            OptimizationsInput.DEFAULT, null, null));
        assertThat(noPerksRetainRoi.unlockedPerksAndSavings()).isEqualByComparingTo("0.00");
        assertThat(noPerksRetainRoi.netPositive()).isFalse();

        // 5. taxYear=2025 with microVersementLiberatoire=true must not throw NPE when FrenchFigures(2025) discharge rate is null
        HouseholdInput vl2025 = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false, null, false, true, null, false, null, BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2025, BigDecimal.valueOf(300), 150, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BNC, vl2025, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null))
            .incomeTax()).isEqualByComparingTo("990.00");
        assertThat(engine.simulate(new SimulationInput(2025, BigDecimal.valueOf(300), 150, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BIC_SERVICES, vl2025, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null))
            .incomeTax()).isEqualByComparingTo("765.00");

        RemunerationInput withStaffRem = new RemunerationInput(new BigDecimal("0.55"), true, null, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, true, new BigDecimal("10000"));
        SimulationResult soloRes = engine.simulate(baseInput(LegalStatus.SASU_IS, 700, 210));
        SimulationResult staffRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, withStaffRem, OptimizationsInput.DEFAULT, null, null));
        assertThat(staffRes.operatingExpenses()).isEqualByComparingTo(soloRes.operatingExpenses().add(new BigDecimal("11050.00")));

        // 4. SASU_IR does not vanish revenue via IS-only trademark royalties or IP Box
        OptimizationsInput withRoyalty = new OptimizationsInput(false, null, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("10.0"), new BigDecimal("20000"), false, false,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        SimulationResult sasuIrNoRoyalty = engine.simulate(baseInput(LegalStatus.SASU_IR, 600, 200));
        SimulationResult sasuIrRoyalty = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(600), 200, BigDecimal.ZERO, true,
            LegalStatus.SASU_IR, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, withRoyalty, null, null));
        assertThat(sasuIrRoyalty.netImmediateCashAnnual()).isEqualByComparingTo(sasuIrNoRoyalty.netImmediateCashAnnual());
    }

    @Test
    void coversRemainingSimulatorAndOptimizationBranches() {
        // Auto-optimize safe protection fallback when revenue is 0 (no candidate reaches 4 quarters)
        OptimizeResponse zeroSafe = engine.autoOptimize(baseInput(LegalStatus.SASU_IS, 0, 0), OptimizationObjective.MAX_NET_SAFE_PROTECTION);
        assertThat(zeroSafe.optimized().totalNetWealthAnnual()).isEqualByComparingTo("0.00");

        // Auto-optimize under ARE on EURL_IS & SASU_IS already at 0 salary
        assertThat(engine.autoOptimize(baseInput(LegalStatus.EURL_IS, 600, 200), OptimizationObjective.MAX_NET_UNDER_ARE).optimized()).isNotNull();
        RemunerationInput zeroSal = new RemunerationInput(BigDecimal.ZERO, true, true, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, null, BigDecimal.ZERO, new BigDecimal("0.08"),
            true, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        assertThat(engine.autoOptimize(new SimulationInput(2026, BigDecimal.valueOf(600), 200, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false, new BigDecimal("-1"), false, true, null, false, null, BigDecimal.ZERO),
            ExpensesInput.DEFAULT, zeroSal, OptimizationsInput.DEFAULT, null, null), OptimizationObjective.MAX_NET_UNDER_ARE).optimalSalaryShare())
            .isEqualByComparingTo("0.00");

        // Micro BNC with VL + negative customPfuRate fallback + zero-friction holding + compareAreArce null status & MAINTIEN winner
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(300), 150, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BNC, new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false, BigDecimal.ZERO, false, true, null, false, null, BigDecimal.ZERO),
            ExpensesInput.DEFAULT, zeroSal, OptimizationsInput.DEFAULT, null, null)).incomeTax()).isPositive();
        assertThat(engine.evaluateHolding(new SimulationInput(2026, BigDecimal.valueOf(600), 200, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false, BigDecimal.ZERO, false, false, null, false, null, BigDecimal.ZERO),
            ExpensesInput.DEFAULT, zeroSal, OptimizationsInput.DEFAULT, null, null)).breakEvenSurplus()).isEqualByComparingTo("0.00");
        AreArceComparison nullStatusAre = engine.compareAreArce(new SimulationInput(2026, BigDecimal.valueOf(100), 50, BigDecimal.ZERO, true,
            null, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, zeroSal, OptimizationsInput.DEFAULT, null, null), 18);
        assertThat(nullStatusAre.recommended()).isEqualTo("MAINTIEN_ARE");

        // Portage default fee rate & zero monthly cap; SASU partial salary below 20% PASS triggering PUMa with non-zero salary;
        // Grand déplacement province + month 1 & month 25 + transitPass + FMD + rachatTrimestres null cost + Micro IK ineligible
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(500), 200, BigDecimal.ZERO, true,
            LegalStatus.PORTAGE, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, zeroSal, OptimizationsInput.DEFAULT, null, null)).annualRevenueHt()).isPositive();
        RemunerationInput smallSal = new RemunerationInput(new BigDecimal("0.05"), true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            true, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, smallSal, OptimizationsInput.DEFAULT, null, null)).pumaTax()).isPositive();

        ExpensesInput gdProvinceM25 = new ExpensesInput(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 5000, 5, false, BigDecimal.ZERO, null,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 20, false, 25, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR, BigDecimal.ZERO, 0, true);
        OptimizationsInput transitAndVplr = new OptimizationsInput(false, null, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, new BigDecimal("800"), new BigDecimal("1000"), 2, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 2, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, false, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(600), 200, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, gdProvinceM25, RemunerationInput.DEFAULT, transitAndVplr, null, null))
            .taxFreePerksAnnual()).isPositive();
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(300), 150, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BNC, HouseholdInput.DEFAULT, gdProvinceM25, RemunerationInput.DEFAULT, transitAndVplr, null, null))
            .optimizationDeltas()).anyMatch(d -> "IK".equals(d.code()) && !d.eligible());
        assertThat(SimulatorOptimizations.Bundle.EMPTY.deductibleCompanyExpenses()).isEqualByComparingTo("0");
    }

    @Test
    void phase1FixesPersonalOutlaysNoDoubleCountAndDonsColuche() {
        SimulationResult base = engine.simulate(baseInput(LegalStatus.SASU_IS, 700, 210));

        // 1. Personal PER 4,000 EUR: cash drops by (4000 - IR saved), savings rises by 4000, wealth rises ONLY by IR saved (< 4000)
        OptimizationsInput withPer = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("4000"), 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, new BigDecimal("10000"), BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        SimulationResult perRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, withPer, null, null));
        BigDecimal irSavedPer = base.incomeTax().subtract(perRes.incomeTax());
        assertThat(irSavedPer).isPositive();
        assertThat(perRes.totalNetWealthAnnual().subtract(base.totalNetWealthAnnual())).isEqualByComparingTo(irSavedPer);
        assertThat(perRes.netImmediateCashAnnual()).isLessThan(base.netImmediateCashAnnual());

        // 2. Girardin 3,000 EUR (115% -> 3,450 EUR IR reduction < baseline IR): net wealth increases ONLY by +450 EUR (not +3,450!)
        OptimizationsInput withGirardin = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("3000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        SimulationResult girRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, withGirardin, null, null));
        assertThat(girRes.totalNetWealthAnnual().subtract(base.totalNetWealthAnnual())).isEqualByComparingTo("450.00");

        // 3. Dons Coluche 1,500 EUR -> 75% on 1,000 (750) + 66% on 500 (330) = 1,080 IR reduction -> net cost -420 EUR
        OptimizationsInput withDons = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("1500"), true, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        SimulationResult donsRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, withDons, null, null));
        assertThat(base.incomeTax().subtract(donsRes.incomeTax())).isEqualByComparingTo("1080.00");
        assertThat(base.totalNetWealthAnnual().subtract(donsRes.totalNetWealthAnnual())).isEqualByComparingTo("420.00");
    }

    @Test
    void phase1FixesAcreDegressivityMicroVflCeilingEiIsShieldStatusOverheadAndDualPer() {
        // 1. ACRE 2026 cliff: gross salary >= 100% PASS (48,060 EUR) gets 0 EUR ACRE + ACRE_PASS_CLIFF alert,
        //    while salary <= 75% PASS gets full 25% on eligible lines, and 75%..100% PASS gets partial reduction
        RemunerationInput acreFull = new RemunerationInput(new BigDecimal("0.40"), true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            true, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        RemunerationInput noAcre = new RemunerationInput(new BigDecimal("0.40"), true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        // High salary (> 100% PASS): CA 250k * 0.40 = 100k budget -> gross > 60k > 48,060 -> 0 ACRE
        SimulationResult highAcre = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(1200), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, acreFull, OptimizationsInput.DEFAULT, null, null));
        SimulationResult highNoAcre = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(1200), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, noAcre, OptimizationsInput.DEFAULT, null, null));
        assertThat(highAcre.socialContributions()).isEqualByComparingTo(highNoAcre.socialContributions());
        assertThat(highAcre.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("ACRE_PASS_CLIFF");

        // Mid salary in 75%..100% PASS band (~42k gross): partial ACRE savings
        SimulationResult midAcre = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(760), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, acreFull, OptimizationsInput.DEFAULT, null, null));
        SimulationResult midNoAcre = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(760), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, noAcre, OptimizationsInput.DEFAULT, null, null));
        assertThat(midAcre.socialContributions()).isLessThan(midNoAcre.socialContributions());

        // 2. Micro VFL RFR N-2 ceiling (29,315 EUR single): exceeded triggers RISK alert and progressive IR fallback
        HouseholdInput vflBlocked = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false, null, false, true,
            new BigDecimal("35000"), false, null, BigDecimal.ZERO);
        SimulationResult vflRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(300), 200, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BNC, vflBlocked, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null));
        assertThat(vflRes.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("MICRO_VFL_RFR_EXCEEDED");
        assertThat(vflRes.incomeTax()).isGreaterThan(new BigDecimal("1320")); // > 2.2% of 60k

        // 3. EI_IS 10% dividend shield depends on net accounting profit, NOT shareCapital
        RemunerationInput smallCap = new RemunerationInput(new BigDecimal("0.40"), true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        RemunerationInput hugeCap = new RemunerationInput(new BigDecimal("0.40"), true, false, new BigDecimal("500000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        SimulationResult eiLowCap = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.EI_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, smallCap, OptimizationsInput.DEFAULT, null, null));
        SimulationResult eiHugeCap = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.EI_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, hugeCap, OptimizationsInput.DEFAULT, null, null));
        assertThat(eiLowCap.socialContributions()).isEqualByComparingTo(eiHugeCap.socialContributions());

        // 4. Status-aware expenses: Micro excludes accountant (2400), Portage excludes accountant+cfe (3000)
        SimulationResult microDefault = engine.simulate(baseInput(LegalStatus.MICRO_BNC, 300, 200));
        assertThat(microDefault.operatingExpenses()).isEqualByComparingTo("5400.00"); // 7800 - 2400 accountant
        SimulationResult portageZeroOp = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(600), 200, BigDecimal.ZERO, true,
            LegalStatus.PORTAGE, HouseholdInput.DEFAULT, ExpensesInput.ZERO_ALL, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null));
        assertThat(portageZeroOp.formulaTrail()).anyMatch(f -> f.label().contains("Frais professionnels portage"));

        // 5. Dual PER: TNS Madelin works on EURL_IS and warns on SASU_IS; Home rent uses Micro-foncier + 18.6% PS
        OptimizationsInput madelinOpt = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, new BigDecimal("30000"), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("10000"), BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        ExpensesInput highHomeRent = new ExpensesInput(
            new BigDecimal("2400"), new BigDecimal("1200"), new BigDecimal("600"), new BigDecimal("2400"),
            BigDecimal.ZERO, new BigDecimal("1200"), BigDecimal.ZERO, BigDecimal.ZERO,
            0, 5, false, BigDecimal.ZERO, null, BigDecimal.ZERO, new BigDecimal("1500"), BigDecimal.ZERO,
            0, true, 1, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR, BigDecimal.ZERO, 0, true);
        SimulationResult eurlMadelin = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.EURL_IS, HouseholdInput.DEFAULT, highHomeRent, RemunerationInput.DEFAULT, madelinOpt, null, null));
        assertThat(eurlMadelin.retirementAndSavingsAnnual()).isEqualByComparingTo("10000.00");
        assertThat(eurlMadelin.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("MECENAT_CAP_APPLIED", "HOME_RENT_MICRO_FONCIER_CAP");
        assertThat(eurlMadelin.flatTaxAndPs()).isPositive(); // includes 18.6% PS on 70% of 18k rent

        SimulationResult sasuMadelin = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, madelinOpt, null, null));
        assertThat(sasuMadelin.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("PER_MADELIN_TNS_ONLY");

        // 6. Unified Cumul IR: CUMUL_MICRO_SASU incomeTax is strictly higher than summing two independent legs starting at 0%
        SimulationResult cumul = engine.simulate(baseInput(LegalStatus.CUMUL_MICRO_SASU, 700, 210));
        SimulationResult standaloneMicro = engine.simulate(new SimulationInput(2026, BigDecimal.ZERO, 0, new BigDecimal("83600"),
            true, LegalStatus.MICRO_BNC, HouseholdInput.DEFAULT, ExpensesInput.ZERO_ALL, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, null, null));
        SimulationResult standaloneSasu = engine.simulate(new SimulationInput(2026, BigDecimal.ZERO, 0, new BigDecimal("63400"),
            true, LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, null, null));
        assertThat(cumul.incomeTax()).isGreaterThan(standaloneMicro.incomeTax().add(standaloneSasu.incomeTax()));
    }

    @Test
    void phase2PersonalPasModesRegularizationAndDetailedExpensesSimulator() {
        // 1. Direct custom PAS mode (15% flat on salary net)
        HouseholdInput directPas = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO,
            false, null, false, false, null, true, new BigDecimal("15.0"), BigDecimal.ZERO);
        SimulationResult pasRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, directPas, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null));
        assertThat(pasRes.pasSummary().customPasMode()).isTrue();
        assertThat(pasRes.pasSummary().appliedPasRatePercent()).isEqualByComparingTo("15.0");
        assertThat(pasRes.pasSummary().estimatedPasRegularization()).isEqualByComparingTo("0.00");
        assertThat(pasRes.incomeTax()).isEqualByComparingTo(
            pasRes.salaryNetBeforeIr().multiply(new BigDecimal("0.15")).setScale(2, java.math.RoundingMode.HALF_UP));

        // 2. Exact household barème with under-withheld PAS (2%) -> WARNING alert + positive Sept. N+1 balance
        HouseholdInput underPas = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO,
            false, null, false, false, null, false, new BigDecimal("2.0"), BigDecimal.ZERO);
        SimulationResult underRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, underPas, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null));
        assertThat(underRes.pasSummary().customPasMode()).isFalse();
        assertThat(underRes.pasSummary().estimatedPasRegularization()).isGreaterThan(new BigDecimal("2000"));
        assertThat(underRes.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("PAS_UNDER_WITHHELD");

        // 3. Exact household barème with over-withheld PAS (30%) -> INFO refund alert + negative regularization
        HouseholdInput overPas = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO,
            false, null, false, false, null, false, new BigDecimal("30.0"), BigDecimal.ZERO);
        SimulationResult overRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, overPas, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null));
        assertThat(overRes.pasSummary().estimatedPasRegularization()).isLessThan(new BigDecimal("-1000"));
        assertThat(overRes.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("PAS_OVER_WITHHELD");

        // 4. Detailed Expenses Simulator: solo meals with 16 EUR ticket TTC, client meals, telecom, hardware <500 + 3000/3yr amort,
        //    training, motorcycle IK, VAT recovery vs Micro lost VAT, and exact marginal tax savings via evaluateExpenses()
        ExpensesInput detailed = new ExpensesInput(
            new BigDecimal("2400"), new BigDecimal("1200"), new BigDecimal("600"), new BigDecimal("1800"),
            new BigDecimal("3600"), new BigDecimal("600"), BigDecimal.ZERO, BigDecimal.ZERO,
            4000, 5, false, BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("900"),
            0, true, 1, 100, false,
            new BigDecimal("1500"), new BigDecimal("16.00"), new BigDecimal("960"),
            new BigDecimal("400"), new BigDecimal("3000"), 3, new BigDecimal("2000"), VehicleType.MOTORCYCLE, BigDecimal.ZERO, 0, true);

        ExpensesBreakdown sasuExp = engine.evaluateExpenses(new SimulationInput(2026, BigDecimal.valueOf(700), 210,
            BigDecimal.ZERO, true, LegalStatus.SASU_IS, HouseholdInput.DEFAULT, detailed,
            RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null));
        assertThat(sasuExp.hardwareAnnualAmortization()).isEqualByComparingTo("1000.00");
        // Solo meals: (16.00 - 5.45) * 100 = 1055.00
        assertThat(sasuExp.soloMealsDeductible()).isEqualByComparingTo("1055.00");
        assertThat(sasuExp.ikAmount()).isPositive();
        assertThat(sasuExp.homeOfficeReimbursed()).isEqualByComparingTo("900.00");
        assertThat(sasuExp.recoverableVatAnnual()).isPositive();
        assertThat(sasuExp.lostVatInMicroAnnual()).isEqualByComparingTo("0.00");
        assertThat(sasuExp.estimatedTaxSavingsAnnual()).isPositive();
        assertThat(sasuExp.taxFundedPercent()).isPositive();
        assertThat(sasuExp.realNetPersonalCostAnnual()).isLessThan(sasuExp.totalOperatingHt());

        // Same expenses in Micro without VAT option -> 0 recoverable VAT, positive lostVatInMicroAnnual, 0 tax savings
        ExpensesBreakdown microExp = engine.evaluateExpenses(new SimulationInput(2026, BigDecimal.valueOf(300), 200,
            BigDecimal.ZERO, false, LegalStatus.MICRO_BNC, HouseholdInput.DEFAULT, detailed,
            RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null));
        assertThat(microExp.recoverableVatAnnual()).isEqualByComparingTo("0.00");
        assertThat(microExp.lostVatInMicroAnnual()).isPositive();
        assertThat(microExp.estimatedTaxSavingsAnnual()).isEqualByComparingTo("0.00");
    }

    @Test
    void phase3NewStatusesTaxZonesCfeExemptionAndMultiYearSasuIrLimit() {
        // 1. SELARL_IS (TNS + 10% dividend rule) and SELAS_IS (Assimilé-salarié + 10% dividend TNS trap!)
        SimulationResult selarl = engine.simulate(baseInput(LegalStatus.SELARL_IS, 700, 210));
        assertThat(selarl.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("SELARL_LIBERAL_REGULATED");
        SimulationResult selas = engine.simulate(baseInput(LegalStatus.SELAS_IS, 700, 210));
        SimulationResult sasu = engine.simulate(baseInput(LegalStatus.SASU_IS, 700, 210));
        assertThat(selas.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("SELAS_DIVIDEND_TNS");
        assertThat(selas.socialContributions()).isGreaterThan(sasu.socialContributions());

        // 2. CUMUL_CDI_MICRO and CUMUL_CDI_SASU (0 EUR SASU salary has 0 EUR PUMa thanks to CDI >= 20% PASS!)
        HouseholdInput withCdi = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO,
            false, null, false, false, null, false, null, new BigDecimal("60000"));
        RemunerationInput zeroSalary = new RemunerationInput(BigDecimal.ZERO, true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        SimulationResult cdiSasu = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(600), 60, BigDecimal.ZERO, true,
            LegalStatus.CUMUL_CDI_SASU, withCdi, ExpensesInput.DEFAULT, zeroSalary, OptimizationsInput.DEFAULT, null, null));
        assertThat(cdiSasu.pumaTax()).isEqualByComparingTo("0.00");
        assertThat(cdiSasu.socialProtection().unemploymentCovered()).isTrue();
        assertThat(cdiSasu.socialProtection().retirementQuarters()).isEqualTo(4);
        assertThat(cdiSasu.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("CDI_LOYALTY_CLAUSE");

        SimulationResult cdiMicro = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(500), 60, BigDecimal.ZERO, true,
            LegalStatus.CUMUL_CDI_MICRO, withCdi, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null));
        SimulationResult soloMicro = engine.simulate(baseInput(LegalStatus.MICRO_BNC, 500, 60));
        assertThat(cdiMicro.incomeTax()).isGreaterThan(soloMicro.incomeTax()); // stacked on 30% CDI bracket!
        assertThat(cdiMicro.socialProtection().unemploymentCovered()).isTrue();

        // 3. ZFRR 100% IS exemption Y1-5, degressive Y6 (75%), Y7 (50%), Y8 (25%), 0% Y9 + Micro exclusion warning
        SimulationResult zfrrY1 = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, 1, TaxZoneRegime.ZFRR));
        SimulationResult zfrrY6 = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, 6, TaxZoneRegime.ZFRR));
        SimulationResult zfrrY7 = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, 7, TaxZoneRegime.ZFRR));
        SimulationResult zfrrY8 = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, 8, TaxZoneRegime.ZFRR));
        SimulationResult zfrrY9 = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, 9, TaxZoneRegime.ZFRR));
        assertThat(zfrrY1.corporateTax()).isEqualByComparingTo("0.00");
        assertThat(zfrrY6.corporateTax()).isLessThan(zfrrY7.corporateTax());
        assertThat(zfrrY7.corporateTax()).isLessThan(zfrrY8.corporateTax());
        assertThat(zfrrY8.corporateTax()).isLessThan(zfrrY9.corporateTax());
        // Year 1 CFE exemption: 7800 - 600 = 7200 EUR operating expenses
        assertThat(zfrrY1.operatingExpenses()).isEqualByComparingTo("7200.00");

        SimulationResult zfrrMicro = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(300), 200, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BNC, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, 2, TaxZoneRegime.ZFRR));
        assertThat(zfrrMicro.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("TAX_ZONE_REQUIRES_REAL_REGIME");
        assertThat(zfrrMicro.operatingExpenses()).isEqualByComparingTo("5100.00"); // 5400 - 300 (50% CFE Y2)

        // 4. ZFU_TE & JEI
        SimulationResult zfuY1 = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, 3, TaxZoneRegime.ZFU_TE));
        assertThat(zfuY1.corporateTax()).isLessThan(sasu.corporateTax());
        assertThat(zfuY1.operatingExpenses()).isEqualByComparingTo("7200.00"); // CFE exempt in zone Y1-5

        SimulationResult jei = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, 3, TaxZoneRegime.JEI));
        assertThat(jei.socialContributions()).isLessThan(sasu.socialContributions());
        assertThat(jei.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("JEI_CONDITIONS");

        // 5. Multi-year SASU_IR > 5 years triggers SASU_IR_5YR_LIMIT alert
        MultiYearProjection sasuIr6 = engine.projectMultiYear(baseInput(LegalStatus.SASU_IR, 600, 200), List.of(
            new MultiYearStep(0, LegalStatus.SASU_IR, null, null, null, null),
            new MultiYearStep(1, LegalStatus.SASU_IR, null, null, null, null),
            new MultiYearStep(2, LegalStatus.SASU_IR, null, null, null, null),
            new MultiYearStep(3, LegalStatus.SASU_IR, null, null, null, null),
            new MultiYearStep(4, LegalStatus.SASU_IR, null, null, null, null),
            new MultiYearStep(5, LegalStatus.SASU_IR, null, null, null, null)));
        assertThat(sasuIr6.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("SASU_IR_5YR_LIMIT");
    }

    @Test
    void phase4CompanyVehicleEvAenScpiUsufruitTreasuryYieldHoldingOpCoAndTrueMarginalLevers() {
        // 1. Company Vehicle EV (0g CO2, eco-score -> 70% AEN abatement, 0 TVS) vs Thermal (145g CO2 -> AND + TVS + full AEN)
        ExpensesInput evCar = new ExpensesInput(
            new BigDecimal("2400"), new BigDecimal("1200"), new BigDecimal("600"), new BigDecimal("2400"),
            BigDecimal.ZERO, new BigDecimal("1200"), BigDecimal.ZERO, BigDecimal.ZERO,
            8000, 5, true, new BigDecimal("7200"), null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            0, true, 1, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR,
            new BigDecimal("42000"), 0, true);
        ExpensesInput thermalCar = new ExpensesInput(
            new BigDecimal("2400"), new BigDecimal("1200"), new BigDecimal("600"), new BigDecimal("2400"),
            BigDecimal.ZERO, new BigDecimal("1200"), BigDecimal.ZERO, BigDecimal.ZERO,
            8000, 5, false, new BigDecimal("7200"), null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            0, true, 1, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR,
            new BigDecimal("42000"), 145, false);

        VehicleComparison evCmp = engine.compareVehicleOptions(new SimulationInput(2026, BigDecimal.valueOf(700), 210,
            BigDecimal.ZERO, true, LegalStatus.SASU_IS, HouseholdInput.DEFAULT, evCar, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, null, null));
        VehicleComparison thCmp = engine.compareVehicleOptions(new SimulationInput(2026, BigDecimal.valueOf(700), 210,
            BigDecimal.ZERO, true, LegalStatus.SASU_IS, HouseholdInput.DEFAULT, thermalCar, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, null, null));
        assertThat(evCmp.companyVehicleTvs()).isEqualByComparingTo("0.00");
        assertThat(evCmp.companyVehicleTaxableAen()).isLessThan(thCmp.companyVehicleTaxableAen());
        assertThat(thCmp.companyVehicleTvs()).isPositive();
        assertThat(evCmp.recommended()).isIn("IK", "COMPANY_VEHICLE");
        assertThat(evCmp.trail()).isNotEmpty();

        // 2. SCPI Temporary Usufruit + Corporate Treasury Yield + EURL_IS OpCo in Holding
        OptimizationsInput scpiAndTreasury = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, true, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, new BigDecimal("50000"), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false,
            10, new BigDecimal("6.0"), new BigDecimal("3.5"), LegalStatus.EURL_IS, BigDecimal.ZERO);
        SimulationResult holdingWithScpi = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(800), 210,
            BigDecimal.ZERO, true, LegalStatus.HOLDING_SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT,
            RemunerationInput.DEFAULT, scpiAndTreasury, null, null));
        SimulationResult holdingBase = engine.simulate(baseInput(LegalStatus.HOLDING_SASU_IS, 800, 210));
        assertThat(holdingWithScpi.retainedCompanyCashAnnual()).isGreaterThan(holdingBase.retainedCompanyCashAnnual());
        assertThat(holdingWithScpi.formulaTrail()).anyMatch(f -> f.label().contains("Usufruit temporaire SCPI"));
        assertThat(holdingWithScpi.formulaTrail()).anyMatch(f -> f.label().contains("Placement trésorerie"));

        HoldingProjection eurlHolding = engine.evaluateHolding(new SimulationInput(2026, BigDecimal.valueOf(800), 210,
            BigDecimal.ZERO, true, LegalStatus.HOLDING_EURL_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT,
            RemunerationInput.DEFAULT, scpiAndTreasury, null, null));
        assertThat(eurlHolding.netCashInHolding()).isPositive();

        // 3. True Marginal Lever Analysis & Ranked Recommendations
        LeversAnalysis baselineLevers = engine.analyzeLevers(baseInput(LegalStatus.SASU_IS, 700, 210));
        assertThat(baselineLevers.activeLeverDeltas()).isEmpty();
        assertThat(baselineLevers.recommendedLevers()).isNotEmpty();
        assertThat(baselineLevers.recommendedLevers().getFirst().estimatedNetGainAnnual()).isPositive();
        assertThat(baselineLevers.recommendedLevers()).extracting(SimulatorDtos.RecommendedLever::code)
            .contains("CESU", "IK", "PER_INDIVIDUEL");

        // When CESU + PER + IK are active on EURL_IS, analyzeLevers returns exact positive active deltas & recommends PER_MADELIN
        OptimizationsInput activeOpt = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            new BigDecimal("2591"), new BigDecimal("1867"), new BigDecimal("600"), BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("4806"), 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("5000"), BigDecimal.ZERO, BigDecimal.ZERO, false,
            10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        LeversAnalysis activeLevers = engine.analyzeLevers(new SimulationInput(2026, BigDecimal.valueOf(700), 210,
            BigDecimal.ZERO, true, LegalStatus.EURL_IS, HouseholdInput.DEFAULT, evCar, RemunerationInput.DEFAULT,
            activeOpt, null, null));
        assertThat(activeLevers.activeLeverDeltas()).extracting(SimulatorDtos.OptimizationDelta::code)
            .contains("CESU", "ANCV", "PER_INDIVIDUEL", "PER_MADELIN", "IK")
            .doesNotContain("FMD");
    }

    @Test
    void phase5BreakpointAutoOptimizeSweepCurveAndCrossoverAnalysis() {
        SimulationInput sasu = baseInput(LegalStatus.SASU_IS, 700, 210);

        // 1. Breakpoint-aware autoOptimize finds exact PUMa-exempt + 4-quarters sweet spot (not coarse 5% jump)
        OptimizeResponse safeOpt = engine.autoOptimize(sasu, OptimizationObjective.MAX_NET_SAFE_PROTECTION);
        assertThat(safeOpt.optimized().socialProtection().retirementQuarters()).isEqualTo(4);
        assertThat(safeOpt.optimized().socialProtection().pumaTriggered()).isFalse();
        assertThat(safeOpt.optimized().netImmediateCashAnnual()).isGreaterThan(BigDecimal.ZERO);

        // 2. Salary/dividend sweep returns 21+ points with statutory markers
        SweepResponse sweep = engine.sweepSalaryDividend(sasu);
        assertThat(sweep.status()).isEqualTo(LegalStatus.SASU_IS);
        assertThat(sweep.points().size()).isGreaterThanOrEqualTo(21);
        assertThat(sweep.markers()).extracting(SimulatorDtos.SweepMarker::code)
            .contains("FOUR_QUARTERS", "PUMA_FLOOR", "OPTIMAL_WEALTH", "OPTIMAL_SAFE");

        // 3. Revenue crossover sweeps 12 revenue levels across default 5 statuses and identifies winners
        CrossoverResponse crossover = engine.computeCrossover(sasu, null);
        assertThat(crossover.revenuePointsHt()).hasSize(12);
        assertThat(crossover.series()).hasSize(5);
        assertThat(crossover.bestStatusByRevenue()).hasSize(12);

        CrossoverResponse customCross = engine.computeCrossover(sasu, List.of(LegalStatus.SASU_IS, LegalStatus.EURL_IS));
        assertThat(customCross.series()).hasSize(2);
    }

    @Test
    void phase9BranchCoverageHardeningForSimulatorV2() {
        // 1. All CO2 / AND / TVS bands + explicit AND cap + purchasePrice <= cap
        for (int co2 : new int[] {15, 35, 120, 155, 185}) {
            ExpensesInput car = new ExpensesInput(
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, 15000, 7, false, new BigDecimal("8400"),
                co2 == 35 ? new BigDecimal("25000") : null, new BigDecimal("1800"), BigDecimal.ZERO, new BigDecimal("1200"),
                0, true, 1, 0, true, BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, null, BigDecimal.ZERO, null,
                co2 == 15 ? new BigDecimal("25000") : new BigDecimal("45000"), co2, false);
            SimulationResult res = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO,
                true, LegalStatus.SASU_IS, HouseholdInput.DEFAULT, car, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE));
            assertThat(res.totalNetWealthAnnual()).isPositive();
            if (co2 == 185) {
                VehicleComparison vc = engine.compareVehicleOptions(new SimulationInput(2026, BigDecimal.valueOf(700), 210,
                    BigDecimal.ZERO, true, LegalStatus.SASU_IS, HouseholdInput.DEFAULT, car, RemunerationInput.DEFAULT,
                    OptimizationsInput.DEFAULT, null, null));
                assertThat(vc.companyVehicleTvs()).isEqualByComparingTo("2800.00");
            }
        }

        // 2. ZFU_TE degressivity Y6/Y7/Y8/Y9 + JEI year 9 expired + EI_IR/SASU_IR ZFRR
        for (int yr : new int[] {6, 7, 8, 9}) {
            SimulationResult zfu = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO,
                true, LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
                OptimizationsInput.DEFAULT, yr, TaxZoneRegime.ZFU_TE));
            assertThat(zfu.corporateTax()).isNotNegative();
        }
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.EI_IR, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, 3, TaxZoneRegime.ZFRR)).totalNetWealthAnnual()).isPositive();
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IR, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            OptimizationsInput.DEFAULT, 3, TaxZoneRegime.ZFRR)).incomeTax()).isEqualByComparingTo("0.00");

        // 3. PER cap alerts (personal + Madelin), non-Coluche 66% dons, SCPI durations 5y & 15y with null yield
        OptimizationsInput capsAndScpi = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("90000"), 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, new BigDecimal("40000"), BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("120000"), BigDecimal.ZERO, new BigDecimal("1000"), false,
            5, null, new BigDecimal("3.0"), LegalStatus.SASU_IS, BigDecimal.ZERO);
        SimulationResult eurlCaps = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO,
            true, LegalStatus.EURL_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            capsAndScpi, 3, TaxZoneRegime.NONE));
        assertThat(eurlCaps.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("PER_CAP_APPLIED", "PER_MADELIN_CAP_APPLIED");

        OptimizationsInput scpi15 = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, false, new BigDecimal("2500"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, new BigDecimal("40000"), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false,
            15, new BigDecimal("5.0"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT,
            scpi15, 3, TaxZoneRegime.NONE)).formulaTrail()).anyMatch(f -> f.label().contains("Usufruit temporaire SCPI"));

        // 4. Analytics edge cases: Micro levers, EURL recommending PER_MADELIN, zero-revenue sweep & levers, empty crossover list
        LeversAnalysis microLevers = engine.analyzeLevers(baseInput(LegalStatus.MICRO_BNC, 300, 200));
        assertThat(microLevers.recommendedLevers()).extracting(SimulatorDtos.RecommendedLever::code)
            .contains("PER_INDIVIDUEL").doesNotContain("IK", "CESU");
        LeversAnalysis eurlLevers = engine.analyzeLevers(baseInput(LegalStatus.EURL_IS, 700, 210));
        assertThat(eurlLevers.recommendedLevers()).extracting(SimulatorDtos.RecommendedLever::code).contains("PER_MADELIN");
        assertThat(engine.analyzeLevers(baseInput(LegalStatus.SASU_IS, 0, 0)).recommendedLevers()).isEmpty();
        assertThat(engine.sweepSalaryDividend(baseInput(null, 0, 0)).points()).isNotEmpty();
        assertThat(engine.computeCrossover(baseInput(LegalStatus.SASU_IS, 700, 210), List.of()).series()).hasSize(5);

        // 5. Vehicle comparator defaults with null/zero vehicle fields + CUMUL_CDI with default 0 cdiGross + Micro VFL custom PAS
        ExpensesInput nullVeh = new ExpensesInput(
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        assertThat(engine.compareVehicleOptions(new SimulationInput(2026, BigDecimal.valueOf(600), 200, BigDecimal.ZERO, true,
            null, HouseholdInput.DEFAULT, nullVeh, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null))
            .ikAnnualAmount()).isPositive();
        assertThat(engine.simulate(baseInput(LegalStatus.CUMUL_CDI_MICRO, 300, 100)).socialProtection().unemploymentCovered()).isTrue();
        assertThat(engine.simulate(baseInput(LegalStatus.CUMUL_CDI_SASU, 300, 100)).socialProtection().unemploymentCovered()).isTrue();
        assertThat(engine.evaluateExpenses(baseInput(LegalStatus.SASU_IS, 0, 0)).taxFundedPercent()).isEqualByComparingTo("0.0");
    }

    @Test
    void coversMultiYearDefaultsSasuIrLimitMicroVflCeilingsPasModulationAndHoldingIntegration() {
        // 1. projectMultiYear default steps + treasury yield + 6-year SASU_IR limit alert
        OptimizationsInput withYield = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, new BigDecimal("4500"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, true, true, new BigDecimal("3000"),
            BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false,
            10, new BigDecimal("5.5"), new BigDecimal("4.0"), LegalStatus.SASU_IS, BigDecimal.ZERO);
        SimulationInput yieldInput = new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.HOLDING_SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, withYield, 1, TaxZoneRegime.NONE);
        MultiYearProjection defaultProj = engine.projectMultiYear(yieldInput, null);
        assertThat(defaultProj.years()).hasSize(5);
        assertThat(defaultProj.cumulativeRetained()).isPositive();

        List<MultiYearStep> sixSasuIr = java.util.stream.IntStream.range(0, 6)
            .mapToObj(i -> new MultiYearStep(i, i == 0 ? null : LegalStatus.SASU_IR, null, null, i == 0, AreMode.NONE))
            .toList();
        SimulationInput sasuIrBase = new SimulationInput(2026, BigDecimal.valueOf(650), 200, BigDecimal.ZERO, true,
            LegalStatus.SASU_IR, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null);
        MultiYearProjection limitProj = engine.projectMultiYear(sasuIrBase, sixSasuIr);
        assertThat(limitProj.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("SASU_IR_5YR_LIMIT");

        // 2. Micro BIC with VFL allowed vs VFL RFR exceeded + tax zone warning + ACRE override + ceiling/VAT breach
        HouseholdInput vflOk = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, true, BigDecimal.valueOf(15000), false, null, BigDecimal.ZERO);
        HouseholdInput vflExceeded = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, true, BigDecimal.valueOf(90000), false, null, BigDecimal.ZERO);
        RemunerationInput acreOverride = new RemunerationInput(new BigDecimal("50"), true, null, BigDecimal.valueOf(1000),
            BigDecimal.ZERO, new BigDecimal("5.0"), new BigDecimal("1.0"), new BigDecimal("7.0"), BigDecimal.ZERO, BigDecimal.ZERO,
            true, new BigDecimal("25.0"), BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        SimulationResult microVfl = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(500), 200, BigDecimal.ZERO, false,
            LegalStatus.MICRO_BIC_SERVICES, vflOk, ExpensesInput.DEFAULT, acreOverride, OptimizationsInput.DEFAULT, 1, TaxZoneRegime.ZFRR));
        assertThat(microVfl.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("ACRE_2026_RULE", "MICRO_CEILING_BREACH", "VAT_THRESHOLD_BREACH", "TAX_ZONE_REQUIRES_REAL_REGIME");
        SimulationResult microVflBlocked = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(300), 150, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BNC_CIPAV, vflExceeded, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 1, TaxZoneRegime.NONE));
        assertThat(microVflBlocked.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("MICRO_VFL_RFR_EXCEEDED");

        // 3. PAS modulation alerts: under-withheld (0% PAS) vs over-withheld (40% PAS) vs direct custom PAS rate
        HouseholdInput pasLow = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, false, null, false, BigDecimal.ZERO, BigDecimal.ZERO);
        HouseholdInput pasHigh = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, false, null, false, new BigDecimal("40"), BigDecimal.ZERO);
        HouseholdInput pasDirect = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, false, null, true, new BigDecimal("14"), BigDecimal.ZERO);
        SimulationResult lowRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(800), 210, BigDecimal.ZERO, true,
            LegalStatus.EI_IR, pasLow, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE));
        assertThat(lowRes.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("PAS_UNDER_WITHHELD");
        SimulationResult highRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(500), 200, BigDecimal.ZERO, true,
            LegalStatus.EI_IR, pasHigh, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE));
        assertThat(highRes.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("PAS_OVER_WITHHELD");
        SimulationResult directRes = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(500), 200, BigDecimal.ZERO, true,
            LegalStatus.EI_IR, pasDirect, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE));
        assertThat(directRes.pasSummary().customPasMode()).isTrue();
    }

    @Test
    void coversJeiSelasHoldingEurlPortageShareCumulVflZfrrYearsAndOptAlerts() {
        // 1. JEI on SASU_IS (active Y3 vs expired Y9) & CFE Y1/Y2/ZFRR Y5-Y9 + forceStatusOverhead
        SimulationResult jeiY3 = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, false,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.JEI));
        assertThat(jeiY3.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("JEI_CONDITIONS");
        assertThat(jeiY3.expensesBreakdown().lostVatInMicroAnnual()).isPositive();
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 9, TaxZoneRegime.JEI))
            .alerts()).extracting(SimulatorDtos.ComplianceAlert::code).doesNotContain("JEI_CONDITIONS");
        for (int yr : new int[] {1, 2, 5, 6, 7, 8, 9}) {
            assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(650), 200, BigDecimal.ZERO, true,
                LegalStatus.EURL_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, yr, TaxZoneRegime.ZFRR))
                .totalNetWealthAnnual()).isPositive();
        }

        // 2. SELAS_IS high capital (no dividend TNS) vs low capital (SELAS_DIVIDEND_TNS), EI_IS & SELARL_IS, HOLDING_EURL_IS
        RemunerationInput highCap = new RemunerationInput(new BigDecimal("0.40"), true, false, new BigDecimal("1000000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.10"),
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SELAS_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, highCap, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .alerts()).extracting(SimulatorDtos.ComplianceAlert::code).doesNotContain("SELAS_DIVIDEND_TNS");
        assertThat(engine.simulate(baseInput(LegalStatus.SELAS_IS, 700, 210))
            .alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("SELAS_DIVIDEND_TNS");
        assertThat(engine.simulate(baseInput(LegalStatus.SELARL_IS, 700, 210))
            .alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("SELARL_LIBERAL_REGULATED");
        assertThat(engine.simulate(baseInput(LegalStatus.EI_IS, 700, 210)).totalNetWealthAnnual()).isPositive();

        // 3. Portage with ZERO_ALL expenses triggers portageExpenseShare fallback; Cumul with Micro VFL enabled
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(600), 200, BigDecimal.ZERO, true,
            LegalStatus.PORTAGE, HouseholdInput.DEFAULT, ExpensesInput.ZERO_ALL, highCap, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .formulaTrail()).anyMatch(f -> f.label().contains("Frais professionnels portage"));
        HouseholdInput vflOk = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, true, BigDecimal.valueOf(10000), false, new BigDecimal("15"), BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.CUMUL_MICRO_SASU, vflOk, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .totalNetWealthAnnual()).isPositive();
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.CUMUL_PORTAGE_MICRO, vflOk, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .totalNetWealthAnnual()).isPositive();

        // 4. Optimization alerts: HOME_RENT_MICRO_FONCIER_CAP, MECENAT_CAP_APPLIED, PER_MADELIN_TNS_ONLY,
        //    evaluateHolding with EURL_IS opCo, analyzeLevers with active companyBike & homeOfficeUtilities
        ExpensesInput richExp = new ExpensesInput(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, 0, 5, false, BigDecimal.ZERO, null, new BigDecimal("1800"),
            new BigDecimal("1500"), new BigDecimal("1200"), 10, true, null, 20, true,
            BigDecimal.ZERO, new BigDecimal("15"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("3000"), null,
            BigDecimal.ZERO, VehicleType.CAR, BigDecimal.ZERO, 0, true);
        OptimizationsInput alertOpt = new OptimizationsInput(true, BigDecimal.ZERO, null, BigDecimal.ZERO, null,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, new BigDecimal("25000"), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, true, false, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, true, new BigDecimal("20000"), BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("5000"), BigDecimal.ZERO, new BigDecimal("500"), true,
            null, BigDecimal.ZERO, BigDecimal.ZERO, LegalStatus.EURL_IS, BigDecimal.ZERO);
        SimulationInput richInput = new SimulationInput(2026, BigDecimal.valueOf(800), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, richExp, RemunerationInput.DEFAULT, alertOpt, 3, TaxZoneRegime.NONE);
        SimulationResult richRes = engine.simulate(richInput);
        assertThat(richRes.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("HOME_RENT_MICRO_FONCIER_CAP", "MECENAT_CAP_APPLIED", "PER_MADELIN_TNS_ONLY");
        assertThat(engine.evaluateHolding(richInput).upstreamDividend()).isPositive();
        LeversAnalysis levers = engine.analyzeLevers(richInput);
        assertThat(levers.activeLeverDeltas()).extracting(SimulatorDtos.OptimizationDelta::code).contains("COMPANY_BIKE");
        assertThat(levers.recommendedLevers()).extracting(SimulatorDtos.RecommendedLever::code).doesNotContain("HOME_OFFICE");

        // 5. Direct custom PAS with zero base & null personalPasRate fallback
        HouseholdInput pasNullRate = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, false, null, true, null, BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.ZERO, 0, BigDecimal.ZERO, true,
            LegalStatus.EI_IR, pasNullRate, ExpensesInput.ZERO_ALL, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .pasSummary().customPasMode()).isFalse();
        HouseholdInput pasZeroBase = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, false, null, true, new BigDecimal("12"), BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.ZERO, 0, BigDecimal.ZERO, true,
            LegalStatus.EI_IR, pasZeroBase, ExpensesInput.ZERO_ALL, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .pasSummary().effectiveIrRatePercent()).isEqualByComparingTo("0");
    }

    @Test
    void coversRemainingSimulatorEngineEdgeBranches() {
        // 1. autoOptimize(MAX_NET_SAFE_PROTECTION) where baseline has >=4 quarters (gross ~8k > 7212) AND pumaTriggered==true (<9612)
        RemunerationInput pumaWith4Q = new RemunerationInput(new BigDecimal("0.08"), true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, new BigDecimal("0.08"),
            false, null, BigDecimal.ZERO, null, AreMode.NONE, false, BigDecimal.ZERO);
        SimulationInput pumaInput = new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, pumaWith4Q, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE);
        assertThat(engine.simulate(pumaInput).socialProtection().retirementQuarters()).isEqualTo(4);
        assertThat(engine.simulate(pumaInput).socialProtection().pumaTriggered()).isTrue();
        OptimizeResponse optSafe = engine.autoOptimize(pumaInput, OptimizationObjective.MAX_NET_SAFE_PROTECTION);
        assertThat(optSafe.optimized().socialProtection().pumaTriggered()).isFalse();

        // 2. compareAreArce with areRemainingDays == null (defaults to 540); projectMultiYear with empty List.of()
        assertThat(engine.compareAreArce(pumaInput, 18).arceGrossCapital()).isPositive();
        assertThat(engine.projectMultiYear(pumaInput, List.of()).years()).hasSize(5);

        // 3. Micro VFL with 0 revenue -> effRate = 0; Micro in ZFRR year 3 (!isMicro(status) false in CFE zone check)
        HouseholdInput vflOk = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, true, BigDecimal.valueOf(10000), false, null, BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.ZERO, 0, BigDecimal.ZERO, true,
            LegalStatus.MICRO_BNC, vflOk, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.ZFRR))
            .pasSummary().effectiveIrRatePercent()).isEqualByComparingTo("0.0");

        // 4. SASU_IS JEI with 0 salary (grossSalary == 0); SELAS_IS with distributeDividends == false (dividendsGross == 0)
        RemunerationInput zeroSalNoDiv = new RemunerationInput(BigDecimal.ZERO, false, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, null,
            false, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, zeroSalNoDiv, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.JEI))
            .alerts()).extracting(SimulatorDtos.ComplianceAlert::code).doesNotContain("JEI_CONDITIONS");
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SELAS_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, zeroSalNoDiv, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .dividendsGross()).isEqualByComparingTo("0.00");

        // 5. SASU_IR with low revenue (puma == 0) AND SASU_IR with profit = 50% PASS + 0.01 (computePuma rounds to 0.00!)
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(100), 100, BigDecimal.ZERO, true,
            LegalStatus.SASU_IR, HouseholdInput.DEFAULT, ExpensesInput.ZERO_ALL, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .socialProtection().pumaTriggered()).isFalse();
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.ZERO, 0, new BigDecimal("24030.01"), true,
            LegalStatus.SASU_IR, HouseholdInput.DEFAULT, ExpensesInput.ZERO_ALL, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .pumaTax()).isEqualByComparingTo("0.00");

        // 6. Portage with ZERO_ALL expenses and null / zero portageExpenseShare
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(600), 200, BigDecimal.ZERO, true,
            LegalStatus.PORTAGE, HouseholdInput.DEFAULT, ExpensesInput.ZERO_ALL, zeroSalNoDiv, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .formulaTrail()).noneMatch(f -> f.label().contains("Frais professionnels portage"));
        RemunerationInput zeroShare = new RemunerationInput(new BigDecimal("0.40"), true, false, new BigDecimal("1000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("5.0"), null, BigDecimal.ZERO,
            true, null, BigDecimal.ZERO, 0, AreMode.NONE, false, BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(600), 200, BigDecimal.ZERO, true,
            LegalStatus.PORTAGE, HouseholdInput.DEFAULT, ExpensesInput.ZERO_ALL, zeroShare, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .formulaTrail()).noneMatch(f -> f.label().contains("Frais professionnels portage"));

        // 7. forceStatusOverhead == true with positive CFE; EURL_IS with ACRE at high revenue (alerts==null in convergence loop + acreRate==0)
        ExpensesInput forcedOverhead = new ExpensesInput(
            new BigDecimal("2400"), new BigDecimal("1200"), new BigDecimal("600"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, 5, false, BigDecimal.ZERO,
            null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, true, 1, 0, true,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO,
            VehicleType.CAR, BigDecimal.ZERO, 0, true);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(1200), 210, BigDecimal.ZERO, true,
            LegalStatus.EURL_IS, HouseholdInput.DEFAULT, forcedOverhead, zeroShare, OptimizationsInput.DEFAULT, 1, TaxZoneRegime.NONE))
            .alerts()).extracting(SimulatorDtos.ComplianceAlert::code).contains("ACRE_PASS_CLIFF");

        // 8. HOLDING_SASU_IS with holdingOverheadAnnual == 0 (defaults to 2500); PAS negative rate & PAS rate in [-1000, 2000] band
        OptimizationsInput zeroHoldingOverhead = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            true, false, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("6.0"), true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.HOLDING_SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, zeroHoldingOverhead, 3, TaxZoneRegime.NONE))
            .retainedCompanyCashAnnual()).isPositive();

        HouseholdInput negPas = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, false, null, false, new BigDecimal("-5"), BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(500), 200, BigDecimal.ZERO, true,
            LegalStatus.EI_IR, negPas, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .pasSummary().estimatedPasRegularization()).isEqualByComparingTo("0.00");

        SimulationResult refEi = engine.simulate(baseInput(LegalStatus.EI_IR, 500, 200));
        HouseholdInput closePas = new HouseholdInput(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, false,
            null, false, false, null, false, refEi.pasSummary().effectiveIrRatePercent(), BigDecimal.ZERO);
        assertThat(engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(500), 200, BigDecimal.ZERO, true,
            LegalStatus.EI_IR, closePas, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE))
            .alerts()).extracting(SimulatorDtos.ComplianceAlert::code).doesNotContain("PAS_UNDER_WITHHELD", "PAS_OVER_WITHHELD");

        // 9. compare() with cumul-only statuses covers isCumulStatus() & empty singleActivity winnerPool fallback
        SimulatorDtos.ComparisonResponse cumulOnly = engine.compare(
            baseInput(LegalStatus.SASU_IS, 600, 200),
            List.of(LegalStatus.CUMUL_MICRO_SASU, LegalStatus.CUMUL_PORTAGE_MICRO, LegalStatus.CUMUL_CDI_MICRO, LegalStatus.CUMUL_CDI_SASU));
        assertThat(cumulOnly.results()).hasSize(4);
        assertThat(cumulOnly.bestByCash()).isNotNull();
    }

    @Test
    void taxesOver10DividendsAsRcmIncludesPfuInCehrAmortizesScpiUsufruitAndScalesFillonAboveSmic() {
        // 1. EURL_IS & SELAS_IS dividends > 10% capital+CCA use 12.8% PFU IR (or 60% barème), never 100% barème
        RemunerationInput lowSalDivsPfu = new RemunerationInput(new BigDecimal("0.30"), true, false,
            new BigDecimal("1000"), BigDecimal.ZERO, new BigDecimal("4.5"), new BigDecimal("1.0"),
            new BigDecimal("5.0"), BigDecimal.ZERO, new BigDecimal("0.10"),
            false, null, BigDecimal.ZERO, 0, SimulatorDtos.AreMode.NONE, false, BigDecimal.ZERO);
        RemunerationInput lowSalDivsBareme = new RemunerationInput(new BigDecimal("0.30"), true, true,
            new BigDecimal("1000"), BigDecimal.ZERO, new BigDecimal("4.5"), new BigDecimal("1.0"),
            new BigDecimal("5.0"), BigDecimal.ZERO, new BigDecimal("0.10"),
            false, null, BigDecimal.ZERO, 0, SimulatorDtos.AreMode.NONE, false, BigDecimal.ZERO);
        SimulationResult eurlPfu = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(900), 210, BigDecimal.ZERO, true,
            LegalStatus.EURL_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, lowSalDivsPfu, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE));
        SimulationResult eurlBareme = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(900), 210, BigDecimal.ZERO, true,
            LegalStatus.EURL_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, lowSalDivsBareme, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE));
        assertThat(eurlPfu.flatTaxAndPs()).isPositive();
        assertThat(eurlPfu.incomeTax()).isLessThan(eurlBareme.incomeTax());
        assertThat(eurlPfu.formulaTrail()).anyMatch(f -> f.label().contains("IR forfaitaire PFU sur dividendes > 10%"));

        SimulationResult selasPfu = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(900), 210, BigDecimal.ZERO, true,
            LegalStatus.SELAS_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, lowSalDivsPfu, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE));
        assertThat(selasPfu.formulaTrail()).anyMatch(f -> f.label().contains("IR forfaitaire PFU sur dividendes > 10%"));

        // 2. High PFU dividends (0% salary, 450k CA) must trigger CEHR in RFR
        RemunerationInput zeroSalPfu = new RemunerationInput(BigDecimal.ZERO, true, false,
            new BigDecimal("1000"), BigDecimal.ZERO, new BigDecimal("4.5"), new BigDecimal("1.0"),
            new BigDecimal("5.0"), BigDecimal.ZERO, new BigDecimal("0.10"),
            false, null, BigDecimal.ZERO, 0, SimulatorDtos.AreMode.NONE, false, BigDecimal.ZERO);
        SimulationResult highPfuSasu = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(2200), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, zeroSalPfu, OptimizationsInput.DEFAULT, 3, TaxZoneRegime.NONE));
        assertThat(highPfuSasu.incomeTax()).isPositive(); // CEHR on RFR > 250k from PFU dividends

        // 3. SCPI temporary usufruct (100k over 10 yrs at 5.5% yield, key 34%) nets rent - IS - 10k amortization (~5.2k, NOT ~15.2k)
        OptimizationsInput scpiOpt = new OptimizationsInput(false, new BigDecimal("25"), 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            false, false, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("6.0"), true, new BigDecimal("100000"), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"), BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        SimulationResult withScpi = engine.simulate(new SimulationInput(2026, BigDecimal.valueOf(700), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, scpiOpt, 3, TaxZoneRegime.NONE));
        BigDecimal scpiGain = withScpi.optimizationDeltas().stream()
            .filter(d -> "SCPI_USUFRUIT".equals(d.code())).findFirst().orElseThrow().netGainAnnual();
        assertThat(scpiGain).isPositive().isLessThan(new BigDecimal("6500"));

        // 4. Fillon employer rate phases out linearly from 10.5% at <= 1.0 SMIC to 42.0% at >= 1.6 SMIC
        BigDecimal smic = TaxParametersRegistry.of(2026).smicAnnualGross();
        assertThat(SimulatorOptimizations.employeeEmployerRate(smic, smic)).isEqualByComparingTo("10.5");
        assertThat(SimulatorOptimizations.employeeEmployerRate(smic.multiply(new BigDecimal("1.3")), smic))
            .isGreaterThan(new BigDecimal("20")).isLessThan(new BigDecimal("35"));
        assertThat(SimulatorOptimizations.employeeEmployerRate(smic.multiply(new BigDecimal("2.0")), smic))
            .isEqualByComparingTo("42.0");
    }
}
