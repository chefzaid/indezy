package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.simulator.SimulatorDtos.CrossoverResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.CrossoverSeries;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.LeversAnalysis;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.SweepMarker;
import dev.swirlit.indezy.simulator.SimulatorDtos.SweepPoint;
import dev.swirlit.indezy.simulator.SimulatorDtos.SweepResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.VehicleComparison;
import dev.swirlit.indezy.tax.KilometreScale;
import dev.swirlit.indezy.tax.TaxParametersRegistry;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Exact differential analytics for the Simulators engine: IK vs. Company Vehicle comparator,
 * true marginal lever deltas (toggling each lever off against the full engine), and ranked
 * next-lever recommendations with 1-click apply targets.
 */
final class SimulatorAnalytics {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final List<BigDecimal> CROSSOVER_REVENUES = List.of(
        new BigDecimal("40000"), new BigDecimal("55000"), new BigDecimal("70000"), new BigDecimal("83600"),
        new BigDecimal("100000"), new BigDecimal("120000"), new BigDecimal("140000"), new BigDecimal("160000"),
        new BigDecimal("180000"), new BigDecimal("200000"), new BigDecimal("230000"), new BigDecimal("260000")
    );
    private static final List<LegalStatus> DEFAULT_CROSSOVER_STATUSES = List.of(
        LegalStatus.MICRO_BNC, LegalStatus.EI_IR, LegalStatus.EURL_IS, LegalStatus.SASU_IS, LegalStatus.PORTAGE
    );

    private SimulatorAnalytics() {
    }

    /** Builds candidate salary-share fractions combining the 5% grid with exact statutory breakpoints. */
    static List<BigDecimal> candidateSalaryShares(SimulationInput input, TaxYearRules rules) {
        TreeSet<BigDecimal> shares = new TreeSet<>();
        for (int pct = 0; pct <= 100; pct += 5) {
            shares.add(BigDecimal.valueOf(pct).divide(HUNDRED, 4, RoundingMode.HALF_UP));
        }
        LegalStatus status = input.status() == null ? LegalStatus.SASU_IS : input.status();
        BigDecimal avail = input.annualRevenueHt().subtract(input.safeExpenses().effectiveOperatingTotal(status)).max(ZERO);
        if (avail.signum() > 0) {
            BigDecimal employerMult = new BigDecimal("1.44");
            BigDecimal fourQuartersBudget = rules.smicHourlyGross().multiply(BigDecimal.valueOf(600)).multiply(employerMult);
            BigDecimal pumaFloorBudget = rules.pass().multiply(rules.puma().salaryExemptionPassShare()).multiply(employerMult);
            BigDecimal acreCapBudget = rules.pass().multiply(rules.acreAreArce().acreIncomeCapPassShare()).multiply(employerMult);
            BigDecimal passBudget = rules.pass().multiply(employerMult);
            BigDecimal isReducedBudget = avail.subtract(rules.corporateTax().reducedLimit()).max(ZERO);
            for (BigDecimal b : List.of(fourQuartersBudget, pumaFloorBudget, acreCapBudget, passBudget, isReducedBudget)) {
                BigDecimal share = b.divide(avail, 4, RoundingMode.HALF_UP).max(BigDecimal.ZERO).min(BigDecimal.ONE);
                shares.add(share);
                // Add slight +0.005 buffer so integer rounding clears >= threshold cleanly
                shares.add(share.add(new BigDecimal("0.0050")).min(BigDecimal.ONE));
            }
        }
        return List.copyOf(shares);
    }

    /** Sweeps salary/dividend ratios 0..100% + statutory breakpoints and returns chart points & markers. */
    static SweepResponse sweepSalaryDividend(SimulatorEngine engine, SimulationInput input) {
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());
        LegalStatus status = input.status() == null ? LegalStatus.SASU_IS : input.status();
        List<BigDecimal> shares = candidateSalaryShares(input, rules);
        List<SweepPoint> points = new ArrayList<>(shares.size());
        SweepPoint bestWealth = null;
        SweepPoint bestSafe = null;
        BigDecimal first4qPct = null;
        BigDecimal firstNoPumaPct = null;

        for (BigDecimal share : shares) {
            SimulationResult r = engine.simulate(withSalaryShare(input, share));
            BigDecimal pct = share.multiply(HUNDRED).setScale(1, RoundingMode.HALF_UP);
            BigDecimal taxes = r.socialContributions().add(r.corporateTax()).add(r.incomeTax())
                .add(r.flatTaxAndPs()).add(r.pumaTax()).setScale(2, RoundingMode.HALF_UP);
            SweepPoint pt = new SweepPoint(pct, r.salaryGross(), r.dividendsGross(), r.netImmediateCashAnnual(),
                r.totalNetWealthAnnual(), taxes, r.pumaTax(), r.socialProtection().retirementQuarters());
            points.add(pt);
            if (bestWealth == null || pt.totalNetWealthAnnual().compareTo(bestWealth.totalNetWealthAnnual()) > 0) {
                bestWealth = pt;
            }
            if (pt.retirementQuarters() >= 4 && pt.pumaTax().signum() == 0 &&
                    (bestSafe == null || pt.netImmediateCashAnnual().compareTo(bestSafe.netImmediateCashAnnual()) > 0)) {
                bestSafe = pt;
            }
            if (first4qPct == null && pt.retirementQuarters() >= 4) {
                first4qPct = pct;
            }
            if (firstNoPumaPct == null && pt.pumaTax().signum() == 0 && pt.salaryGross().signum() > 0) {
                firstNoPumaPct = pct;
            }
        }

        List<SweepMarker> markers = new ArrayList<>();
        if (first4qPct != null) {
            markers.add(new SweepMarker("FOUR_QUARTERS", "4 trimestres retraite (600×SMIC)", first4qPct));
        }
        if (firstNoPumaPct != null) {
            markers.add(new SweepMarker("PUMA_FLOOR", "Seuil hors Taxe PUMa (20% PASS)", firstNoPumaPct));
        }
        BigDecimal optWealthPct = java.util.Objects.requireNonNull(bestWealth).salarySharePercent();
        BigDecimal optSafePct = bestSafe == null ? optWealthPct : bestSafe.salarySharePercent();
        markers.add(new SweepMarker("OPTIMAL_WEALTH", "Optimum patrimoine", optWealthPct));
        markers.add(new SweepMarker("OPTIMAL_SAFE", "Optimum protégé (4 trim. / 0 PUMa)", optSafePct));
        return new SweepResponse(status, points, markers, optWealthPct, optSafePct);
    }

    /** Computes net cash & total wealth across 40k..260k EUR CA HT to visualize status crossover points. */
    static CrossoverResponse computeCrossover(SimulatorEngine engine, SimulationInput input, List<LegalStatus> requested) {
        List<LegalStatus> statuses = requested == null || requested.isEmpty() ? DEFAULT_CROSSOVER_STATUSES : requested;
        List<CrossoverSeries> series = new ArrayList<>(statuses.size());
        for (LegalStatus st : statuses) {
            List<BigDecimal> cash = new ArrayList<>(CROSSOVER_REVENUES.size());
            List<BigDecimal> wealth = new ArrayList<>(CROSSOVER_REVENUES.size());
            for (BigDecimal rev : CROSSOVER_REVENUES) {
                SimulationInput revIn = new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, rev, input.vatOptIn(),
                    st, input.safeHousehold(), input.safeExpenses(), input.safeRemuneration(), input.safeOptimizations(),
                    input.activityYear(), input.taxZone());
                SimulationResult r = engine.simulate(revIn);
                cash.add(r.netImmediateCashAnnual());
                wealth.add(r.totalNetWealthAnnual());
            }
            series.add(new CrossoverSeries(st, cash, wealth));
        }
        List<LegalStatus> winners = new ArrayList<>(CROSSOVER_REVENUES.size());
        for (int i = 0; i < CROSSOVER_REVENUES.size(); i++) {
            LegalStatus best = statuses.getFirst();
            BigDecimal bestVal = BigDecimal.valueOf(-1);
            for (CrossoverSeries s : series) {
                if (s.totalWealthByRevenue().get(i).compareTo(bestVal) > 0) {
                    bestVal = s.totalWealthByRevenue().get(i);
                    best = s.status();
                }
            }
            winners.add(best);
        }
        return new CrossoverResponse(CROSSOVER_REVENUES, series, winners);
    }

    private static SimulationInput withSalaryShare(SimulationInput in, BigDecimal share) {
        RemunerationInput r = in.safeRemuneration();
        RemunerationInput next = new RemunerationInput(share, r.distributeDividends(), r.preferBaremeForDividends(),
            r.shareCapital(), r.ccaBalance(), r.ccaInterestRate(), r.accidentWorkRate(), r.portageFeeRate(),
            r.portageFeeMonthlyCap(), r.portageExpenseShare(), r.acreEligible(), r.acreRateOverride(),
            r.areDailyAmount(), r.areRemainingDays(), r.areMode(), r.hasEmployee(), r.employeeAnnualGross());
        return new SimulationInput(in.taxYear(), in.tjm(), in.billedDays(), in.forfaitRevenue(), in.vatOptIn(),
            in.status(), in.safeHousehold(), in.safeExpenses(), next, in.safeOptimizations(), in.activityYear(), in.taxZone());
    }

    static VehicleComparison compareVehicleOptions(SimulatorEngine engine, SimulationInput input) {
        ExpensesInput exp = input.safeExpenses();
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());

        int km = exp.kmPerYear() == null || exp.kmPerYear() <= 0 ? 8000 : exp.kmPerYear();
        int hp = exp.vehicleHorsepower() == null ? 5 : exp.vehicleHorsepower();
        boolean ikElectric = Boolean.TRUE.equals(exp.vehicleElectric());
        VehicleType vType = exp.vehicleType() == null ? VehicleType.CAR : exp.vehicleType();
        BigDecimal ikAmount = KilometreScale.amount(vType, hp, BigDecimal.valueOf(km), ikElectric);

        BigDecimal vehCost = nz(exp.companyVehicleAnnualCost()).signum() > 0 ?
            nz(exp.companyVehicleAnnualCost()) : new BigDecimal("7200");
        BigDecimal vehPrice = nz(exp.companyVehiclePurchasePrice()).signum() > 0 ?
            nz(exp.companyVehiclePurchasePrice()) : new BigDecimal("42000");
        int co2 = exp.companyVehicleCo2Grams() == null ? 0 : Math.max(0, exp.companyVehicleCo2Grams());
        boolean ecoScore = co2 == 0 && !Boolean.FALSE.equals(exp.companyVehicleElectricEcoScore());

        // Baseline with neither IK nor company vehicle
        SimulationInput baseNone = SimulatorLeversAnalyzer.withExpenses(input,
            SimulatorLeversAnalyzer.replaceVehicle(exp, 0, BigDecimal.ZERO, BigDecimal.ZERO, 0, true));
        SimulationResult noneRes = engine.simulate(baseNone);

        // Option A: IK only
        SimulationInput ikInput = SimulatorLeversAnalyzer.withExpenses(input,
            SimulatorLeversAnalyzer.replaceVehicle(exp, km, BigDecimal.ZERO, BigDecimal.ZERO, 0, true));
        SimulationResult ikRes = engine.simulate(ikInput);
        BigDecimal ikImpact = ikRes.totalNetWealthAnnual().subtract(noneRes.totalNetWealthAnnual()).setScale(2, RoundingMode.HALF_UP);

        // Option B: Company Vehicle only
        SimulationInput vehInput = SimulatorLeversAnalyzer.withExpenses(input,
            SimulatorLeversAnalyzer.replaceVehicle(exp, 0, vehCost, vehPrice, co2, ecoScore));
        SimulationResult vehRes = engine.simulate(vehInput);
        BigDecimal vehImpact = vehRes.totalNetWealthAnnual().subtract(noneRes.totalNetWealthAnnual()).setScale(2, RoundingMode.HALF_UP);

        SimulatorOptimizations.Bundle vehBundle = SimulatorOptimizations.evaluate(
            input.status() == null ? LegalStatus.SASU_IS : input.status(),
            input.annualRevenueHt(), input.annualRevenueHt(),
            vehInput.safeExpenses(), input.safeRemuneration(), input.safeOptimizations(), rules);

        boolean vehWins = vehImpact.compareTo(ikImpact) > 0;
        String recommended = vehWins ? "COMPANY_VEHICLE" : "IK";
        BigDecimal advantage = vehImpact.subtract(ikImpact).abs().setScale(2, RoundingMode.HALF_UP);

        List<FormulaLine> trail = List.of(
            new FormulaLine("VEHICLE", "Option A — Indemnités kilométriques (" + km + " km, " + hp + " CV)",
                BigDecimal.valueOf(km), null, ikAmount, "BOI-BAREME-000001"),
            new FormulaLine("VEHICLE", "Option A — Gain patrimoine net annuel (IK)", ikAmount, null, ikImpact, "0% charges, 0% IR"),
            new FormulaLine("VEHICLE", "Option B — Coût annuel véhicule société (LLD/achat)", vehCost, null, vehCost.negate(), "Charges société"),
            new FormulaLine("VEHICLE", "Option B — AEN imposable" + (ecoScore ? " (après abattement EV -70%)" : ""),
                vehCost, null, vehBundle.companyVehicleAenTaxable(), "BOSS 2026 / Arrêté 25 fév. 2025"),
            new FormulaLine("VEHICLE", "Option B — Gain patrimoine net annuel (Véhicule société)",
                vehCost, null, vehImpact, "AND " + vehBundle.companyVehicleAndReintegration() + " € / TVS " + vehBundle.companyVehicleTvs() + " €")
        );
        return new VehicleComparison(ikAmount, ikImpact, vehCost, vehBundle.companyVehicleAndReintegration(),
            vehBundle.companyVehicleTvs(), vehBundle.companyVehicleAenTaxable(), vehImpact, recommended, advantage, trail);
    }

    static LeversAnalysis analyzeLevers(SimulatorEngine engine, SimulationInput input) {
        return SimulatorLeversAnalyzer.analyzeLevers(engine, input);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v.max(ZERO);
    }
}
