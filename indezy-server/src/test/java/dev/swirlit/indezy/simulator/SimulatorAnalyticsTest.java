package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.simulator.SimulatorDtos.CrossoverResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.LeversAnalysis;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SweepResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.VehicleComparison;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SimulatorAnalyticsTest {

    private final SimulatorEngine engine = new SimulatorEngine();

    private static SimulationInput input(LegalStatus status, BigDecimal tjm, int days,
                                         ExpensesInput exp, OptimizationsInput opt) {
        return new SimulationInput(2026, tjm, days, BigDecimal.ZERO, true, status,
            HouseholdInput.DEFAULT, exp, RemunerationInput.DEFAULT, opt, 1, null);
    }

    @Test
    void sweepAndCrossoverHandleNullStatusZeroRevenueAndCustomStatuses() {
        // Null status defaults to SASU_IS; zero revenue skips breakpoints & markers for 4Q / PUMa
        SimulationInput zero = input(null, BigDecimal.ZERO, 0, ExpensesInput.DEFAULT, OptimizationsInput.DEFAULT);
        SweepResponse zeroSweep = SimulatorAnalytics.sweepSalaryDividend(engine, zero);
        assertThat(zeroSweep.status()).isEqualTo(LegalStatus.SASU_IS);
        assertThat(zeroSweep.points()).hasSize(21);
        assertThat(zeroSweep.markers()).extracting(m -> m.code()).containsExactly("OPTIMAL_WEALTH", "OPTIMAL_SAFE");

        // Standard SASU_IS with healthy revenue includes statutory breakpoints + 4Q & PUMa markers
        SimulationInput sasu = input(LegalStatus.SASU_IS, new BigDecimal("700"), 200,
            ExpensesInput.DEFAULT, OptimizationsInput.DEFAULT);
        SweepResponse sweep = SimulatorAnalytics.sweepSalaryDividend(engine, sasu);
        assertThat(sweep.points().size()).isGreaterThan(21);
        assertThat(sweep.markers()).extracting(m -> m.code()).contains("FOUR_QUARTERS", "PUMA_FLOOR", "OPTIMAL_WEALTH", "OPTIMAL_SAFE");

        // Crossover: null requested, empty requested, and explicit list
        CrossoverResponse def1 = SimulatorAnalytics.computeCrossover(engine, sasu, null);
        assertThat(def1.series()).hasSize(5);
        assertThat(def1.bestStatusByRevenue()).hasSize(def1.revenuePointsHt().size());
        CrossoverResponse def2 = SimulatorAnalytics.computeCrossover(engine, sasu, List.of());
        assertThat(def2.series()).hasSize(5);
        CrossoverResponse custom = SimulatorAnalytics.computeCrossover(engine, sasu, List.of(LegalStatus.EURL_IS, LegalStatus.SASU_IS));
        assertThat(custom.series()).hasSize(2);
    }

    @Test
    void compareVehicleOptionsCoversDefaultsElectricNonElectricAndBothWinners() {
        // Null status + null/zero vehicle fields -> defaults (8000 km, 5 CV, 7200 EUR EV ecoScore)
        SimulationInput defaults = input(null, new BigDecimal("650"), 200,
            new ExpensesInput(null, null, null, null, null, null, null, null,
                0, null, null, BigDecimal.ZERO, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null,
                null, BigDecimal.ZERO, null, null),
            OptimizationsInput.DEFAULT);
        VehicleComparison defCmp = SimulatorAnalytics.compareVehicleOptions(engine, defaults);
        assertThat(defCmp.ikAnnualAmount()).isPositive();
        assertThat(defCmp.recommended()).isIn("IK", "COMPANY_VEHICLE");
        assertThat(defCmp.trail()).hasSize(5);

        // Explicit thermal car with high CO2 vs large IK -> IK wins clearly
        ExpensesInput thermalExp = new ExpensesInput(null, null, null, null, null, null, null, null,
            15000, 6, true, new BigDecimal("14000"), null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            VehicleType.CAR, new BigDecimal("55000"), 180, false);
        VehicleComparison ikWins = SimulatorAnalytics.compareVehicleOptions(engine,
            input(LegalStatus.SASU_IS, new BigDecimal("700"), 200, thermalExp, OptimizationsInput.DEFAULT));
        assertThat(ikWins.recommended()).isEqualTo("IK");
        assertThat(ikWins.companyVehicleTvs()).isPositive();

        // Low-cost EV with ecoScore=false (co2 clamped to 0) vs motorcycle IK
        ExpensesInput evNoEco = new ExpensesInput(null, null, null, null, null, null, null, null,
            500, 3, false, new BigDecimal("2400"), null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            VehicleType.MOTORCYCLE, new BigDecimal("18000"), -5, false);
        VehicleComparison evCmp = SimulatorAnalytics.compareVehicleOptions(engine,
            input(LegalStatus.SASU_IS, new BigDecimal("700"), 200, evNoEco, OptimizationsInput.DEFAULT));
        assertThat(evCmp.trail()).noneMatch(l -> l.label().contains("abattement EV"));

        // Very cheap EV with ecoScore=true vs tiny IK
        ExpensesInput cheapEv = new ExpensesInput(null, null, null, null, null, null, null, null,
            100, 3, false, new BigDecimal("1000"), null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            VehicleType.CAR, new BigDecimal("20000"), 0, true);
        VehicleComparison vehCmp = SimulatorAnalytics.compareVehicleOptions(engine,
            input(LegalStatus.EURL_IS, new BigDecimal("700"), 200, cheapEv, OptimizationsInput.DEFAULT));
        assertThat(vehCmp.companyVehicleNetWealthImpact()).isNotNull();
    }

    @Test
    void analyzeLeversCoversZeroRevenueMicroPortageAndTnsCompanyOnAndOff() {
        // Zero revenue -> empty
        LeversAnalysis zero = SimulatorAnalytics.analyzeLevers(engine,
            input(LegalStatus.EURL_IS, BigDecimal.ZERO, 0, ExpensesInput.DEFAULT, OptimizationsInput.DEFAULT));
        assertThat(zero.activeLeverDeltas()).isEmpty();
        assertThat(zero.recommendedLevers()).isEmpty();

        // EURL_IS (TNS + Company, solo) with all levers OFF -> recommends CESU, ANCV (560 EUR), PER Ind, PER Madelin, IK, Bike, HomeOffice (NOT FMD!)
        ExpensesInput noLeversExp = new ExpensesInput(null, null, null, null, null, null, null, null,
            0, 5, false, null, null, BigDecimal.ZERO, null, BigDecimal.ZERO,
            null, null, null, null, null, null, null, null, null, null, null, null,
            VehicleType.CAR, null, null, null);
        LeversAnalysis eurlOff = SimulatorAnalytics.analyzeLevers(engine,
            input(LegalStatus.EURL_IS, new BigDecimal("750"), 210, noLeversExp, OptimizationsInput.DEFAULT));
        assertThat(eurlOff.activeLeverDeltas()).isEmpty();
        assertThat(eurlOff.recommendedLevers()).extracting(r -> r.code())
            .contains("CESU", "ANCV", "PER_INDIVIDUEL", "PER_MADELIN", "IK", "COMPANY_BIKE", "HOME_OFFICE")
            .doesNotContain("FMD");

        // EURL_IS (solo) with all levers ON -> computes active deltas for all 6 solo-eligible levers & omits HOME_OFFICE recommendation
        ExpensesInput allLeversExp = new ExpensesInput(null, null, null, null, null, null, null, null,
            5000, 5, false, null, null, new BigDecimal("1800"), null, new BigDecimal("1200"),
            null, null, null, null, null, null, null, null, null, null, null, null,
            VehicleType.CAR, null, null, null);
        OptimizationsInput allLeversOpt = new OptimizationsInput(
            false, null, null, null, null, new BigDecimal("2591"), new BigDecimal("1867"), new BigDecimal("600"),
            null, null, null, null, null, null, null, new BigDecimal("4806"),
            null, null, null, null, null, null, null, null, null,
            false, false, null, null, null, false, null, null, null,
            new BigDecimal("6000"), null, null, false, null, null, null, null, BigDecimal.ZERO);
        LeversAnalysis eurlOn = SimulatorAnalytics.analyzeLevers(engine,
            input(LegalStatus.EURL_IS, new BigDecimal("750"), 210, allLeversExp, allLeversOpt));
        assertThat(eurlOn.activeLeverDeltas()).extracting(a -> a.code())
            .containsExactlyInAnyOrder("CESU", "ANCV", "PER_INDIVIDUEL", "PER_MADELIN", "IK", "COMPANY_BIKE");
        assertThat(eurlOn.recommendedLevers()).isEmpty();

        // MICRO_BNC skips company/real-expense levers; PORTAGE includes portage-like levers including FMD
        LeversAnalysis micro = SimulatorAnalytics.analyzeLevers(engine,
            input(LegalStatus.MICRO_BNC, new BigDecimal("350"), 200, noLeversExp, OptimizationsInput.DEFAULT));
        assertThat(micro.recommendedLevers()).extracting(r -> r.code()).doesNotContain("CESU", "ANCV", "IK", "COMPANY_BIKE", "FMD");

        LeversAnalysis portage = SimulatorAnalytics.analyzeLevers(engine,
            input(LegalStatus.PORTAGE, new BigDecimal("650"), 200, noLeversExp, OptimizationsInput.DEFAULT));
        assertThat(portage.recommendedLevers()).extracting(r -> r.code()).contains("FMD").doesNotContain("COMPANY_BIKE", "PER_MADELIN");

        LeversAnalysis portageOn = SimulatorAnalytics.analyzeLevers(engine,
            input(LegalStatus.PORTAGE, new BigDecimal("650"), 200, noLeversExp, allLeversOpt));
        assertThat(portageOn.activeLeverDeltas()).extracting(a -> a.code()).contains("FMD", "CESU", "ANCV");

        // Tiny revenue (below IR / IS / deductible threshold) exercises gain <= 0 branches on recommendations
        LeversAnalysis tiny = SimulatorAnalytics.analyzeLevers(engine,
            input(LegalStatus.EURL_IS, new BigDecimal("10"), 10, noLeversExp, OptimizationsInput.DEFAULT));
        assertThat(tiny.activeLeverDeltas()).isEmpty();
    }

    @Test
    void sweepImprovingSafeCashAndZeroTaxGainSkipUnprofitableRecommendations() {
        // Without dividend distribution, higher salary shares strictly improve netImmediateCashAnnual after bestSafe is set
        RemunerationInput noDivs = new RemunerationInput(new BigDecimal("0.30"), false, false,
            null, null, null, null, null, null, null, false, null, null, null, null, false, null);
        SimulationInput noDivInput = new SimulationInput(2026, new BigDecimal("700"), 200, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, noDivs, OptimizationsInput.DEFAULT, 1, null);
        SweepResponse sweep = SimulatorAnalytics.sweepSalaryDividend(engine, noDivInput);
        assertThat(sweep.optimalSafeSharePercent()).isGreaterThan(BigDecimal.ZERO);

        // Null kmPerYear + ZFRR/0% IS + 0 salary + no dividends + large household parts -> levers yield <= 0 wealth gain
        HouseholdInput zeroIr = new HouseholdInput(true, 6, BigDecimal.ZERO, BigDecimal.ZERO, false, null,
            false, false, null, false, null, null);
        RemunerationInput zeroSalary = new RemunerationInput(BigDecimal.ZERO, false, false,
            null, null, null, null, null, null, null, false, null, null, null, null, false, null);
        ExpensesInput nullKm = new ExpensesInput(null, null, null, null, null, null, null, null,
            null, null, null, null, null, BigDecimal.ZERO, null, BigDecimal.ZERO,
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null);
        SimulationInput taxFreeCompany = new SimulationInput(2026, new BigDecimal("500"), 200, BigDecimal.ZERO, true,
            LegalStatus.EURL_IS, zeroIr, nullKm, zeroSalary, OptimizationsInput.DEFAULT, 1, SimulatorDtos.TaxZoneRegime.ZFRR);
        LeversAnalysis zeroGain = SimulatorAnalytics.analyzeLevers(engine, taxFreeCompany);
        assertThat(zeroGain.activeLeverDeltas()).isEmpty();
    }

    @Test
    void analyzeLeversCoversCompanyWithSalariedEmployeesAndMayCseWallet() {
        RemunerationInput withEmployee = new RemunerationInput(new BigDecimal("0.40"), true, false,
            null, null, null, null, null, null, null, false, null, null, null, null, true, null);
        ExpensesInput noLeversExp = new ExpensesInput(null, null, null, null, null, null, null, null,
            0, 5, false, null, null, BigDecimal.ZERO, null, BigDecimal.ZERO,
            null, null, null, null, null, null, null, null, null, null, null, null,
            VehicleType.CAR, null, null, null);

        // Company with >= 1 employee, all levers OFF -> recommends CESU (+25% CIF), ANCV (1 SMIC), FMD, MAY_CSE, COMPANY_BIKE (+25% IS)
        SimulationInput empOff = new SimulationInput(2026, new BigDecimal("750"), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, noLeversExp, withEmployee, OptimizationsInput.DEFAULT, 1, null);
        LeversAnalysis offAnalysis = SimulatorAnalytics.analyzeLevers(engine, empOff);
        assertThat(offAnalysis.recommendedLevers()).extracting(r -> r.code())
            .contains("CESU", "ANCV", "FMD", "MAY_CSE", "COMPANY_BIKE");

        // Company with >= 1 employee, all levers ON including mayBudgetAnnual + mayCseEnabled + bike
        ExpensesInput bikeExp = new ExpensesInput(null, null, null, null, null, null, null, null,
            4000, 5, false, null, null, new BigDecimal("1800"), null, new BigDecimal("1200"),
            null, null, null, null, null, null, null, null, null, null, null, null,
            VehicleType.CAR, null, null, null);
        OptimizationsInput empOpt = new OptimizationsInput(
            true, new BigDecimal("8"), 2, new BigDecimal("300"), 180, new BigDecimal("2591"),
            new BigDecimal("1823"), new BigDecimal("600"), null, null, null, null, null, null, null,
            new BigDecimal("4806"), null, null, null, null, null, null, null, null, null,
            false, false, null, null, null, false, null, null, null,
            null, null, null, false, null, null, null, null, new BigDecimal("3000"));
        SimulationInput empOn = new SimulationInput(2026, new BigDecimal("750"), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, bikeExp, withEmployee, empOpt, 1, null);
        LeversAnalysis onAnalysis = SimulatorAnalytics.analyzeLevers(engine, empOn);
        assertThat(onAnalysis.activeLeverDeltas()).extracting(a -> a.code())
            .contains("CESU", "ANCV", "FMD", "MAY_CSE", "COMPANY_BIKE");

        // Also cover mayCseEnabled=true with mayBudgetAnnual=0 (legacy toggle active)
        OptimizationsInput mayLegacyOpt = new OptimizationsInput(
            true, new BigDecimal("8"), 1, BigDecimal.ZERO, 100, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null,
            false, false, null, null, null, false, null, null, null,
            null, null, null, false, null, null, null, null, BigDecimal.ZERO);
        LeversAnalysis legacyMay = SimulatorAnalytics.analyzeLevers(engine,
            new SimulationInput(2026, new BigDecimal("750"), 210, BigDecimal.ZERO, true,
                LegalStatus.SASU_IS, HouseholdInput.DEFAULT, noLeversExp, withEmployee, mayLegacyOpt, 1, null));
        assertThat(legacyMay.activeLeverDeltas()).extracting(a -> a.code()).contains("MAY_CSE");

        // ZFRR 0% IS + 0% IR (6 parts) + 0 salary + employeeEligible=true -> PER_INDIVIDUEL, FMD, and MAY_CSE have gain <= 0
        HouseholdInput zeroIr = new HouseholdInput(true, 6, BigDecimal.ZERO, BigDecimal.ZERO, false, null,
            false, false, null, false, null, null);
        RemunerationInput zeroSalaryWithEmp = new RemunerationInput(BigDecimal.ZERO, false, false,
            null, null, null, null, null, null, null, false, null, null, null, null, true, null);
        LeversAnalysis zeroGainEmp = SimulatorAnalytics.analyzeLevers(engine,
            new SimulationInput(2026, new BigDecimal("500"), 200, BigDecimal.ZERO, true,
                LegalStatus.EURL_IS, zeroIr, noLeversExp, zeroSalaryWithEmp, OptimizationsInput.DEFAULT, 1,
                SimulatorDtos.TaxZoneRegime.ZFRR));
        assertThat(zeroGainEmp.recommendedLevers()).extracting(r -> r.code())
            .doesNotContain("FMD", "MAY_CSE");
    }
}
