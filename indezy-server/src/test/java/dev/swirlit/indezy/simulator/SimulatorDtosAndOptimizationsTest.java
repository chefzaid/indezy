package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.simulator.SimulatorDtos.AreArceRequest;
import dev.swirlit.indezy.simulator.SimulatorDtos.AreMode;
import dev.swirlit.indezy.simulator.SimulatorDtos.CompareRequest;
import dev.swirlit.indezy.simulator.SimulatorDtos.CrossoverRequest;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.MultiYearProjection;
import dev.swirlit.indezy.simulator.SimulatorDtos.MultiYearRequest;
import dev.swirlit.indezy.simulator.SimulatorDtos.MultiYearStep;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationObjective;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizeRequest;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.ReverseRequest;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.TaxZoneRegime;
import dev.swirlit.indezy.tax.TaxParametersRegistry;
import dev.swirlit.indezy.tax.TaxYearRules;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SimulatorDtosAndOptimizationsTest {

    @Test
    void coversAllNullableAccessorsAndRequestRecordsInSimulatorDtos() {
        HouseholdInput allNullHousehold = new HouseholdInput(
            null, null, null, null, null, null, null, null, null, null, null, null);
        assertThat(allNullHousehold.isMarried()).isFalse();
        assertThat(allNullHousehold.childCount()).isZero();
        assertThat(allNullHousehold.spouseIncome()).isEqualByComparingTo("0");
        assertThat(allNullHousehold.otherIncome()).isEqualByComparingTo("0");
        assertThat(allNullHousehold.cdiGross()).isEqualByComparingTo("0");

        RemunerationInput nullShare = new RemunerationInput(
            null, false, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        assertThat(nullShare.effectiveSalaryShare()).isEqualByComparingTo("0.55");
        assertThat(nullShare.shouldDistributeDividends()).isFalse();

        SimulationInput allNullInput = new SimulationInput(
            null, null, null, null, null, null, null, null, null, null, null, null);
        assertThat(allNullInput.effectiveYear()).isEqualTo(2026);
        assertThat(allNullInput.effectiveActivityYear()).isEqualTo(3);
        assertThat(allNullInput.effectiveTaxZone()).isEqualTo(TaxZoneRegime.NONE);
        assertThat(allNullInput.annualRevenueHt()).isEqualByComparingTo("126000");
        assertThat(allNullInput.safeHousehold()).isEqualTo(HouseholdInput.DEFAULT);
        assertThat(allNullInput.safeExpenses()).isEqualTo(ExpensesInput.DEFAULT);
        assertThat(allNullInput.safeRemuneration()).isEqualTo(RemunerationInput.DEFAULT);
        assertThat(allNullInput.safeOptimizations()).isEqualTo(OptimizationsInput.DEFAULT);

        assertThat(new CrossoverRequest(allNullInput, null).statuses()).isNull();
        assertThat(new CrossoverRequest(allNullInput, List.of(LegalStatus.SASU_IS)).statuses()).containsExactly(LegalStatus.SASU_IS);
        assertThat(new CompareRequest(allNullInput, null).statuses()).isNull();
        assertThat(new CompareRequest(allNullInput, List.of(LegalStatus.EURL_IS)).statuses()).containsExactly(LegalStatus.EURL_IS);
        assertThat(new OptimizeRequest(allNullInput, OptimizationObjective.MAX_NET_CASH).objective())
            .isEqualTo(OptimizationObjective.MAX_NET_CASH);
        assertThat(new ReverseRequest(allNullInput, new BigDecimal("5000")).targetNetMonthly()).isEqualByComparingTo("5000");
        assertThat(new AreArceRequest(allNullInput, 24).horizonMonths()).isEqualTo(24);
        assertThat(new MultiYearRequest(allNullInput, null).steps()).isEmpty();
        assertThat(new MultiYearRequest(allNullInput, List.of(
            new MultiYearStep(0, LegalStatus.SASU_IS, new BigDecimal("600"), 200, false, AreMode.NONE))).steps()).hasSize(1);
        assertThat(new MultiYearProjection(List.of(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, null).alerts()).isEmpty();
    }

    @Test
    void coversStatusClassifiersNullGuardsVehicleCo2BandsAndEligibilityBranchesInOptimizations() {
        for (LegalStatus s : LegalStatus.values()) {
            SimulatorOptimizations.isMicro(s);
            SimulatorOptimizations.isTns(s);
            SimulatorOptimizations.isCompany(s);
            SimulatorOptimizations.isCorporateTaxCompany(s);
            SimulatorOptimizations.isPortageLike(s);
        }
        assertThat(SimulatorOptimizations.isCorporateTaxCompany(LegalStatus.EURL_IR)).isFalse();
        assertThat(SimulatorOptimizations.isCorporateTaxCompany(LegalStatus.SASU_IR)).isFalse();
        assertThat(SimulatorOptimizations.isCorporateTaxCompany(LegalStatus.SASU_IS)).isTrue();
        assertThat(SimulatorOptimizations.isCorporateTaxCompany(LegalStatus.MICRO_BNC)).isFalse();

        TaxYearRules rules = TaxParametersRegistry.of(2026);
        // Null & zero revenue return EMPTY bundle
        assertThat(SimulatorOptimizations.evaluate(LegalStatus.SASU_IS, null, BigDecimal.ZERO,
            ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, rules))
            .isEqualTo(SimulatorOptimizations.Bundle.EMPTY);
        assertThat(SimulatorOptimizations.evaluate(LegalStatus.SASU_IS, BigDecimal.ZERO, BigDecimal.ZERO,
            ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, rules))
            .isEqualTo(SimulatorOptimizations.Bundle.EMPTY);

        // Low-CO2 (35 g -> andCapLowCo2) + zero explicit andCap + null kmPerYear + grandDeplacement on HOLDING_SASU_IS / SARL_MINORITAIRE / EURL_IS
        ExpensesInput lowCo2AndGd = new ExpensesInput(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            null, 5, false, new BigDecimal("9000"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            20, false, 1, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR,
            new BigDecimal("40000"), 35, false);
        ExpensesInput nullCo2 = new ExpensesInput(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            null, 5, false, new BigDecimal("6000"), null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            0, true, 1, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR,
            new BigDecimal("30000"), null, true);

        RemunerationInput empZeroGross = new RemunerationInput(
            new BigDecimal("0.5"), true, null, new BigDecimal("1000"), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ONE, new BigDecimal("5"), null, BigDecimal.ZERO, false, null, BigDecimal.ZERO, 0,
            AreMode.NONE, true, BigDecimal.ZERO);
        OptimizationsInput perks = new OptimizationsInput(
            false, BigDecimal.ZERO, 0, BigDecimal.ZERO, 0,
            new BigDecimal("1000"), new BigDecimal("500"), BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, new BigDecimal("4500"), new BigDecimal("1200"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, false, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false,
            10, BigDecimal.ZERO, BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);

        BigDecimal ca = new BigDecimal("120000");
        var hold = SimulatorOptimizations.evaluate(LegalStatus.HOLDING_SASU_IS, ca, new BigDecimal("40000"),
            lowCo2AndGd, empZeroGross, perks, rules);
        assertThat(hold.grandDeplacementAmount()).isPositive();
        assertThat(hold.companyVehicleAndReintegration()).isPositive();

        var sarl = SimulatorOptimizations.evaluate(LegalStatus.SARL_MINORITAIRE, ca, new BigDecimal("40000"),
            lowCo2AndGd, empZeroGross, perks, rules);
        assertThat(sarl.grandDeplacementAmount()).isPositive();

        var eurl = SimulatorOptimizations.evaluate(LegalStatus.EURL_IS, ca, new BigDecimal("40000"),
            lowCo2AndGd, empZeroGross, perks, rules);
        assertThat(eurl.grandDeplacementAmount()).isPositive();

        // Solo director (no employee) gets warning on Grand Déplacement forfait instead of tax-free allowance
        var soloEurl = SimulatorOptimizations.evaluate(LegalStatus.EURL_IS, ca, new BigDecimal("40000"),
            lowCo2AndGd, RemunerationInput.DEFAULT, perks, rules);
        assertThat(soloEurl.grandDeplacementAmount()).isEqualByComparingTo("0");
        assertThat(soloEurl.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("GRAND_DEPLACEMENT_REEL_MANDATAIRE", "CESU_CIF_REQUIRES_EMPLOYEE");

        var nullCo2Res = SimulatorOptimizations.evaluate(LegalStatus.SASU_IS, ca, new BigDecimal("40000"),
            nullCo2, empZeroGross, perks, rules);
        assertThat(nullCo2Res.companyVehicleTvs()).isEqualByComparingTo("0");

        // Micro-entreprise ignores company vehicle, employee payroll, CESU, ANCV, and Madelin
        var micro = SimulatorOptimizations.evaluate(LegalStatus.MICRO_BNC, ca, BigDecimal.ZERO,
            lowCo2AndGd, empZeroGross, perks, rules);
        assertThat(micro.deductibleCompanyExpenses()).isEqualByComparingTo("0");

        // PPV caps at 3,000 EUR without intéressement (emits info alert) and unlocks 6,000 EUR with intéressement
        OptimizationsInput ppvNoInt = new OptimizationsInput(false, BigDecimal.ZERO, 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("5000"),
            BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, false, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"),
            BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        var ppvCapped = SimulatorOptimizations.evaluate(LegalStatus.PORTAGE, ca, new BigDecimal("50000"),
            ExpensesInput.ZERO_ALL, RemunerationInput.DEFAULT, ppvNoInt, rules);
        assertThat(ppvCapped.savingsAndRetirementToFounder()).isEqualByComparingTo("3000.00");
        assertThat(ppvCapped.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .contains("PPV_CAP_3000_WITHOUT_INTERESSEMENT");

        OptimizationsInput ppvWithInt = new OptimizationsInput(false, BigDecimal.ZERO, 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("2000"), new BigDecimal("7000"),
            BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, false, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"),
            BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        var ppvUnlocked = SimulatorOptimizations.evaluate(LegalStatus.PORTAGE, ca, new BigDecimal("50000"),
            ExpensesInput.ZERO_ALL, RemunerationInput.DEFAULT, ppvWithInt, rules);
        assertThat(ppvUnlocked.deductibleCompanyExpenses()).isEqualByComparingTo("8000.00");
        assertThat(ppvUnlocked.alerts()).extracting(SimulatorDtos.ComplianceAlert::code)
            .doesNotContain("PPV_CAP_3000_WITHOUT_INTERESSEMENT");
    }

    @Test
    void coversGrandDeplacementMonthReductionZeroMayBudgetAndCrecheWithEmployee() {
        TaxYearRules rules = TaxParametersRegistry.of(2026);
        BigDecimal ca = new BigDecimal("120000");
        RemunerationInput empZeroGross = new RemunerationInput(
            new BigDecimal("0.5"), true, null, new BigDecimal("1000"), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ONE, new BigDecimal("5"), null, BigDecimal.ZERO, false, null, BigDecimal.ZERO, 0,
            AreMode.NONE, true, BigDecimal.ZERO);
        ExpensesInput gdNullMonth = new ExpensesInput(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            null, 5, false, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            20, false, null, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR,
            BigDecimal.ZERO, null, false);
        ExpensesInput gdMonth30 = new ExpensesInput(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            null, 5, false, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            20, false, 30, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, VehicleType.CAR,
            BigDecimal.ZERO, null, false);
        assertThat(SimulatorOptimizations.evaluate(LegalStatus.PORTAGE, ca, new BigDecimal("50000"),
            gdNullMonth, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, rules).grandDeplacementAmount()).isPositive();
        assertThat(SimulatorOptimizations.evaluate(LegalStatus.PORTAGE, ca, new BigDecimal("50000"),
            gdMonth30, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, rules).grandDeplacementAmount()).isPositive();

        OptimizationsInput mayZeroAndCreche = new OptimizationsInput(true, BigDecimal.ZERO, 0, BigDecimal.ZERO, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, new BigDecimal("4000"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, false, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, false, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, 10, new BigDecimal("5.5"),
            BigDecimal.ZERO, LegalStatus.SASU_IS, BigDecimal.ZERO);
        var zeroMayPortage = SimulatorOptimizations.evaluate(LegalStatus.PORTAGE, ca, new BigDecimal("50000"),
            ExpensesInput.ZERO_ALL, RemunerationInput.DEFAULT, mayZeroAndCreche, rules);
        assertThat(zeroMayPortage.alerts()).extracting(SimulatorDtos.ComplianceAlert::code).doesNotContain("MAY_REQUIRES_EMPLOYEE");

        var crecheWithEmp = SimulatorOptimizations.evaluate(LegalStatus.SASU_IS, ca, new BigDecimal("50000"),
            ExpensesInput.ZERO_ALL, empZeroGross, mayZeroAndCreche, rules);
        assertThat(crecheWithEmp.corporateTaxCredits()).isEqualByComparingTo("2000.00");
    }
}
