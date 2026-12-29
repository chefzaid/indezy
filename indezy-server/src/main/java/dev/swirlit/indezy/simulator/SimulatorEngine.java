package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.MicroActivity;
import dev.swirlit.indezy.simulator.SimulatorDtos.AreArceComparison;
import dev.swirlit.indezy.simulator.SimulatorDtos.AreMode;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComparisonResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.CrossoverResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesBreakdown;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.HoldingProjection;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.LeversAnalysis;
import dev.swirlit.indezy.simulator.SimulatorDtos.MultiYearProjection;
import dev.swirlit.indezy.simulator.SimulatorDtos.MultiYearStep;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationObjective;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizeResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.PasSummary;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.ReverseTjmResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.SocialProtectionScore;
import dev.swirlit.indezy.simulator.SimulatorDtos.StaffRoiResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.StatusTjm;
import dev.swirlit.indezy.simulator.SimulatorDtos.SweepResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.TaxZoneRegime;
import dev.swirlit.indezy.simulator.SimulatorDtos.VehicleComparison;
import dev.swirlit.indezy.simulator.SimulatorDtos.YearProjection;
import dev.swirlit.indezy.tax.FrenchFigures;
import dev.swirlit.indezy.tax.FrenchIrCalculator;
import dev.swirlit.indezy.tax.IndependentContributions;
import dev.swirlit.indezy.tax.PresidentContributions;
import dev.swirlit.indezy.tax.TaxParametersRegistry;
import dev.swirlit.indezy.tax.TaxYearRules;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure deterministic French freelance financial, legal-status and fiscal-optimization calculation engine.
 * Side-effect-free, uses {@link BigDecimal} throughout, and builds a full line-item {@link FormulaLine} audit trail
 * and {@link ComplianceAlert} list for every status.
 */
@Service
public class SimulatorEngine {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final List<LegalStatus> DEFAULT_COMPARISON = List.of(
        LegalStatus.MICRO_BNC,
        LegalStatus.EI_IR,
        LegalStatus.EURL_IS,
        LegalStatus.SASU_IS,
        LegalStatus.PORTAGE,
        LegalStatus.HOLDING_SASU_IS
    );

    /** Runs a full deterministic simulation for a single status (defaults to SASU_IS when null). */
    public SimulationResult simulate(SimulationInput input) {
        LegalStatus status = input.status() == null ? LegalStatus.SASU_IS : input.status();
        int year = input.effectiveYear();
        TaxYearRules rules = TaxParametersRegistry.of(year);
        return switch (status) {
            case MICRO_BNC, MICRO_BNC_CIPAV, MICRO_BIC_SERVICES -> simulateMicro(status, input, rules);
            case EI_IR -> simulateEiIr(input, rules);
            case EI_IS, EURL_IS, SELARL_IS -> simulateEurlIs(status, input, rules, false);
            case EURL_IR -> simulateEurlIr(input, rules);
            case SARL_MINORITAIRE, SASU_IS, SELAS_IS -> simulateSasuIs(status, input, rules, false);
            case SASU_IR -> simulateSasuIr(input, rules);
            case PORTAGE, CAE -> simulatePortage(status, input, rules);
            case CUMUL_MICRO_SASU -> simulateCumulMicroSasu(input, rules);
            case CUMUL_PORTAGE_MICRO -> simulateCumulPortageMicro(input, rules);
            case CUMUL_CDI_MICRO -> simulateCumulCdiMicro(input, rules);
            case CUMUL_CDI_SASU -> simulateCumulCdiSasu(input, rules);
            case HOLDING_SASU_IS -> simulateSasuIs(status, input, rules, true);
            case HOLDING_EURL_IS -> simulateEurlIs(status, input, rules, true);
        };
    }

    /** Evaluates detailed expenses, VAT recovery and exact marginal tax savings by comparing against zero expenses. */
    public ExpensesBreakdown evaluateExpenses(SimulationInput input) {
        SimulationResult withExp = simulate(input);
        SimulationInput zeroExpInput = new SimulationInput(input.taxYear(), input.tjm(), input.billedDays(),
            input.forfaitRevenue(), input.vatOptIn(), input.status(), input.safeHousehold(),
            ExpensesInput.ZERO_ALL, input.safeRemuneration(), input.safeOptimizations(),
            input.activityYear(), input.taxZone());
        SimulationResult withoutExp = simulate(zeroExpInput);

        ExpensesBreakdown base = withExp.expensesBreakdown();
        BigDecimal totalDeductible = base.totalDeductibleHt();
        BigDecimal totalTaxesWith = withExp.socialContributions().add(withExp.corporateTax())
            .add(withExp.incomeTax()).add(withExp.flatTaxAndPs()).add(withExp.pumaTax());
        BigDecimal totalTaxesWithout = withoutExp.socialContributions().add(withoutExp.corporateTax())
            .add(withoutExp.incomeTax()).add(withoutExp.flatTaxAndPs()).add(withoutExp.pumaTax());
        BigDecimal exactTaxSavings = totalTaxesWithout.subtract(totalTaxesWith).max(ZERO).setScale(2, RoundingMode.HALF_UP);
        BigDecimal realOutlay = base.totalOperatingHt().add(base.soloMealsDeductible())
            .add(base.lostVatInMicroAnnual());
        BigDecimal realNetCost = realOutlay.subtract(exactTaxSavings).max(ZERO).setScale(2, RoundingMode.HALF_UP);
        BigDecimal fundedPct = totalDeductible.signum() > 0 ?
            exactTaxSavings.multiply(HUNDRED).divide(totalDeductible, 1, RoundingMode.HALF_UP).min(HUNDRED) : ZERO;
        return new ExpensesBreakdown(base.totalOperatingHt(), totalDeductible, base.hardwareAnnualAmortization(),
            base.soloMealsDeductible(), base.ikAmount(), base.grandDeplacementAmount(), base.homeOfficeReimbursed(),
            base.taxFreeReimbursementsTotal(), base.recoverableVatAnnual(), base.lostVatInMicroAnnual(),
            exactTaxSavings, realNetCost, fundedPct);
    }

    /** Compares IK reimbursement vs Company Vehicle (EV 70% AEN / AND / TVS) head-to-head on the exact input. */
    public VehicleComparison compareVehicleOptions(SimulationInput input) {
        return SimulatorAnalytics.compareVehicleOptions(this, input);
    }

    /** Computes exact marginal gains for every active lever and ranked next optimization recommendations. */
    public LeversAnalysis analyzeLevers(SimulationInput input) {
        return SimulatorAnalytics.analyzeLevers(this, input);
    }

    /** Sweeps salary/dividend ratios (0..100% + statutory sweet spots) for interactive curve rendering. */
    public SweepResponse sweepSalaryDividend(SimulationInput input) {
        return SimulatorAnalytics.sweepSalaryDividend(this, input);
    }

    /** Computes status net cash & wealth across 40k..260k EUR revenue to plot legal-status crossover curves. */
    public CrossoverResponse computeCrossover(SimulationInput input, List<LegalStatus> statuses) {
        return SimulatorAnalytics.computeCrossover(this, input, statuses);
    }

    private static boolean isCumulStatus(LegalStatus status) {
        return status == LegalStatus.CUMUL_MICRO_SASU || status == LegalStatus.CUMUL_PORTAGE_MICRO ||
            status == LegalStatus.CUMUL_CDI_MICRO || status == LegalStatus.CUMUL_CDI_SASU;
    }

    /** Compares multiple legal statuses side-by-side on the exact same revenue, expenses and household profile. */
    public ComparisonResponse compare(SimulationInput input, List<LegalStatus> requested) {
        List<LegalStatus> statuses = requested == null || requested.isEmpty() ? DEFAULT_COMPARISON : requested;
        List<SimulationResult> results = statuses.stream()
            .map(status -> simulate(withStatus(input, status)))
            .toList();
        List<SimulationResult> singleActivity = results.stream().filter(r -> !isCumulStatus(r.status())).toList();
        List<SimulationResult> winnerPool = singleActivity.isEmpty() ? results : singleActivity;
        LegalStatus bestCash = winnerPool.stream()
            .max(Comparator.comparing(SimulationResult::netImmediateCashAnnual))
            .map(SimulationResult::status).orElse(LegalStatus.SASU_IS);
        LegalStatus bestWealth = winnerPool.stream()
            .max(Comparator.comparing(SimulationResult::totalNetWealthAnnual))
            .map(SimulationResult::status).orElse(LegalStatus.SASU_IS);
        return new ComparisonResponse(input.effectiveYear(), results, bestCash, bestWealth);
    }

    /**
     * Deterministic auto-optimizer: sweeps salary/dividend ratios (0..100% step 5%) and PFU vs Barème dividend mode
     * to find the exact mix maximizing the chosen objective.
     */
    public OptimizeResponse autoOptimize(SimulationInput input, OptimizationObjective objective) {
        OptimizationObjective obj = objective == null ? OptimizationObjective.MAX_TOTAL_WEALTH : objective;
        SimulationResult baseline = simulate(input);
        boolean baselineValid = switch (obj) {
            case MAX_NET_SAFE_PROTECTION -> baseline.socialProtection().retirementQuarters() >= 4 &&
                !baseline.socialProtection().pumaTriggered();
            case MAX_NET_UNDER_ARE -> !(baseline.status() == LegalStatus.SASU_IS || baseline.status() == LegalStatus.HOLDING_SASU_IS) ||
                input.safeRemuneration().effectiveSalaryShare().signum() == 0;
            default -> true;
        };
        SimulationResult best = baselineValid ? baseline : null;
        BigDecimal bestShare = input.safeRemuneration().effectiveSalaryShare();
        Boolean bestBareme = input.safeRemuneration().preferBaremeForDividends();

        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());
        for (BigDecimal share : SimulatorAnalytics.candidateSalaryShares(input, rules)) {
            for (boolean bareme : new boolean[] {false, true}) {
                SimulationInput candidateInput = withRemuneration(input, share, bareme);
                SimulationResult candidate = simulate(candidateInput);
                if (obj == OptimizationObjective.MAX_NET_SAFE_PROTECTION &&
                    (candidate.socialProtection().retirementQuarters() < 4 || candidate.socialProtection().pumaTriggered())) {
                    continue;
                }
                if (obj == OptimizationObjective.MAX_NET_UNDER_ARE && share.signum() > 0 &&
                    (candidate.status() == LegalStatus.SASU_IS || candidate.status() == LegalStatus.HOLDING_SASU_IS)) {
                    continue;
                }
                if (best == null || score(candidate, obj).compareTo(score(best, obj)) > 0) {
                    best = candidate;
                    bestShare = share;
                    bestBareme = bareme;
                }
            }
        }
        if (best == null) {
            best = baseline;
        }
        return new OptimizeResponse(obj, bestShare, bestBareme, baseline, best,
            best.totalNetWealthAnnual().subtract(baseline.totalNetWealthAnnual()).setScale(2, RoundingMode.HALF_UP));
    }

    /** Reverse TJM solver: binary-searches the exact TJM required per status to reach {@code targetNetMonthly}. */
    public ReverseTjmResult reverseTjm(SimulationInput input, BigDecimal targetNetMonthly) {
        int days = input.billedDays() == null || input.billedDays() <= 0 ? 210 : input.billedDays();
        BigDecimal targetAnnual = targetNetMonthly.multiply(TWELVE);
        List<StatusTjm> out = new ArrayList<>();
        for (LegalStatus status : List.of(LegalStatus.MICRO_BNC, LegalStatus.EI_IR, LegalStatus.EURL_IS, LegalStatus.SASU_IS, LegalStatus.PORTAGE)) {
            BigDecimal low = new BigDecimal("100");
            BigDecimal high = new BigDecimal("4000");
            for (int iter = 0; iter < 24; iter++) {
                BigDecimal mid = low.add(high).divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
                SimulationResult sim = simulate(withStatusAndTjm(input, status, mid, days));
                if (sim.netImmediateCashAnnual().compareTo(targetAnnual) >= 0) {
                    high = mid;
                } else {
                    low = mid;
                }
            }
            BigDecimal requiredTjm = high.setScale(0, RoundingMode.CEILING);
            SimulationResult finalSim = simulate(withStatusAndTjm(input, status, requiredTjm, days));
            out.add(new StatusTjm(status, requiredTjm, requiredTjm.multiply(BigDecimal.valueOf(days)), finalSim.effectiveRetentionPercent()));
        }
        return new ReverseTjmResult(targetNetMonthly, days, out);
    }

    /**
     * Head-to-head France Travail ARE (monthly maintien) vs ARCE (60% − 3% in 2 halves + 40% reliquat) engine over
     * 18–36 months, applying système du quotient (art. 163-0 A CGI) to ARCE and SASU €0 salary preservation to ARE.
     */
    public AreArceComparison compareAreArce(SimulationInput input, int horizonMonths) {
        int months = Math.max(12, Math.min(36, horizonMonths));
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());
        RemunerationInput rem = input.safeRemuneration();
        HouseholdInput hh = input.safeHousehold();

        BigDecimal dailyAre = nz(rem.areDailyAmount()).compareTo(BigDecimal.ZERO) > 0 ? nz(rem.areDailyAmount()) : new BigDecimal("70");
        int remainingDays = rem.areRemainingDays() == null || rem.areRemainingDays() <= 0 ? 540 : rem.areRemainingDays();
        BigDecimal totalRemainingRights = dailyAre.multiply(BigDecimal.valueOf(remainingDays));

        List<FormulaLine> arceTrail = new ArrayList<>();
        List<FormulaLine> maintienTrail = new ArrayList<>();
        List<ComplianceAlert> alerts = new ArrayList<>();

        // ARCE: 60% of remaining rights minus 3% retirement levy, paid in 2 equal halves (J0 & M+6), gated on ACRE!
        BigDecimal arceGross = pct(totalRemainingRights, rules.acreAreArce().arceCapitalSharePercent());
        BigDecimal arceLevy = pct(arceGross, rules.acreAreArce().arceRetirementLevyPercent());
        BigDecimal arceTaxable = arceGross.subtract(arceLevy);
        BigDecimal arceIr = FrenchIrCalculator.taxWithQuotientSystem(hh.spouseIncome().add(hh.otherIncome()),
            arceTaxable, hh.isMarried(), hh.childCount(), rules.irScale());
        BigDecimal arceNetCash = arceTaxable.subtract(arceIr).max(ZERO);
        BigDecimal arceReliquat = totalRemainingRights.subtract(arceGross);
        arceTrail.add(new FormulaLine("ARCE", "Capital ARCE brut (60% droits restants)", totalRemainingRights,
            rules.acreAreArce().arceCapitalSharePercent(), arceGross, "France Travail"));
        arceTrail.add(new FormulaLine("ARCE", "Participation retraite complémentaire (3%)", arceGross,
            rules.acreAreArce().arceRetirementLevyPercent(), arceLevy.negate(), "AGIRC-ARRCO"));
        arceTrail.add(new FormulaLine("ARCE", "IR lissé au système du quotient", arceTaxable, null, arceIr.negate(), "art. 163-0 A CGI"));

        // Maintien ARE (monthly): SASU IS €0 salary preserves 100% ARE while building corporate cash for post-ARE dividends
        BigDecimal years = BigDecimal.valueOf(months).divide(TWELVE, 4, RoundingMode.HALF_UP);
        int activeDaysInHorizon = Math.min(remainingDays, Math.round(months * 30.4375f));
        BigDecimal maintienAreGross;
        BigDecimal maintienRetained;
        LegalStatus status = input.status() == null ? LegalStatus.SASU_IS : input.status();
        if (SimulatorOptimizations.isMicro(status)) {
            BigDecimal annualCa = input.annualRevenueHt();
            BigDecimal microAbatement = status == LegalStatus.MICRO_BIC_SERVICES ?
                new BigDecimal("50") : rules.acreAreArce().areMicroAbatementPercent();
            BigDecimal monthlyDeductible = annualCa.divide(TWELVE, 2, RoundingMode.HALF_UP)
                .multiply(BigDecimal.ONE.subtract(microAbatement.divide(HUNDRED, 4, RoundingMode.HALF_UP)))
                .multiply(rules.acreAreArce().areDeductionCoefficient());
            BigDecimal monthlyAre = dailyAre.multiply(new BigDecimal("30.4375")).subtract(monthlyDeductible).max(ZERO);
            maintienAreGross = monthlyAre.multiply(BigDecimal.valueOf(months)).min(totalRemainingRights);
            maintienRetained = ZERO;
            maintienTrail.add(new FormulaLine("ARE", "Maintien ARE en Micro (ARE − 70% × CA après abattement)", totalRemainingRights,
                new BigDecimal("70"), maintienAreGross, "France Travail Micro"));
        } else {
            // SASU IS with €0 salary (PV de non-rémunération): 100% ARE kept + corporate profit retained after IS
            maintienAreGross = dailyAre.multiply(BigDecimal.valueOf(activeDaysInHorizon));
            SimulationResult zeroSalarySasu = simulate(withRemuneration(withStatus(input, LegalStatus.SASU_IS), BigDecimal.ZERO, false));
            BigDecimal annualRetained = zeroSalarySasu.dividendsGross().add(zeroSalarySasu.retainedCompanyCashAnnual());
            maintienRetained = annualRetained.multiply(years).setScale(2, RoundingMode.HALF_UP);
            maintienTrail.add(new FormulaLine("ARE", "Maintien ARE 100% (SASU PV non-rémunération)", dailyAre, null,
                maintienAreGross, "France Travail SASU"));
            maintienTrail.add(new FormulaLine("ARE", "Trésorerie nette IS accumulée en SASU", annualRetained, null,
                maintienRetained, "Distribution post-ARE"));
            alerts.add(new ComplianceAlert("INFO", "SASU_ZERO_SALARY_ACRE",
                "En SASU avec 0 € de salaire pendant l'ARE, l'exonération ACRE n'est pas consommée mais 100% de l'ARE est préservée.", "URSSAF / France Travail"));
        }
        BigDecimal annualAre = maintienAreGross.divide(years, 2, RoundingMode.HALF_UP);
        BigDecimal baseOther = hh.spouseIncome().add(hh.otherIncome());
        BigDecimal areTaxable = FrenchIrCalculator.netSalaryAfter10Percent(annualAre, rules.irScale());
        BigDecimal fullAreIr = FrenchIrCalculator.compute(
            areTaxable.add(baseOther), hh.isMarried(), hh.childCount(), annualAre.add(baseOther), false, rules.irScale()).total();
        BigDecimal baseOtherIr = baseOther.signum() > 0 ?
            FrenchIrCalculator.compute(baseOther, hh.isMarried(), hh.childCount(), baseOther, false, rules.irScale()).total() : ZERO;
        BigDecimal annualAreIr = fullAreIr.subtract(baseOtherIr).max(ZERO);
        BigDecimal maintienAreNet = maintienAreGross.subtract(annualAreIr.multiply(years)).max(ZERO).setScale(2, RoundingMode.HALF_UP);
        // ARCE total wealth = ARCE net cash + business cash over same horizon
        SimulationResult businessSim = simulate(input);
        BigDecimal arceTotalWealth = arceNetCash.add(businessSim.totalNetWealthAnnual().multiply(years)).setScale(2, RoundingMode.HALF_UP);

        // Net value of retained corporate cash after PFU; for Micro, add the Micro activity's net wealth over the horizon
        BigDecimal pfu = effectivePfuPercent(hh, rules);
        BigDecimal retainedNetAfterPfu = maintienRetained.multiply(BigDecimal.ONE.subtract(pfu.divide(HUNDRED, 4, RoundingMode.HALF_UP)))
            .setScale(2, RoundingMode.HALF_UP);
        BigDecimal maintienTotalWealth = SimulatorOptimizations.isMicro(status) ?
            maintienAreNet.add(businessSim.totalNetWealthAnnual().multiply(years)).setScale(2, RoundingMode.HALF_UP) :
            maintienAreNet.add(retainedNetAfterPfu);

        if (!Boolean.TRUE.equals(rem.acreEligible())) {
            alerts.add(new ComplianceAlert("WARNING", "ARCE_REQUIRES_ACRE",
                "L'ARCE (60%) est strictement conditionnée à l'obtention de l'ACRE (demande obligatoire sous 60 jours en 2026).", "LFSS 2026"));
        }
        String recommended = maintienTotalWealth.compareTo(arceTotalWealth) >= 0 ? "MAINTIEN_ARE" : "ARCE";
        return new AreArceComparison(months, arceGross, arceNetCash, arceReliquat, maintienAreNet, maintienRetained,
            maintienTotalWealth, arceTotalWealth, recommended, arceTrail, maintienTrail, alerts);
    }

    /** Evaluates 1-employee (e.g., part-time spouse at SMIC with Fillon reduction) net ROI vs unlocked perks/savings. */
    public StaffRoiResult evaluateStaffRoi(SimulationInput input) {
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());
        BigDecimal empGross = nz(input.safeRemuneration().employeeAnnualGross());
        if (empGross.signum() <= 0) {
            empGross = rules.smicAnnualGross().multiply(new BigDecimal("0.20")).setScale(2, RoundingMode.HALF_UP); // ~7h/week SMIC
        }
        BigDecimal empEmployerRate = SimulatorOptimizations.employeeEmployerRate(empGross, rules.smicAnnualGross());
        BigDecimal empEmployerCharges = pct(empGross, empEmployerRate);
        BigDecimal empTotalCost = empGross.add(empEmployerCharges);

        SimulationInput withoutStaff = withEmployee(input, false, BigDecimal.ZERO);
        SimulationInput withStaff = withEmployee(input, true, empGross);
        SimulationResult base = simulate(withoutStaff);
        SimulationResult unlocked = simulate(withStaff);

        BigDecimal unlockedPerksAndSavings = unlocked.taxFreePerksAnnual().add(unlocked.retirementAndSavingsAnnual())
            .subtract(base.taxFreePerksAnnual().add(base.retirementAndSavingsAnnual())).max(ZERO);
        BigDecimal unlockedTaxSavings = base.corporateTax().add(base.socialContributions()).add(base.incomeTax()).add(base.flatTaxAndPs())
            .subtract(unlocked.corporateTax().add(unlocked.socialContributions()).add(unlocked.incomeTax()).add(unlocked.flatTaxAndPs()))
            .max(ZERO);
        // Employee net pay stays inside the household if spouse, after its incremental household IR
        BigDecimal empNetBeforeIr = empGross.multiply(new BigDecimal("0.78")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal empTaxableIr = FrenchIrCalculator.netSalaryAfter10Percent(empNetBeforeIr, rules.irScale());
        HouseholdInput hh = input.safeHousehold();
        BigDecimal existingIrBase = hh.spouseIncome().add(hh.otherIncome())
            .add(FrenchIrCalculator.netSalaryAfter10Percent(unlocked.salaryNetBeforeIr(), rules.irScale()));
        BigDecimal empIr = FrenchIrCalculator.compute(existingIrBase.add(empTaxableIr), hh.isMarried(), hh.childCount(),
            existingIrBase.add(empTaxableIr), false, rules.irScale()).total()
            .subtract(FrenchIrCalculator.compute(existingIrBase, hh.isMarried(), hh.childCount(),
                existingIrBase, false, rules.irScale()).total()).max(ZERO);
        BigDecimal empNetToHousehold = empNetBeforeIr.subtract(empIr).max(ZERO);
        BigDecimal netImpact = unlocked.totalNetWealthAnnual().add(empNetToHousehold).subtract(base.totalNetWealthAnnual())
            .setScale(2, RoundingMode.HALF_UP);

        List<FormulaLine> trail = List.of(
            new FormulaLine("STAFF", "Salaire brut salarié (ex. conjoint temps partiel)", empGross, null, empGross, "SMIC"),
            new FormulaLine("STAFF", "Charges patronales après Réduction Générale (Fillon)", empGross, new BigDecimal("10.5"), empEmployerCharges, "URSSAF"),
            new FormulaLine("STAFF", "Avantages & épargne salariale débloqués (May, PEE, PERCOL, Intéressement)", unlockedPerksAndSavings, null,
                unlockedPerksAndSavings, "Code du travail"),
            new FormulaLine("STAFF", "Économie fiscale & sociale nette", unlockedTaxSavings, null, unlockedTaxSavings, "IS / IR / URSSAF")
        );
        return new StaffRoiResult(empGross, empTotalCost, unlockedPerksAndSavings, unlockedTaxSavings, netImpact,
            netImpact.signum() > 0, trail);
    }

    /** Evaluates Holding (Mère-Fille 5% QPFC vs Intégration Fiscale 1% QPFC) + SCI IS/IR projection & break-even. */
    public HoldingProjection evaluateHolding(SimulationInput input) {
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());
        OptimizationsInput opt = input.safeOptimizations();
        HouseholdInput hh = input.safeHousehold();

        LegalStatus opCoStatus = opt.holdingOpCoStatus() == LegalStatus.EURL_IS ? LegalStatus.EURL_IS : LegalStatus.SASU_IS;
        SimulationResult opCo = simulate(withStatus(input, opCoStatus));
        BigDecimal operatingIs = opCo.corporateTax();
        BigDecimal upstream = opCo.dividendsGross().add(opCo.retainedCompanyCashAnnual()).max(ZERO);
        BigDecimal profitBeforeIs = upstream.add(operatingIs).max(ZERO);

        boolean integration = Boolean.TRUE.equals(opt.holdingIntegrationFiscale());
        BigDecimal qpfcPercent = integration ? rules.holding().integrationFiscaleQpfcPercent() : rules.holding().mereFilleQpfcPercent();
        BigDecimal qpfcBase = pct(upstream, qpfcPercent);
        BigDecimal holdingTax = computeCorporateTax(qpfcBase, rules.corporateTax());
        BigDecimal overhead = nz(opt.holdingOverheadAnnual()).signum() > 0 ? nz(opt.holdingOverheadAnnual()) : new BigDecimal("2500");
        BigDecimal netInHolding = upstream.subtract(holdingTax).subtract(overhead).max(ZERO);

        BigDecimal pfuPercent = effectivePfuPercent(hh, rules);
        BigDecimal ifPersonalNow = upstream.multiply(BigDecimal.ONE.subtract(pfuPercent.divide(HUNDRED, 4, RoundingMode.HALF_UP)))
            .setScale(2, RoundingMode.HALF_UP);
        BigDecimal deferralGain = netInHolding.subtract(ifPersonalNow);
        BigDecimal effectiveFriction = pfuPercent.subtract(qpfcPercent.multiply(new BigDecimal("0.25")));
        BigDecimal breakEvenSurplus = effectiveFriction.signum() > 0 ?
            overhead.multiply(HUNDRED).divide(effectiveFriction, 2, RoundingMode.HALF_UP) : ZERO;

        // SCI IS vs IR modeling when purchase price is provided
        BigDecimal sciPrice = nz(opt.sciPurchasePrice());
        BigDecimal sciYear1Cashflow = ZERO;
        BigDecimal sci10YrEquity = ZERO;
        if (sciPrice.signum() > 0) {
            BigDecimal yieldPct = nz(opt.sciGrossYieldPercent()).signum() > 0 ? nz(opt.sciGrossYieldPercent()) : new BigDecimal("6.0");
            BigDecimal grossRent = pct(sciPrice, yieldPct);
            BigDecimal downPayment = netInHolding.min(sciPrice.multiply(new BigDecimal("0.30")));
            BigDecimal loan = sciPrice.subtract(downPayment).max(ZERO);
            BigDecimal annualDebtService = loan.multiply(new BigDecimal("0.072")).setScale(2, RoundingMode.HALF_UP); // ~3.8% 20y
            BigDecimal operatingCosts = pct(grossRent, new BigDecimal("20"));
            BigDecimal amortization = Boolean.FALSE.equals(opt.sciIsMode()) ? ZERO :
                pct(sciPrice, rules.realEstate().sciBuildingSharePercent())
                    .divide(BigDecimal.valueOf(rules.realEstate().sciAmortizationYears()), 2, RoundingMode.HALF_UP);
            BigDecimal taxableRental = grossRent.subtract(operatingCosts).subtract(loan.multiply(new BigDecimal("0.035")))
                .subtract(amortization).max(ZERO);
            BigDecimal sciTax = Boolean.FALSE.equals(opt.sciIsMode()) ?
                pct(taxableRental, new BigDecimal("48.6")) : computeCorporateTax(taxableRental, rules.corporateTax());
            sciYear1Cashflow = grossRent.subtract(operatingCosts).subtract(annualDebtService).subtract(sciTax).setScale(2, RoundingMode.HALF_UP);
            BigDecimal annualPrincipalRepaid = loan.multiply(new BigDecimal("0.037"));
            sci10YrEquity = downPayment.add(annualPrincipalRepaid.add(sciYear1Cashflow.max(ZERO)).multiply(BigDecimal.TEN))
                .setScale(2, RoundingMode.HALF_UP);
        }

        List<FormulaLine> trail = List.of(
            new FormulaLine("HOLDING", "Dividende remonté (Régime Mère-Fille)", upstream, null, upstream, "art. 145 & 216 CGI"),
            new FormulaLine("HOLDING", integration ? "QPFC 1% (Intégration Fiscale)" : "QPFC 5% (Mère-Fille)", upstream, qpfcPercent,
                holdingTax.negate(), integration ? "art. 223 A CGI" : "art. 216 CGI"),
            new FormulaLine("HOLDING", "Frais fixes annuels Holding (comptable, banque, CFE)", overhead, null, overhead.negate(), "Frais structure"),
            new FormulaLine("HOLDING", "Trésorerie nette réinvestissable en Holding", netInHolding, null, netInHolding, "Réinvestissement / SCI")
        );
        List<ComplianceAlert> alerts = List.of(
            new ComplianceAlert("INFO", "HOLDING_MANAGEMENT_FEES",
                "Évitez les management fees sur dirigeant solo identique (risque de double emploi / jurisprudence Mécasonic). Privilégiez les dividendes Mère-Fille.",
                "Cass. com. 2010 / 2012")
        );
        return new HoldingProjection(profitBeforeIs, operatingIs, upstream, holdingTax, overhead, netInHolding,
            ifPersonalNow, deferralGain, breakEvenSurplus, sciYear1Cashflow, sci10YrEquity, trail, alerts);
    }

    /** Multi-year (3–10 years) status trajectory projection. */
    public MultiYearProjection projectMultiYear(SimulationInput baseInput, List<MultiYearStep> steps) {
        int startYear = baseInput.effectiveYear();
        List<MultiYearStep> effectiveSteps = steps == null || steps.isEmpty() ? List.of(
            new MultiYearStep(0, LegalStatus.MICRO_BNC, baseInput.tjm(), baseInput.billedDays(), true, AreMode.NONE),
            new MultiYearStep(1, LegalStatus.EURL_IS, baseInput.tjm(), baseInput.billedDays(), false, AreMode.NONE),
            new MultiYearStep(2, LegalStatus.SASU_IS, baseInput.tjm(), baseInput.billedDays(), false, AreMode.NONE),
            new MultiYearStep(3, LegalStatus.HOLDING_SASU_IS, baseInput.tjm(), baseInput.billedDays(), false, AreMode.NONE),
            new MultiYearStep(4, LegalStatus.HOLDING_SASU_IS, baseInput.tjm(), baseInput.billedDays(), false, AreMode.NONE)
        ) : steps.stream().limit(10).toList();

        List<YearProjection> years = new ArrayList<>();
        List<ComplianceAlert> multiAlerts = new ArrayList<>();
        BigDecimal cumCash = ZERO;
        BigDecimal cumRetained = ZERO;
        BigDecimal cumPerks = ZERO;
        BigDecimal cumWealth = ZERO;
        int totalQuarters = 0;
        int sasuIrYears = 0;
        int startActivityYear = baseInput.activityYear() != null ? baseInput.effectiveActivityYear() : 1;

        for (MultiYearStep step : effectiveSteps) {
            int offset = Math.max(0, step.yearOffset());
            int calYear = startYear + offset;
            int stepActivityYear = startActivityYear + offset;
            LegalStatus stepStatus = step.status() != null ? step.status() : baseInput.status();
            if (stepStatus == LegalStatus.SASU_IR) {
                sasuIrYears++;
            }
            RemunerationInput rem = baseInput.safeRemuneration();
            RemunerationInput stepRem = new RemunerationInput(
                rem.salaryShare(), rem.distributeDividends(), rem.preferBaremeForDividends(), rem.shareCapital(),
                rem.ccaBalance(), rem.ccaInterestRate(), rem.accidentWorkRate(), rem.portageFeeRate(),
                rem.portageFeeMonthlyCap(), rem.portageExpenseShare(),
                step.acreEligible() != null ? step.acreEligible() : rem.acreEligible(), rem.acreRateOverride(),
                rem.areDailyAmount(), rem.areRemainingDays(), step.areMode() != null ? step.areMode() : rem.areMode(),
                rem.hasEmployee(), rem.employeeAnnualGross());
            SimulationInput yrInput = new SimulationInput(
                calYear,
                step.tjm() != null ? step.tjm() : baseInput.tjm(),
                step.billedDays() != null ? step.billedDays() : baseInput.billedDays(),
                baseInput.forfaitRevenue(), baseInput.vatOptIn(),
                stepStatus,
                baseInput.safeHousehold(), baseInput.safeExpenses(), stepRem, baseInput.safeOptimizations(),
                stepActivityYear, baseInput.taxZone());
            SimulationResult res = simulate(yrInput);
            BigDecimal treasuryYield = nz(baseInput.safeOptimizations().treasuryYieldPercent());
            BigDecimal yieldNetAfterIs = treasuryYield.signum() > 0 && cumRetained.signum() > 0 ?
                pct(cumRetained, treasuryYield).multiply(new BigDecimal("0.85")).setScale(2, RoundingMode.HALF_UP) : ZERO;
            BigDecimal yearRetained = res.retainedCompanyCashAnnual().add(yieldNetAfterIs);
            BigDecimal perksAndSavings = res.taxFreePerksAnnual().add(res.retirementAndSavingsAnnual());
            cumCash = cumCash.add(res.netImmediateCashAnnual());
            cumRetained = cumRetained.add(yearRetained);
            cumPerks = cumPerks.add(perksAndSavings);
            BigDecimal yearWealth = res.totalNetWealthAnnual().add(yieldNetAfterIs);
            cumWealth = cumWealth.add(yearWealth);
            totalQuarters += res.socialProtection().retirementQuarters();
            years.add(new YearProjection(calYear, res.status(), res.annualRevenueHt(), res.netImmediateCashAnnual(),
                perksAndSavings, yearRetained, yearWealth, cumWealth,
                res.socialProtection().retirementQuarters()));
        }
        if (sasuIrYears > 5) {
            multiAlerts.add(new ComplianceAlert("RISK", "SASU_IR_5YR_LIMIT",
                "L'option SASU à l'IR (art. 239 bis AB CGI) est strictement limitée à 5 exercices (" + sasuIrYears +
                    " années simulées) : bascule obligatoire à l'IS en année 6.", "art. 239 bis AB CGI"));
        }
        return new MultiYearProjection(years, cumCash, cumRetained, cumPerks, cumWealth, totalQuarters, multiAlerts);
    }

    // -------------------------------------------------------------------------
    // Per-status deterministic calculators
    // -------------------------------------------------------------------------

    private SimulationResult simulateMicro(LegalStatus status, SimulationInput input, TaxYearRules rules) {
        BigDecimal ca = input.annualRevenueHt();
        FrenchFigures.Year fig = FrenchFigures.of(rules.year());
        HouseholdInput hh = input.safeHousehold();
        ExpensesInput exp = input.safeExpenses();
        RemunerationInput rem = input.safeRemuneration();
        OptimizationsInput opt = input.safeOptimizations();

        List<FormulaLine> trail = new ArrayList<>();
        List<ComplianceAlert> alerts = new ArrayList<>();

        MicroActivity activity = status == LegalStatus.MICRO_BNC_CIPAV ? MicroActivity.BNC_CIPAV :
            status == LegalStatus.MICRO_BIC_SERVICES ? MicroActivity.BIC_SERVICES : MicroActivity.BNC_SSI;
        BigDecimal baseSocialRate = fig.rate(activity, false);
        BigDecimal cfpRate = new BigDecimal("0.2");
        BigDecimal acreFactor = BigDecimal.ONE;
        if (Boolean.TRUE.equals(rem.acreEligible())) {
            BigDecimal acreReduction = rem.acreRateOverride() != null ? rem.acreRateOverride() : rules.acreAreArce().acreExemptionCapPercent();
            acreFactor = BigDecimal.ONE.subtract(acreReduction.divide(HUNDRED, 4, RoundingMode.HALF_UP));
            alerts.add(new ComplianceAlert("INFO", "ACRE_2026_RULE",
                "ACRE 2026 : réduction plafonnée à 25% (demande obligatoire URSSAF sous 60 jours).", "LFSS 2026"));
        }
        BigDecimal effectiveSocialRate = baseSocialRate.multiply(acreFactor).add(cfpRate);
        BigDecimal social = pct(ca, effectiveSocialRate);
        trail.add(new FormulaLine("SOCIAL", "Cotisations URSSAF Micro + CFP", ca, effectiveSocialRate, social.negate(), "service-public.gouv.fr"));

        if (ca.compareTo(fig.microServicesCeiling()) > 0) {
            alerts.add(new ComplianceAlert("RISK", "MICRO_CEILING_BREACH",
                "CA HT supérieur au plafond Micro services (" + fig.microServicesCeiling() + " €) : sortie du régime après 2 années consécutives.",
                "art. 50-0 / 102 ter CGI"));
        }
        if (ca.compareTo(fig.vatServicesBase()) > 0 && !Boolean.TRUE.equals(input.vatOptIn())) {
            alerts.add(new ComplianceAlert("WARNING", "VAT_THRESHOLD_BREACH",
                "CA HT au-delà du seuil franchise TVA (" + fig.vatServicesBase() + " € / majoré " + fig.vatServicesTolerance() + " €).",
                "art. 293 B CGI"));
        }

        SimulatorOptimizations.Bundle bundle = SimulatorOptimizations.evaluate(status, ca, ca, exp, rem, opt, rules);
        trail.addAll(bundle.trail());
        alerts.addAll(bundle.alerts());

        BigDecimal ir;
        PasSummary pasSummary;
        BigDecimal abatementPct = status == LegalStatus.MICRO_BIC_SERVICES ? new BigDecimal("50") : new BigDecimal("34");
        BigDecimal taxableMicro = ca.multiply(BigDecimal.ONE.subtract(abatementPct.divide(HUNDRED, 4, RoundingMode.HALF_UP)));
        boolean vflAllowed = Boolean.TRUE.equals(hh.microVersementLiberatoire());
        if (vflAllowed) {
            BigDecimal parts = FrenchIrCalculator.partsFiscales(hh.isMarried(), hh.childCount());
            BigDecimal vflCeiling = rules.irScale().microVflRfrPerPartCeiling().multiply(parts).setScale(2, RoundingMode.HALF_UP);
            BigDecimal rfrCheck = hh.rfrN2() != null ? hh.rfrN2().max(ZERO) : hh.spouseIncome().add(hh.otherIncome());
            if (rfrCheck.compareTo(vflCeiling) > 0) {
                vflAllowed = false;
                alerts.add(new ComplianceAlert("RISK", "MICRO_VFL_RFR_EXCEEDED",
                    "RFR N-2 (" + rfrCheck + " €) supérieur au plafond Versement Libératoire (" + vflCeiling +
                        " € pour " + parts + " part(s)) : barème progressif appliqué.", "art. 151-0 CGI"));
            }
        }
        if (vflAllowed) {
            BigDecimal vlRate = status == LegalStatus.MICRO_BIC_SERVICES ? fig.bicServicesDischargeRate() : fig.bncDischargeRate();
            ir = pct(ca, vlRate);
            BigDecimal effRate = taxableMicro.signum() > 0 ?
                ir.multiply(HUNDRED).divide(taxableMicro, 1, RoundingMode.HALF_UP) : ZERO;
            pasSummary = new PasSummary(effRate, effRate, ir, ir, ZERO, false);
            trail.add(new FormulaLine("IR", "Versement libératoire IR", ca, vlRate, ir.negate(), "art. 151-0 CGI"));
        } else {
            BigDecimal microIrBase = taxableMicro.subtract(bundle.personalIrBaseDeduction()).max(ZERO);
            IrWithPas irPas = computeIrWithPas(microIrBase, taxableMicro, hh, bundle.personalIrTaxReduction(), rules, trail, alerts);
            ir = irPas.incomeTax();
            pasSummary = irPas.pasSummary();
        }

        if (input.effectiveTaxZone() != TaxZoneRegime.NONE) {
            alerts.add(new ComplianceAlert("WARNING", "TAX_ZONE_REQUIRES_REAL_REGIME",
                "Le régime zonal (" + input.effectiveTaxZone() + ") requiert un régime réel d'imposition (exclu en Micro-entreprise).",
                "CGI art. 44 quindecies A / 44 octies A"));
        }
        BigDecimal realExpenses = effectiveOperatingForYearAndZone(exp, status, input.effectiveActivityYear(),
            input.effectiveTaxZone(), trail);
        BigDecimal netCash = ca.subtract(realExpenses).subtract(social).subtract(ir).subtract(bundle.personalCashOutlay()).max(ZERO);
        int quarters = quartersFromBase(taxableMicro, rules);
        SocialProtectionScore protection = new SocialProtectionScore(quarters, BigDecimal.valueOf(quarters * 12L), false, true, false, ZERO);
        ExpensesBreakdown expBreakdown = buildExpensesBreakdown(status, input, realExpenses, bundle, ZERO);

        return new ResultDraft(status, rules.year(), ca, realExpenses, social, ZERO, ir, ZERO, ZERO,
            netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), ZERO,
            ZERO, ZERO, ZERO, ZERO, protection, pasSummary, expBreakdown, trail, alerts, bundle.deltas()).toResult();
    }

    private SimulationResult simulateEiIr(SimulationInput input, TaxYearRules rules) {
        BigDecimal ca = input.annualRevenueHt();
        HouseholdInput hh = input.safeHousehold();
        ExpensesInput exp = input.safeExpenses();
        RemunerationInput rem = input.safeRemuneration();
        OptimizationsInput opt = input.safeOptimizations();

        List<FormulaLine> trail = new ArrayList<>();
        List<ComplianceAlert> alerts = new ArrayList<>();
        SimulatorOptimizations.Bundle bundle = SimulatorOptimizations.evaluate(LegalStatus.EI_IR, ca, ca, exp, rem, opt, rules);
        trail.addAll(bundle.trail());
        alerts.addAll(bundle.alerts());

        BigDecimal statusOp = effectiveOperatingForYearAndZone(exp, LegalStatus.EI_IR, input.effectiveActivityYear(),
            input.effectiveTaxZone(), trail);
        BigDecimal operatingExpenses = statusOp.add(bundle.deductibleCompanyExpenses());
        BigDecimal profitBeforeTns = ca.subtract(operatingExpenses).max(ZERO);
        BigDecimal tnsBaseProfit = profitBeforeTns.add(bundle.madelinTnsReintegration());
        BigDecimal tns = computeTnsWithAcre(tnsBaseProfit, rem, rules, trail, alerts);
        BigDecimal netProfitAfterTns = profitBeforeTns.subtract(tns).max(ZERO);
        // Non-deductible CSG/CRDS (2.9% of TNS base) added back to IR taxable income
        BigDecimal nonDeductibleCsg = pct(tnsBaseProfit.multiply(new BigDecimal("0.74")), new BigDecimal("2.9"));
        BigDecimal taxableProfitAfterZone = applyZoneProfitExemption(netProfitAfterTns, input.effectiveTaxZone(),
            input.effectiveActivityYear(), rules, trail);
        BigDecimal taxableIr = taxableProfitAfterZone.add(nonDeductibleCsg).add(bundle.homeRentTaxableIrBase())
            .subtract(bundle.personalIrBaseDeduction()).max(ZERO);
        IrWithPas irPas = computeIrWithPas(taxableIr, netProfitAfterTns.add(bundle.homeRentTaxableIrBase()), hh,
            bundle.personalIrTaxReduction(), rules, trail, alerts);
        BigDecimal ir = irPas.incomeTax();

        BigDecimal homeRentNetBeforeIr = bundle.homeRentPersonalGross().subtract(bundle.homeRentPs());
        BigDecimal netCash = netProfitAfterTns.add(homeRentNetBeforeIr).subtract(ir)
            .subtract(bundle.companyNonDeductibleOutlay()).subtract(bundle.personalCashOutlay()).max(ZERO);
        int quarters = quartersFromBase(netProfitAfterTns, rules);
        SocialProtectionScore protection = new SocialProtectionScore(quarters, BigDecimal.valueOf(quarters * 16L), false, true, false, ZERO);
        ExpensesBreakdown expBreakdown = buildExpensesBreakdown(LegalStatus.EI_IR, input, statusOp, bundle, new BigDecimal("45"));

        return new ResultDraft(LegalStatus.EI_IR, rules.year(), ca, operatingExpenses, tns, ZERO, ir, bundle.homeRentPs(), ZERO,
            netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), ZERO,
            netProfitAfterTns, netProfitAfterTns, ZERO, ZERO, protection, irPas.pasSummary(), expBreakdown,
            trail, alerts, bundle.deltas()).toResult();
    }

    private SimulationResult simulateEurlIr(SimulationInput input, TaxYearRules rules) {
        SimulationResult base = simulateEiIr(input, rules);
        return new SimulationResult(LegalStatus.EURL_IR, base.taxYear(), base.annualRevenueHt(), base.operatingExpenses(),
            base.socialContributions(), base.corporateTax(), base.incomeTax(), base.flatTaxAndPs(), base.pumaTax(),
            base.netImmediateCashAnnual(), base.netImmediateCashMonthly(), base.taxFreePerksAnnual(),
            base.retirementAndSavingsAnnual(), base.retainedCompanyCashAnnual(), base.totalNetWealthAnnual(),
            base.effectiveRetentionPercent(), base.cdiEquivalentGrossAnnual(), base.salaryGross(), base.salaryNetBeforeIr(),
            base.dividendsGross(), base.dividendsNet(), base.socialProtection(), base.pasSummary(), base.expensesBreakdown(),
            base.formulaTrail(), base.alerts(), base.optimizationDeltas());
    }

    private SimulationResult simulateEurlIs(LegalStatus status, SimulationInput input, TaxYearRules rules, boolean viaHolding) {
        BigDecimal ca = input.annualRevenueHt();
        HouseholdInput hh = input.safeHousehold();
        ExpensesInput exp = input.safeExpenses();
        RemunerationInput rem = input.safeRemuneration();
        OptimizationsInput opt = input.safeOptimizations();

        List<FormulaLine> trail = new ArrayList<>();
        List<ComplianceAlert> alerts = new ArrayList<>();

        BigDecimal baseOp = effectiveOperatingForYearAndZone(exp, status, input.effectiveActivityYear(),
            input.effectiveTaxZone(), trail);
        BigDecimal prelimRem = ca.subtract(baseOp).max(ZERO).multiply(rem.effectiveSalaryShare());
        SimulatorOptimizations.Bundle bundle = SimulatorOptimizations.evaluate(status, ca, prelimRem, exp, rem, opt, rules);
        trail.addAll(bundle.trail());
        alerts.addAll(bundle.alerts());
        if (status == LegalStatus.SELARL_IS) {
            alerts.add(new ComplianceAlert("INFO", "SELARL_LIBERAL_REGULATED",
                "SELARL à l'IS : réservée aux professions libérales réglementées (TNS + cotisations sociales sur dividendes > 10% capital+CCA).",
                "Loi n° 90-1258 / art. L131-6 CSS"));
        }

        BigDecimal ccaInterest = pct(nz(rem.ccaBalance()), nz(rem.ccaInterestRate()).min(rules.holding().tmpQuarterlyRatePercent()));
        BigDecimal operatingExpenses = baseOp.add(bundle.deductibleCompanyExpenses()).add(ccaInterest);
        BigDecimal available = ca.subtract(operatingExpenses).max(ZERO);
        BigDecimal remBudget = available.multiply(rem.effectiveSalaryShare()).setScale(2, RoundingMode.HALF_UP);

        // Iterative fixed-point solver: netRem + TNS(netRem + TNS + madelinTnsReintegration) == remBudget
        BigDecimal netRem = remBudget.multiply(new BigDecimal("0.68")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal tnsOnRem = ZERO;
        for (int i = 0; i < 12; i++) {
            tnsOnRem = computeTnsWithAcre(netRem.add(tnsOnRem).add(bundle.madelinTnsReintegration()), rem, rules, null, null);
            BigDecimal next = remBudget.subtract(tnsOnRem).max(ZERO);
            if (next.subtract(netRem).abs().compareTo(new BigDecimal("0.50")) <= 0) {
                netRem = next;
                break;
            }
            netRem = next;
        }
        tnsOnRem = computeTnsWithAcre(netRem.add(tnsOnRem).add(bundle.madelinTnsReintegration()), rem, rules, trail, alerts);

        BigDecimal profitBeforeIs = available.subtract(netRem).subtract(tnsOnRem).max(ZERO);
        BigDecimal isProfitAfterZone = applyZoneProfitExemption(profitBeforeIs, input.effectiveTaxZone(),
            input.effectiveActivityYear(), rules, trail);
        BigDecimal isTax = computeCorporateTax(isProfitAfterZone, rules.corporateTax()).subtract(bundle.corporateTaxCredits()).max(ZERO);
        trail.add(new FormulaLine("IS", "Impôt sur les sociétés (15% / 25%)", isProfitAfterZone, null, isTax.negate(), "art. 219 CGI"));

        BigDecimal distributable = profitBeforeIs.subtract(isTax).subtract(bundle.companyNonDeductibleOutlay()).max(ZERO);
        BigDecimal dividendsGross = rem.shouldDistributeDividends() && !viaHolding ? distributable : ZERO;
        BigDecimal baseRetained = viaHolding ? holdingNetCash(distributable, opt, rules, trail) :
            (rem.shouldDistributeDividends() ? ZERO : distributable);
        BigDecimal retainedCash = applyTreasuryAndScpi(baseRetained, bundle.scpiUsufruitAnnualNet(), opt, rules, trail);

        // Exact 10% dividend threshold: EI_IS uses 10% of net accounting profit; EURL uses 10% of shareCapital + CCA
        BigDecimal capitalShield = status == LegalStatus.EI_IS ?
            pct(distributable, rules.flatTax().eurlDividendCapitalThresholdPercent()) :
            pct(nz(rem.shareCapital()).add(nz(rem.ccaBalance())), rules.flatTax().eurlDividendCapitalThresholdPercent());
        BigDecimal divUnder10 = dividendsGross.min(capitalShield);
        BigDecimal divOver10 = dividendsGross.subtract(divUnder10).max(ZERO);
        BigDecimal tnsOnDividends = divOver10.signum() > 0 ?
            computeTnsWithAcre(netRem.add(tnsOnRem).add(bundle.madelinTnsReintegration()).add(divOver10), rem, rules, null, null)
                .subtract(tnsOnRem).max(ZERO) : ZERO;
        if (tnsOnDividends.signum() > 0) {
            String shieldLabel = status == LegalStatus.EI_IS ? "10% bénéfice net (EI IS)" : "10% capital+CCA";
            trail.add(new FormulaLine("SOCIAL", "Cotisations TNS sur dividendes > " + shieldLabel, divOver10, null,
                tnsOnDividends.negate(), "art. L131-6 CSS"));
            alerts.add(new ComplianceAlert("WARNING", "EURL_DIVIDEND_TNS",
                "Les dividendes excédant " + shieldLabel + " (" + capitalShield + " €) supportent les cotisations TNS.",
                "art. L131-6 CSS"));
        }

        BigDecimal pfuRate = effectivePfuPercent(hh, rules);
        BigDecimal ccaNet = ccaInterest.multiply(BigDecimal.ONE.subtract(pfuRate.divide(HUNDRED, 4, RoundingMode.HALF_UP)));
        BigDecimal ccaFlatTax = ccaInterest.subtract(ccaNet);

        DividendTax divTaxUnder10 = computeDividendTax(divUnder10, netRem, hh, rem.preferBaremeForDividends(), rules, trail);
        DividendTax divTaxOver10 = computeOver10DividendTax(divOver10, netRem, hh, rem.preferBaremeForDividends(), rules, trail);
        BigDecimal nonDeductibleCsg = pct(netRem.add(tnsOnRem).add(bundle.madelinTnsReintegration())
            .multiply(new BigDecimal("0.74")), new BigDecimal("2.9"));
        BigDecimal taxableSalaryIr = FrenchIrCalculator.netSalaryAfter10Percent(netRem.add(nonDeductibleCsg), rules.irScale())
            .add(divTaxOver10.addedToBaremeIrBase())
            .add(divTaxUnder10.addedToBaremeIrBase())
            .add(bundle.companyVehicleAenTaxable())
            .add(bundle.homeRentTaxableIrBase())
            .add(bundle.trademarkRoyaltyExpense().multiply(new BigDecimal("0.66")))
            .subtract(bundle.personalIrBaseDeduction()).max(ZERO);
        BigDecimal pasBase = netRem.add(divTaxOver10.addedToBaremeIrBase()).add(divTaxUnder10.addedToBaremeIrBase())
            .add(bundle.companyVehicleAenTaxable()).add(bundle.homeRentTaxableIrBase());
        BigDecimal extraRfr = divTaxUnder10.extraRfr().add(divTaxOver10.extraRfr()).add(ccaInterest);
        BigDecimal pfuIrPaid = divTaxUnder10.pfuIrPaid().add(divTaxOver10.pfuIrPaid())
            .add(pct(ccaInterest, rules.flatTax().irPercent()));
        IrWithPas irPas = computeIrWithPas(
            new IrInput(taxableSalaryIr, pasBase, extraRfr, pfuIrPaid, bundle.personalIrTaxReduction()),
            hh, rules, trail, alerts);
        BigDecimal ir = irPas.incomeTax();

        BigDecimal flatTaxAndPs = divTaxUnder10.flatTaxAndPs().add(divTaxOver10.flatTaxAndPs())
            .add(ccaFlatTax).add(bundle.homeRentPs());
        BigDecimal dividendsNet = divUnder10.subtract(divTaxUnder10.flatTaxAndPs())
            .add(divOver10.subtract(tnsOnDividends).subtract(divTaxOver10.flatTaxAndPs()).max(ZERO)).max(ZERO);
        BigDecimal totalSocial = tnsOnRem.add(tnsOnDividends).add(bundle.companyVehicleAenSocial());
        BigDecimal homeRentNetBeforeIr = bundle.homeRentPersonalGross().subtract(bundle.homeRentPs());
        BigDecimal netCash = netRem.add(dividendsNet).add(ccaNet).add(homeRentNetBeforeIr)
            .add(bundle.trademarkNetPersonalIncome()).subtract(ir).subtract(bundle.personalCashOutlay()).max(ZERO);

        int quarters = quartersFromBase(netRem, rules);
        SocialProtectionScore protection = new SocialProtectionScore(quarters, BigDecimal.valueOf(quarters * 17L), false, true, false, ZERO);
        ExpensesBreakdown expBreakdown = buildExpensesBreakdown(status, input, baseOp, bundle, new BigDecimal("44"));

        return new ResultDraft(status, rules.year(), ca, operatingExpenses, totalSocial, isTax, ir, flatTaxAndPs, ZERO,
            netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), retainedCash,
            netRem, netRem, dividendsGross, dividendsNet, protection, irPas.pasSummary(), expBreakdown,
            trail, alerts, bundle.deltas()).toResult();
    }

    private SimulationResult simulateSasuIs(LegalStatus status, SimulationInput input, TaxYearRules rules, boolean viaHolding) {
        BigDecimal ca = input.annualRevenueHt();
        HouseholdInput hh = input.safeHousehold();
        ExpensesInput exp = input.safeExpenses();
        RemunerationInput rem = input.safeRemuneration();
        OptimizationsInput opt = input.safeOptimizations();

        List<FormulaLine> trail = new ArrayList<>();
        List<ComplianceAlert> alerts = new ArrayList<>();

        BigDecimal baseOp = effectiveOperatingForYearAndZone(exp, status, input.effectiveActivityYear(),
            input.effectiveTaxZone(), trail);
        BigDecimal approxSalaryBudget = ca.subtract(baseOp).max(ZERO).multiply(rem.effectiveSalaryShare());
        SimulatorOptimizations.Bundle bundle = SimulatorOptimizations.evaluate(status, ca, approxSalaryBudget, exp, rem, opt, rules);
        trail.addAll(bundle.trail());
        alerts.addAll(bundle.alerts());

        BigDecimal ccaInterest = pct(nz(rem.ccaBalance()), nz(rem.ccaInterestRate()).min(rules.holding().tmpQuarterlyRatePercent()));
        BigDecimal operatingExpenses = baseOp.add(bundle.deductibleCompanyExpenses()).add(ccaInterest);
        BigDecimal available = ca.subtract(operatingExpenses).max(ZERO);
        BigDecimal salaryBudget = available.multiply(rem.effectiveSalaryShare()).setScale(2, RoundingMode.HALF_UP);

        // Solve exact gross salary so gross + employerCharges(gross) == salaryBudget
        BigDecimal grossSalary = solvePresidentGross(salaryBudget, rem.accidentWorkRate());
        PresidentContributions.Payslip payslip = PresidentContributions.of(grossSalary, rem.accidentWorkRate());
        BigDecimal employerCharges = payslip.employer();
        BigDecimal employeeCharges = payslip.employee();

        if (input.effectiveTaxZone() == TaxZoneRegime.JEI && input.effectiveActivityYear() <= 8 && grossSalary.signum() > 0) {
            BigDecimal jeiCap = rules.smicAnnualGross().multiply(new BigDecimal("4.5"));
            BigDecimal ratio = grossSalary.min(jeiCap).divide(grossSalary, 4, RoundingMode.HALF_UP);
            BigDecimal jeiSavings = presidentAcreEligibleEmployer(payslip).multiply(ratio).setScale(2, RoundingMode.HALF_UP);
            employerCharges = employerCharges.subtract(jeiSavings).max(ZERO);
            trail.add(new FormulaLine("TAX_ZONE", "Exonération JEI charges patronales R&D (≤ 4.5 SMIC)",
                grossSalary.min(jeiCap), HUNDRED, jeiSavings, "art. 44 sexies-0 A CGI"));
            alerts.add(new ComplianceAlert("INFO", "JEI_CONDITIONS",
                "Statut JEI : requiert ≥ 15% de dépenses R&D (< 8 ans). Compatible CIR/CII (exonération IS supprimée pour créations ≥ 2024).",
                "LFI 2024 / 2026"));
        } else if (Boolean.TRUE.equals(rem.acreEligible()) && grossSalary.signum() > 0) {
            BigDecimal acreRate = acreDegressiveRate(grossSalary, rem, rules, alerts);
            if (acreRate.signum() > 0) {
                BigDecimal eligibleEmployer = presidentAcreEligibleEmployer(payslip);
                BigDecimal acreSavings = pct(eligibleEmployer, acreRate);
                employerCharges = employerCharges.subtract(acreSavings).max(ZERO);
                trail.add(new FormulaLine("ACRE", "Exonération ACRE Président SASU (dégressive 75–100% PASS)",
                    grossSalary, acreRate, acreSavings, "LFSS 2026 / Décret 2026-69"));
            }
        }
        BigDecimal netSalaryBeforeIr = grossSalary.subtract(employeeCharges).max(ZERO);
        if (grossSalary.signum() > 0) {
            trail.add(new FormulaLine("PAYROLL", "Cotisations patronales & salariales Président", grossSalary, null,
                employerCharges.add(employeeCharges).negate(), "PresidentContributions 2026"));
        }

        BigDecimal profitBeforeIs = available.subtract(grossSalary).subtract(employerCharges).max(ZERO);
        BigDecimal isProfitAfterZone = applyZoneProfitExemption(profitBeforeIs, input.effectiveTaxZone(),
            input.effectiveActivityYear(), rules, trail);
        BigDecimal isTax = computeCorporateTax(isProfitAfterZone, rules.corporateTax()).subtract(bundle.corporateTaxCredits()).max(ZERO);
        trail.add(new FormulaLine("IS", "Impôt sur les sociétés (15% / 25%)", isProfitAfterZone, null, isTax.negate(), "art. 219 CGI"));

        BigDecimal distributable = profitBeforeIs.subtract(isTax).subtract(bundle.companyNonDeductibleOutlay()).max(ZERO);
        BigDecimal dividendsGross = rem.shouldDistributeDividends() && !viaHolding ? distributable : ZERO;
        BigDecimal baseRetained = viaHolding ? holdingNetCash(distributable, opt, rules, trail) :
            (rem.shouldDistributeDividends() ? ZERO : distributable);
        BigDecimal retainedCash = applyTreasuryAndScpi(baseRetained, bundle.scpiUsufruitAnnualNet(), opt, rules, trail);

        // SELAS_IS: dividends > 10% (shareCapital + CCA) are subject to TNS social charges (art. L131-6 CSS + Cass. civ. 2e)
        SelasDividendSplit selasSplit = splitSelasDividends(status, dividendsGross, rem, rules, trail, alerts);
        BigDecimal pfuRate = effectivePfuPercent(hh, rules);
        BigDecimal ccaNet = ccaInterest.multiply(BigDecimal.ONE.subtract(pfuRate.divide(HUNDRED, 4, RoundingMode.HALF_UP)));
        BigDecimal ccaFlatTax = ccaInterest.subtract(ccaNet);

        DividendTax divTax = computeDividendTax(selasSplit.divUnder10(), netSalaryBeforeIr, hh, rem.preferBaremeForDividends(), rules, trail);
        DividendTax selasOver10Tax = computeOver10DividendTax(selasSplit.divOver10(), netSalaryBeforeIr, hh,
            rem.preferBaremeForDividends(), rules, trail);

        // Taxe PUMa (CSM): triggered if salary (incl. any CDI salary) < 20% PASS and capital income > 50% PASS
        BigDecimal capitalIncome = selasSplit.divUnder10().add(ccaInterest);
        BigDecimal combinedGrossForProtection = grossSalary.add(hh.cdiGross());
        BigDecimal pumaTax = computePuma(combinedGrossForProtection, capitalIncome, rules, trail, alerts);

        // 4 retirement quarters guard: 600 × SMIC horaire (~€7,212)
        int quarters = quartersFromBase(combinedGrossForProtection, rules);
        if (quarters < 4 && !viaHolding) {
            alerts.add(new ComplianceAlert("WARNING", "UNDER_4_RETIREMENT_QUARTERS",
                "Salaire brut inférieur à 600 × SMIC horaire (" + rules.smicHourlyGross().multiply(BigDecimal.valueOf(600)) +
                    " €) : moins de 4 trimestres retraite validés (" + quarters + "/4).", "CSS L351-2"));
        }

        // Impatriate bonus (art. 155 B CGI: 30% exempt on salary)
        BigDecimal taxableSalaryNet = Boolean.TRUE.equals(hh.impatriateRegime()) ?
            netSalaryBeforeIr.multiply(BigDecimal.ONE.subtract(rules.irScale().impatriateExemptPercent().divide(HUNDRED, 4, RoundingMode.HALF_UP))) :
            netSalaryBeforeIr;
        BigDecimal selasDivOver10Net = selasSplit.divOver10().subtract(selasSplit.tnsOnDividends())
            .subtract(selasOver10Tax.flatTaxAndPs()).max(ZERO);
        BigDecimal taxableIrBase = FrenchIrCalculator.netSalaryAfter10Percent(taxableSalaryNet, rules.irScale())
            .add(divTax.addedToBaremeIrBase())
            .add(selasOver10Tax.addedToBaremeIrBase())
            .add(bundle.companyVehicleAenTaxable())
            .add(bundle.homeRentTaxableIrBase())
            .add(bundle.trademarkRoyaltyExpense().multiply(new BigDecimal("0.66")))
            .subtract(bundle.personalIrBaseDeduction()).max(ZERO);
        BigDecimal pasBase = taxableSalaryNet.add(divTax.addedToBaremeIrBase()).add(selasOver10Tax.addedToBaremeIrBase())
            .add(bundle.companyVehicleAenTaxable()).add(bundle.homeRentTaxableIrBase());
        BigDecimal extraRfr = divTax.extraRfr().add(selasOver10Tax.extraRfr()).add(ccaInterest);
        BigDecimal pfuIrPaid = divTax.pfuIrPaid().add(selasOver10Tax.pfuIrPaid())
            .add(pct(ccaInterest, rules.flatTax().irPercent()));
        IrWithPas irPas = computeIrWithPas(
            new IrInput(taxableIrBase, pasBase, extraRfr, pfuIrPaid, bundle.personalIrTaxReduction()),
            hh, rules, trail, alerts);
        BigDecimal ir = irPas.incomeTax();

        BigDecimal flatTaxAndPs = divTax.flatTaxAndPs().add(selasOver10Tax.flatTaxAndPs())
            .add(ccaFlatTax).add(bundle.homeRentPs());
        BigDecimal dividendsNet = selasSplit.divUnder10().subtract(divTax.flatTaxAndPs()).add(selasDivOver10Net).max(ZERO);
        BigDecimal totalSocial = employerCharges.add(employeeCharges).add(selasSplit.tnsOnDividends())
            .add(bundle.companyVehicleAenSocial());
        BigDecimal homeRentNetBeforeIr = bundle.homeRentPersonalGross().subtract(bundle.homeRentPs());
        BigDecimal netCash = netSalaryBeforeIr.add(dividendsNet).add(ccaNet).add(homeRentNetBeforeIr)
            .add(bundle.trademarkNetPersonalIncome())
            .subtract(ir).subtract(pumaTax).subtract(bundle.personalCashOutlay()).max(ZERO);

        SocialProtectionScore protection = new SocialProtectionScore(quarters, BigDecimal.valueOf(quarters * 22L),
            hh.cdiGross().signum() > 0, true, pumaTax.signum() > 0, pumaTax);
        ExpensesBreakdown expBreakdown = buildExpensesBreakdown(status, input, baseOp, bundle, new BigDecimal("46"));

        return new ResultDraft(status, rules.year(), ca, operatingExpenses, totalSocial, isTax, ir, flatTaxAndPs, pumaTax,
            netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), retainedCash,
            grossSalary, netSalaryBeforeIr, dividendsGross, dividendsNet, protection, irPas.pasSummary(), expBreakdown,
            trail, alerts, bundle.deltas()).toResult();
    }

    private record SelasDividendSplit(BigDecimal divUnder10, BigDecimal divOver10, BigDecimal tnsOnDividends) {
    }

    private SelasDividendSplit splitSelasDividends(LegalStatus status, BigDecimal dividendsGross, RemunerationInput rem,
                                                   TaxYearRules rules, List<FormulaLine> trail, List<ComplianceAlert> alerts) {
        if (status != LegalStatus.SELAS_IS || dividendsGross.signum() <= 0) {
            return new SelasDividendSplit(dividendsGross, ZERO, ZERO);
        }
        BigDecimal shield = pct(nz(rem.shareCapital()).add(nz(rem.ccaBalance())), rules.flatTax().eurlDividendCapitalThresholdPercent());
        BigDecimal under10 = dividendsGross.min(shield);
        BigDecimal over10 = dividendsGross.subtract(under10).max(ZERO);
        BigDecimal tns = over10.signum() > 0 ? computeTnsWithAcre(over10, rem, rules, null, null) : ZERO;
        if (tns.signum() > 0) {
            trail.add(new FormulaLine("SOCIAL", "Cotisations TNS sur dividendes SELAS > 10% capital+CCA",
                over10, null, tns.negate(), "art. L131-6 CSS / Cass. civ. 2e"));
            alerts.add(new ComplianceAlert("WARNING", "SELAS_DIVIDEND_TNS",
                "En SELAS (profession libérale réglementée), les dividendes > 10% du capital + CCA (" + shield +
                    " €) sont assujettis aux cotisations TNS malgré le statut assimilé-salarié.",
                "art. L131-6 CSS / Cass. civ. 2e"));
        }
        return new SelasDividendSplit(under10, over10, tns);
    }

    private SimulationResult simulateSasuIr(SimulationInput input, TaxYearRules rules) {
        BigDecimal ca = input.annualRevenueHt();
        HouseholdInput hh = input.safeHousehold();
        ExpensesInput exp = input.safeExpenses();
        RemunerationInput rem = input.safeRemuneration();
        OptimizationsInput opt = input.safeOptimizations();

        List<FormulaLine> trail = new ArrayList<>();
        List<ComplianceAlert> alerts = new ArrayList<>();
        alerts.add(new ComplianceAlert("RISK", "SASU_IR_URSSAF_RISK",
            "SASU à l'IR (Option 5 ans art. 239 bis AB CGI) : pas d'IS mais forte vigilance URSSAF/requalification et exposition PUMa sans salaire.",
            "art. 239 bis AB CGI"));
        SimulatorOptimizations.Bundle bundle = SimulatorOptimizations.evaluate(LegalStatus.SASU_IR, ca, ZERO, exp, rem, opt, rules);
        trail.addAll(bundle.trail());
        alerts.addAll(bundle.alerts());

        BigDecimal statusOp = effectiveOperatingForYearAndZone(exp, LegalStatus.SASU_IR, input.effectiveActivityYear(),
            input.effectiveTaxZone(), trail);
        BigDecimal operatingExpenses = statusOp.add(bundle.deductibleCompanyExpenses());
        BigDecimal profit = ca.subtract(operatingExpenses).max(ZERO);
        BigDecimal ps = pct(profit, rules.flatTax().socialLeviesPercent());
        BigDecimal puma = computePuma(hh.cdiGross(), profit, rules, trail, alerts);
        BigDecimal taxableProfitAfterZone = applyZoneProfitExemption(profit, input.effectiveTaxZone(),
            input.effectiveActivityYear(), rules, trail);
        BigDecimal irBase = taxableProfitAfterZone.add(bundle.homeRentTaxableIrBase())
            .subtract(bundle.personalIrBaseDeduction()).max(ZERO);
        IrWithPas irPas = computeIrWithPas(irBase, profit.add(bundle.homeRentTaxableIrBase()), hh,
            bundle.personalIrTaxReduction(), rules, trail, alerts);
        BigDecimal ir = irPas.incomeTax();
        BigDecimal homeRentNetBeforeIr = bundle.homeRentPersonalGross().subtract(bundle.homeRentPs());
        BigDecimal netCash = profit.add(homeRentNetBeforeIr).subtract(ps).subtract(ir).subtract(puma)
            .subtract(bundle.companyNonDeductibleOutlay()).subtract(bundle.personalCashOutlay()).max(ZERO);
        SocialProtectionScore protection = new SocialProtectionScore(0, ZERO, false, false, puma.signum() > 0, puma);
        ExpensesBreakdown expBreakdown = buildExpensesBreakdown(LegalStatus.SASU_IR, input, statusOp, bundle, new BigDecimal("42"));

        return new ResultDraft(LegalStatus.SASU_IR, rules.year(), ca, operatingExpenses, ZERO, ZERO, ir, ps.add(bundle.homeRentPs()), puma,
            netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), ZERO,
            ZERO, ZERO, profit, profit.subtract(ps).max(ZERO), protection, irPas.pasSummary(), expBreakdown,
            trail, alerts, bundle.deltas()).toResult();
    }

    private SimulationResult simulatePortage(LegalStatus status, SimulationInput input, TaxYearRules rules) {
        BigDecimal ca = input.annualRevenueHt();
        HouseholdInput hh = input.safeHousehold();
        ExpensesInput exp = input.safeExpenses();
        RemunerationInput rem = input.safeRemuneration();
        OptimizationsInput opt = input.safeOptimizations();

        List<FormulaLine> trail = new ArrayList<>();
        List<ComplianceAlert> alerts = new ArrayList<>();
        SimulatorOptimizations.Bundle bundle = SimulatorOptimizations.evaluate(status, ca, ca.multiply(new BigDecimal("0.50")), exp, rem, opt, rules);
        trail.addAll(bundle.trail());
        alerts.addAll(bundle.alerts());

        BigDecimal feeRate = rem.portageFeeRate() == null ?
            (status == LegalStatus.CAE ? new BigDecimal("10.0") : rules.portage().defaultFeePercent()) : rem.portageFeeRate();
        BigDecimal managementFee = pct(ca, feeRate);
        if (rem.portageFeeMonthlyCap() != null && rem.portageFeeMonthlyCap().signum() > 0) {
            managementFee = managementFee.min(rem.portageFeeMonthlyCap().multiply(TWELVE));
        }
        trail.add(new FormulaLine("PORTAGE", status == LegalStatus.CAE ? "Contribution CAE" : "Frais de gestion portage",
            ca, feeRate, managementFee.negate(), "Convention portage"));

        BigDecimal statusOp = exp.effectiveOperatingTotal(status);
        if (statusOp.signum() == 0 && rem.portageExpenseShare() != null && rem.portageExpenseShare().signum() > 0) {
            BigDecimal share = rem.portageExpenseShare().min(new BigDecimal("0.30"));
            statusOp = ca.multiply(share).setScale(2, RoundingMode.HALF_UP);
            trail.add(new FormulaLine("PORTAGE", "Frais professionnels portage estimés", ca,
                share.multiply(HUNDRED), statusOp.negate(), "Forfait portage"));
        }
        BigDecimal reimbursedExpenses = statusOp.add(bundle.deductibleCompanyExpenses());
        BigDecimal availableForPayroll = ca.subtract(managementFee).subtract(reimbursedExpenses).max(ZERO);

        BigDecimal employerRate = rules.portage().employerPayrollPercent();
        BigDecimal employeeRate = rules.portage().employeePayrollPercent();
        BigDecimal grossSalary = availableForPayroll.divide(BigDecimal.ONE.add(employerRate.divide(HUNDRED, 4, RoundingMode.HALF_UP)),
            2, RoundingMode.HALF_UP);
        BigDecimal employerCharges = availableForPayroll.subtract(grossSalary).max(ZERO);
        BigDecimal employeeCharges = pct(grossSalary, employeeRate);
        BigDecimal netBeforeIr = grossSalary.subtract(employeeCharges).max(ZERO);

        trail.add(new FormulaLine("PAYROLL", "Charges patronales portage (chômage + AGIRC-ARRCO + mutuelle)", grossSalary,
            employerRate, employerCharges.negate(), "Portage salarial"));
        trail.add(new FormulaLine("PAYROLL", "Charges salariales portage", grossSalary, employeeRate, employeeCharges.negate(), "Portage salarial"));

        BigDecimal taxableIr = FrenchIrCalculator.netSalaryAfter10Percent(netBeforeIr, rules.irScale())
            .add(bundle.homeRentTaxableIrBase())
            .subtract(bundle.personalIrBaseDeduction()).max(ZERO);
        IrWithPas irPas = computeIrWithPas(taxableIr, netBeforeIr.add(bundle.homeRentTaxableIrBase()), hh,
            bundle.personalIrTaxReduction(), rules, trail, alerts);
        BigDecimal ir = irPas.incomeTax();
        BigDecimal homeRentNetBeforeIr = bundle.homeRentPersonalGross().subtract(bundle.homeRentPs());
        BigDecimal netCash = netBeforeIr.add(homeRentNetBeforeIr).subtract(ir).subtract(bundle.personalCashOutlay()).max(ZERO);

        int quarters = quartersFromBase(grossSalary, rules);
        SocialProtectionScore protection = new SocialProtectionScore(quarters, BigDecimal.valueOf(quarters * 26L), true, true, false, ZERO);
        ExpensesBreakdown expBreakdown = buildExpensesBreakdown(status, input, statusOp, bundle, new BigDecimal("52"));

        return new ResultDraft(status, rules.year(), ca, managementFee.add(reimbursedExpenses), employerCharges.add(employeeCharges),
            ZERO, ir, bundle.homeRentPs(), ZERO, netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), ZERO,
            grossSalary, netBeforeIr, ZERO, ZERO, protection, irPas.pasSummary(), expBreakdown,
            trail, alerts, bundle.deltas()).toResult();
    }

    private SimulationResult simulateCumulMicroSasu(SimulationInput input, TaxYearRules rules) {
        BigDecimal ca = input.annualRevenueHt();
        BigDecimal microSlice = ca.min(FrenchFigures.of(rules.year()).microServicesCeiling());
        BigDecimal sasuSlice = ca.subtract(microSlice).max(ZERO);
        if (sasuSlice.signum() <= 0) {
            SimulationResult microPart = simulateMicro(LegalStatus.MICRO_BNC, withRevenue(input, microSlice), rules);
            return withStatusTag(microPart, LegalStatus.CUMUL_MICRO_SASU,
                new ComplianceAlert("RISK", "CUMUL_DISTINCT_ACTIVITY",
                    "Cumul Micro-BNC + SASU : légal uniquement pour 2 activités réellement distinctes " +
                        "(codes NAF, clientèles et comptabilités séparés, sans facturation du mandat social). " +
                        "Scinder une même activité = risque majeur d'abus de droit (art. L64 LPF). " +
                        "Strictement interdit pour un gérant majoritaire d'EURL (TNS).",
                    "art. L64 LPF / URSSAF"));
        }
        // First leg (Micro): real expenses & personal IR levers are borne once by the real-regime SASU leg
        SimulationInput microInput = new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, microSlice, input.vatOptIn(),
            LegalStatus.MICRO_BNC, input.safeHousehold(), ExpensesInput.ZERO_ALL, input.safeRemuneration(),
            input.safeOptimizations().withoutPersonalLevers(), input.activityYear(), TaxZoneRegime.NONE);
        SimulationResult microPart = simulateMicro(LegalStatus.MICRO_BNC, microInput, rules);
        // Stack Micro taxable income onto the SASU leg's household IR so 0%/11% brackets & décote are never double-counted
        BigDecimal microTaxableIr = microUsedVfl(microPart) ? ZERO : microSlice.multiply(new BigDecimal("0.66")).setScale(2, RoundingMode.HALF_UP);
        SimulationInput sasuInput = new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, sasuSlice, input.vatOptIn(),
            LegalStatus.SASU_IS, input.safeHousehold().withAddedOtherIncome(microTaxableIr), input.safeExpenses(),
            input.safeRemuneration(), input.safeOptimizations(), input.activityYear(), input.taxZone());
        SimulationResult sasuPart = simulateSasuIs(LegalStatus.SASU_IS, sasuInput, rules, false);
        return mergeCumul(LegalStatus.CUMUL_MICRO_SASU, microPart, sasuPart,
            new ComplianceAlert("RISK", "CUMUL_DISTINCT_ACTIVITY",
                "Cumul Micro-BNC (" + microSlice + " €) + SASU (" + sasuSlice + " €) : " +
                    "légal uniquement pour 2 activités réellement distinctes (clientèles, codes NAF et comptabilités séparés, " +
                    "sans facturation du mandat social). Scinder une même mission/activité = abus de droit " +
                    "(art. L64 LPF, majoration jusqu'à 80 %). Strictement interdit en EURL (TNS).",
                "art. L64 LPF / URSSAF"));
    }

    private SimulationResult simulateCumulPortageMicro(SimulationInput input, TaxYearRules rules) {
        BigDecimal ca = input.annualRevenueHt();
        BigDecimal microSlice = ca.min(FrenchFigures.of(rules.year()).microServicesCeiling());
        BigDecimal portageSlice = ca.subtract(microSlice).max(ZERO);
        if (portageSlice.signum() <= 0) {
            SimulationResult microPart = simulateMicro(LegalStatus.MICRO_BNC, withRevenue(input, microSlice), rules);
            return withStatusTag(microPart, LegalStatus.CUMUL_PORTAGE_MICRO,
                new ComplianceAlert("INFO", "CUMUL_DISTINCT_ACTIVITY",
                    "Le cumul Portage + Micro exige des prestations et clients distincts.", "URSSAF"));
        }
        SimulationInput microInput = new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, microSlice, input.vatOptIn(),
            LegalStatus.MICRO_BNC, input.safeHousehold(), ExpensesInput.ZERO_ALL, input.safeRemuneration(),
            input.safeOptimizations().withoutPersonalLevers(), input.activityYear(), TaxZoneRegime.NONE);
        SimulationResult microPart = simulateMicro(LegalStatus.MICRO_BNC, microInput, rules);
        BigDecimal microTaxableIr = microUsedVfl(microPart) ? ZERO : microSlice.multiply(new BigDecimal("0.66")).setScale(2, RoundingMode.HALF_UP);
        SimulationInput portageInput = new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, portageSlice, input.vatOptIn(),
            LegalStatus.PORTAGE, input.safeHousehold().withAddedOtherIncome(microTaxableIr), input.safeExpenses(),
            input.safeRemuneration(), input.safeOptimizations(), input.activityYear(), input.taxZone());
        SimulationResult portagePart = simulatePortage(LegalStatus.PORTAGE, portageInput, rules);
        return mergeCumul(LegalStatus.CUMUL_PORTAGE_MICRO, microPart, portagePart,
            new ComplianceAlert("INFO", "CUMUL_DISTINCT_ACTIVITY",
                "Cumul Micro (" + microSlice + " €) + Portage (" + portageSlice + " €) : ouvre droits chômage ARE et épargne salariale.", "Code du travail"));
    }

    private SimulationResult simulateCumulCdiMicro(SimulationInput input, TaxYearRules rules) {
        HouseholdInput hh = input.safeHousehold();
        BigDecimal cdiGross = hh.cdiGross().signum() > 0 ? hh.cdiGross() : new BigDecimal("55000");
        BigDecimal cdiNetTaxable = FrenchIrCalculator.netSalaryAfter10Percent(
            cdiGross.multiply(new BigDecimal("0.77")).setScale(2, RoundingMode.HALF_UP), rules.irScale());
        HouseholdInput stackedHh = hh.withAddedOtherIncome(cdiNetTaxable);
        SimulationInput microInput = new SimulationInput(input.taxYear(), input.tjm(), input.billedDays(), input.forfaitRevenue(),
            input.vatOptIn(), LegalStatus.MICRO_BNC, stackedHh, input.safeExpenses(), input.safeRemuneration(),
            input.safeOptimizations(), input.activityYear(), input.taxZone());
        SimulationResult base = simulateMicro(LegalStatus.MICRO_BNC, microInput, rules);

        int cdiQuarters = quartersFromBase(cdiGross, rules);
        int combinedQuarters = Math.max(cdiQuarters, base.socialProtection().retirementQuarters());
        SocialProtectionScore prot = new SocialProtectionScore(combinedQuarters,
            BigDecimal.valueOf(combinedQuarters * 24L), true, true, false, ZERO);
        List<FormulaLine> trail = new ArrayList<>(base.formulaTrail());
        trail.addFirst(new FormulaLine("CDI", "Salaire brut CDI principal (couvre retraite/chômage/PUMa, fixe TMI)",
            cdiGross, null, ZERO, "Cumul salarié + Micro"));
        List<ComplianceAlert> alerts = new ArrayList<>(base.alerts());
        alerts.add(new ComplianceAlert("INFO", "CDI_LOYALTY_CLAUSE",
            "Cumul CDI (" + cdiGross + " € brut) + Micro : vérifiez la clause d'exclusivité et l'obligation de loyauté de votre contrat CDI.",
            "Code du travail"));
        return new SimulationResult(LegalStatus.CUMUL_CDI_MICRO, base.taxYear(), base.annualRevenueHt(), base.operatingExpenses(),
            base.socialContributions(), base.corporateTax(), base.incomeTax(), base.flatTaxAndPs(), base.pumaTax(),
            base.netImmediateCashAnnual(), base.netImmediateCashMonthly(), base.taxFreePerksAnnual(),
            base.retirementAndSavingsAnnual(), base.retainedCompanyCashAnnual(), base.totalNetWealthAnnual(),
            base.effectiveRetentionPercent(), base.cdiEquivalentGrossAnnual(), base.salaryGross(), base.salaryNetBeforeIr(),
            base.dividendsGross(), base.dividendsNet(), prot, base.pasSummary(), base.expensesBreakdown(),
            trail, alerts, base.optimizationDeltas());
    }

    private SimulationResult simulateCumulCdiSasu(SimulationInput input, TaxYearRules rules) {
        HouseholdInput hh = input.safeHousehold();
        BigDecimal cdiGross = hh.cdiGross().signum() > 0 ? hh.cdiGross() : new BigDecimal("55000");
        BigDecimal cdiNetTaxable = FrenchIrCalculator.netSalaryAfter10Percent(
            cdiGross.multiply(new BigDecimal("0.77")).setScale(2, RoundingMode.HALF_UP), rules.irScale());
        HouseholdInput stackedHh = new HouseholdInput(hh.married(), hh.children(), hh.spouseTaxableIncome(),
            hh.otherIncome().add(cdiNetTaxable), hh.impatriateRegime(), hh.customPfuRate(), hh.applyCdhr(),
            hh.microVersementLiberatoire(), hh.rfrN2(), hh.useCustomPasRate(), hh.personalPasRate(), cdiGross);
        SimulationInput sasuInput = new SimulationInput(input.taxYear(), input.tjm(), input.billedDays(), input.forfaitRevenue(),
            input.vatOptIn(), LegalStatus.SASU_IS, stackedHh, input.safeExpenses(), input.safeRemuneration(),
            input.safeOptimizations(), input.activityYear(), input.taxZone());
        SimulationResult base = simulateSasuIs(LegalStatus.SASU_IS, sasuInput, rules, false);

        List<FormulaLine> trail = new ArrayList<>(base.formulaTrail());
        trail.addFirst(new FormulaLine("CDI", "Salaire brut CDI principal (exonère Taxe PUMa & couvre 4 trimestres/chômage)",
            cdiGross, null, ZERO, "Cumul CDI + SASU"));
        List<ComplianceAlert> alerts = new ArrayList<>(base.alerts());
        alerts.add(new ComplianceAlert("INFO", "CDI_LOYALTY_CLAUSE",
            "Cumul CDI (" + cdiGross + " € brut) + SASU : salaire SASU à 0 € possible sans Taxe PUMa (vérifiez la clause d'exclusivité).",
            "Code du travail / art. L380-2 CSS"));
        return new SimulationResult(LegalStatus.CUMUL_CDI_SASU, base.taxYear(), base.annualRevenueHt(), base.operatingExpenses(),
            base.socialContributions(), base.corporateTax(), base.incomeTax(), base.flatTaxAndPs(), base.pumaTax(),
            base.netImmediateCashAnnual(), base.netImmediateCashMonthly(), base.taxFreePerksAnnual(),
            base.retirementAndSavingsAnnual(), base.retainedCompanyCashAnnual(), base.totalNetWealthAnnual(),
            base.effectiveRetentionPercent(), base.cdiEquivalentGrossAnnual(), base.salaryGross(), base.salaryNetBeforeIr(),
            base.dividendsGross(), base.dividendsNet(), base.socialProtection(), base.pasSummary(), base.expensesBreakdown(),
            trail, alerts, base.optimizationDeltas());
    }

    private static BigDecimal effectiveOperatingForYearAndZone(ExpensesInput exp, LegalStatus status, int activityYear,
                                                               TaxZoneRegime zone, List<FormulaLine> trail) {
        BigDecimal total = exp.effectiveOperatingTotal(status);
        BigDecimal cfe = exp.cfe() == null ? ZERO : exp.cfe().max(ZERO);
        if (Boolean.TRUE.equals(exp.forceStatusOverhead()) || SimulatorOptimizations.isPortageLike(status) || cfe.signum() <= 0) {
            return total;
        }
        if (activityYear == 1) {
            trail.add(new FormulaLine("CFE", "Exonération CFE Année 1 (année de création)", cfe, HUNDRED, cfe, "art. 1478 II CGI"));
            return total.subtract(cfe).max(ZERO);
        }
        if (activityYear == 2) {
            BigDecimal halfCfe = cfe.multiply(new BigDecimal("0.50")).setScale(2, RoundingMode.HALF_UP);
            trail.add(new FormulaLine("CFE", "Réduction CFE 50% Année 2", cfe, new BigDecimal("50"), halfCfe, "art. 1478 II CGI"));
            return total.subtract(halfCfe).max(ZERO);
        }
        if ((zone == TaxZoneRegime.ZFRR || zone == TaxZoneRegime.ZFU_TE || zone == TaxZoneRegime.JEI) &&
                !SimulatorOptimizations.isMicro(status) && activityYear <= 5) {
            trail.add(new FormulaLine("TAX_ZONE", "Exonération CFE communale (" + zone + ")", cfe, HUNDRED, cfe, "Zone fiscale"));
            return total.subtract(cfe).max(ZERO);
        }
        return total;
    }

    private static BigDecimal applyZoneProfitExemption(BigDecimal profit, TaxZoneRegime zone, int activityYear,
                                                       TaxYearRules rules, List<FormulaLine> trail) {
        if (profit.signum() <= 0 || zone == TaxZoneRegime.NONE || zone == TaxZoneRegime.JEI) {
            return profit;
        }
        if (zone == TaxZoneRegime.ZFRR) {
            BigDecimal pctEx = activityYear <= rules.taxZones().zfrrFullYears() ? HUNDRED :
                activityYear == 6 ? rules.taxZones().zfrrYear6Percent() :
                activityYear == 7 ? rules.taxZones().zfrrYear7Percent() :
                activityYear == 8 ? rules.taxZones().zfrrYear8Percent() : ZERO;
            if (pctEx.signum() <= 0) {
                return profit;
            }
            BigDecimal exempt = pct(profit, pctEx);
            trail.add(new FormulaLine("TAX_ZONE", "Exonération bénéfice ZFRR / ZFRR+ (Année " + activityYear + ")",
                profit, pctEx, exempt, "art. 44 quindecies A CGI"));
            return profit.subtract(exempt).max(ZERO);
        }
        // ZFU_TE: capped at 50,000 EUR annual profit (100% Y1-5, 60% Y6, 40% Y7, 20% Y8)
        BigDecimal pctEx = activityYear <= 5 ? HUNDRED :
            activityYear == 6 ? new BigDecimal("60") :
            activityYear == 7 ? new BigDecimal("40") :
            activityYear == 8 ? new BigDecimal("20") : ZERO;
        if (pctEx.signum() <= 0) {
            return profit;
        }
        BigDecimal cappedBase = profit.min(rules.taxZones().zfuAnnualProfitCap());
        BigDecimal exempt = pct(cappedBase, pctEx);
        trail.add(new FormulaLine("TAX_ZONE", "Exonération bénéfice ZFU-TE Année " + activityYear + " (plafond 50 k€)",
            cappedBase, pctEx, exempt, "art. 44 octies A CGI"));
        return profit.subtract(exempt).max(ZERO);
    }

    private static boolean microUsedVfl(SimulationResult microPart) {
        return microPart.formulaTrail().stream().anyMatch(f -> "IR".equals(f.category()) && f.label().contains("Versement libératoire"));
    }

    // -------------------------------------------------------------------------
    // Core tax & mathematical helpers
    // -------------------------------------------------------------------------

    private BigDecimal computeTnsWithAcre(BigDecimal profitBeforeTns, RemunerationInput rem, TaxYearRules rules,
                                          List<FormulaLine> trail, List<ComplianceAlert> alerts) {
        if (profitBeforeTns.signum() <= 0) {
            return ZERO;
        }
        var maybeContrib = IndependentContributions.of(profitBeforeTns);
        BigDecimal total = maybeContrib.map(IndependentContributions.Contributions::total)
            .orElseGet(() -> extrapolateTnsAbove3Pass(profitBeforeTns, rules.pass()));
        if (Boolean.TRUE.equals(rem.acreEligible())) {
            BigDecimal base = profitBeforeTns.multiply(new BigDecimal("0.74"));
            BigDecimal acreRate = acreDegressiveRate(base, rem, rules, alerts);
            if (acreRate.signum() > 0) {
                BigDecimal eligibleContrib = tnsAcreEligibleAmount(maybeContrib.orElseThrow());
                BigDecimal reduction = pct(eligibleContrib, acreRate);
                total = total.subtract(reduction).max(ZERO);
                if (trail != null) {
                    trail.add(new FormulaLine("ACRE", "Exonération ACRE TNS (dégressive 75–100% PASS)",
                        base, acreRate, reduction, "LFSS 2026 / Décret 2026-69"));
                }
            }
            if (alerts != null) {
                alerts.add(new ComplianceAlert("INFO", "ACRE_2026_DEADLINE",
                    "ACRE 2026 : dépôt obligatoire auprès de l'URSSAF dans les 60 jours suivant la création.", "LFSS 2026"));
            }
        }
        if (trail != null) {
            trail.add(new FormulaLine("SOCIAL", "Cotisations sociales TNS (SSI)", profitBeforeTns, null, total.negate(), "IndependentContributions 2026"));
        }
        return total;
    }

    /** LFSS 2026 / Décret 2026-69 ACRE curve: 25% up to 75% PASS, linearly degressive 75%–100% PASS, 0% at >= 100% PASS. */
    private static BigDecimal acreDegressiveRate(BigDecimal income, RemunerationInput rem, TaxYearRules rules,
                                                 List<ComplianceAlert> alerts) {
        BigDecimal p75 = rules.pass().multiply(rules.acreAreArce().acreIncomeCapPassShare());
        BigDecimal p100 = rules.pass().multiply(rules.acreAreArce().acreUpperExitPassShare());
        BigDecimal capPct = rem.acreRateOverride() != null ? rem.acreRateOverride() : rules.acreAreArce().acreExemptionCapPercent();
        if (income.compareTo(p100) >= 0) {
            if (alerts != null) {
                alerts.add(new ComplianceAlert("INFO", "ACRE_PASS_CLIFF",
                    "Revenu ≥ 100% PASS (" + p100.setScale(0, RoundingMode.HALF_UP) +
                        " €) : exonération ACRE réduite à 0 € (sortie de la bande dégressive 75–100% PASS).", "LFSS 2026"));
            }
            return ZERO;
        }
        if (income.compareTo(p75) <= 0) {
            return capPct;
        }
        BigDecimal span = p100.subtract(p75);
        return capPct.multiply(p100.subtract(income)).divide(span, 4, RoundingMode.HALF_UP).max(ZERO);
    }

    private static BigDecimal tnsAcreEligibleAmount(IndependentContributions.Contributions contrib) {
        return contrib.lines().stream()
            .filter(l -> l.kind() == IndependentContributions.Kind.HEALTH ||
                l.kind() == IndependentContributions.Kind.DAILY_ALLOWANCES ||
                l.kind() == IndependentContributions.Kind.BASE_PENSION ||
                l.kind() == IndependentContributions.Kind.DISABILITY ||
                l.kind() == IndependentContributions.Kind.FAMILY)
            .map(IndependentContributions.Line::amount)
            .reduce(ZERO, BigDecimal::add);
    }

    private static BigDecimal presidentAcreEligibleEmployer(PresidentContributions.Payslip payslip) {
        return payslip.lines().stream()
            .filter(l -> l.kind() == PresidentContributions.Kind.HEALTH ||
                l.kind() == PresidentContributions.Kind.FAMILY ||
                l.kind() == PresidentContributions.Kind.PENSION_UNCAPPED ||
                l.kind() == PresidentContributions.Kind.PENSION_CAPPED)
            .map(PresidentContributions.Line::employer)
            .reduce(ZERO, BigDecimal::add);
    }

    private static BigDecimal extrapolateTnsAbove3Pass(BigDecimal profit, BigDecimal pass) {
        BigDecimal base = profit.multiply(new BigDecimal("0.74"));
        BigDecimal fourPass = pass.multiply(BigDecimal.valueOf(4));
        BigDecimal health = pct(base, new BigDecimal("8.5"));
        BigDecimal daily = pct(base, new BigDecimal("0.5"));
        BigDecimal basePension = pct(pass, new BigDecimal("17.87")).add(pct(base, new BigDecimal("0.72")));
        BigDecimal suppPension = pct(pass, new BigDecimal("8.1"))
            .add(pct(base.min(fourPass).subtract(pass).max(ZERO), new BigDecimal("9.1")));
        BigDecimal disability = pct(pass, new BigDecimal("1.3"));
        BigDecimal family = pct(base, new BigDecimal("3.1"));
        BigDecimal csgCrds = pct(base, new BigDecimal("9.7"));
        BigDecimal training = pct(pass, new BigDecimal("0.25"));
        return health.add(daily).add(basePension).add(suppPension).add(disability).add(family).add(csgCrds).add(training)
            .setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal solvePresidentGross(BigDecimal budget, BigDecimal accidentRate) {
        if (budget.signum() <= 0) {
            return ZERO;
        }
        BigDecimal low = ZERO;
        BigDecimal high = budget;
        for (int i = 0; i < 20; i++) {
            BigDecimal mid = low.add(high).divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
            BigDecimal total = mid.add(PresidentContributions.of(mid, accidentRate).employer());
            if (total.compareTo(budget) <= 0) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return low;
    }

    private static BigDecimal computeCorporateTax(BigDecimal profit, TaxYearRules.CorporateTax ct) {
        if (profit.signum() <= 0) {
            return ZERO;
        }
        BigDecimal reducedSlice = profit.min(ct.reducedLimit());
        BigDecimal standardSlice = profit.subtract(ct.reducedLimit()).max(ZERO);
        return pct(reducedSlice, ct.reducedRatePercent()).add(pct(standardSlice, ct.standardRatePercent()))
            .setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal applyTreasuryAndScpi(BigDecimal baseRetained, BigDecimal scpiUsufruitNet,
                                                   OptimizationsInput opt, TaxYearRules rules, List<FormulaLine> trail) {
        BigDecimal out = baseRetained.add(scpiUsufruitNet);
        BigDecimal yieldPct = nz(opt.treasuryYieldPercent());
        if (yieldPct.signum() > 0 && baseRetained.signum() > 0) {
            BigDecimal grossYield = pct(baseRetained, yieldPct);
            BigDecimal netYield = grossYield.subtract(pct(grossYield, rules.corporateTax().reducedRatePercent())).max(ZERO);
            out = out.add(netYield);
            trail.add(new FormulaLine("TREASURY", "Placement trésorerie (CAT / Contrat de capitalisation)",
                baseRetained, yieldPct, netYield, "Rendement net après IS 15%"));
        }
        return out;
    }

    private BigDecimal holdingNetCash(BigDecimal distributable, OptimizationsInput opt, TaxYearRules rules, List<FormulaLine> trail) {
        boolean integration = Boolean.TRUE.equals(opt.holdingIntegrationFiscale());
        BigDecimal qpfcPct = integration ? rules.holding().integrationFiscaleQpfcPercent() : rules.holding().mereFilleQpfcPercent();
        BigDecimal qpfcTax = computeCorporateTax(pct(distributable, qpfcPct), rules.corporateTax());
        BigDecimal overhead = nz(opt.holdingOverheadAnnual()).signum() > 0 ? nz(opt.holdingOverheadAnnual()) : new BigDecimal("2500");
        BigDecimal net = distributable.subtract(qpfcTax).subtract(overhead).max(ZERO);
        trail.add(new FormulaLine("HOLDING", "Remontée Holding (QPFC " + qpfcPct + "% + frais)", distributable, qpfcPct,
            qpfcTax.add(overhead).negate(), integration ? "art. 223 A CGI" : "art. 145 & 216 CGI"));
        return net;
    }

    private record DividendTax(BigDecimal flatTaxAndPs, BigDecimal pfuIrPaid, BigDecimal addedToBaremeIrBase,
                               BigDecimal extraRfr, boolean usedBareme) {
        static final DividendTax NONE = new DividendTax(ZERO, ZERO, ZERO, ZERO, false);
    }

    private DividendTax computeDividendTax(BigDecimal dividends, BigDecimal otherNetSalary, HouseholdInput hh,
                                           Boolean preferBareme, TaxYearRules rules, List<FormulaLine> trail) {
        if (dividends.signum() <= 0) {
            return DividendTax.NONE;
        }
        BigDecimal pfuPct = effectivePfuPercent(hh, rules);
        BigDecimal pfuTotal = pct(dividends, pfuPct);
        BigDecimal psOnly = pct(dividends, rules.flatTax().socialLeviesPercent());
        BigDecimal pfuIrOnly = pfuTotal.subtract(psOnly).max(ZERO);
        BigDecimal baremeBase = dividends.multiply(BigDecimal.ONE.subtract(rules.flatTax().dividendBaremeAbatementPercent()
            .divide(HUNDRED, 4, RoundingMode.HALF_UP))).subtract(pct(dividends, rules.flatTax().csgDeductiblePercent())).max(ZERO);
        BigDecimal salBase = FrenchIrCalculator.netSalaryAfter10Percent(otherNetSalary, rules.irScale())
            .add(hh.spouseIncome()).add(hh.otherIncome());
        BigDecimal baremeIr = FrenchIrCalculator.compute(salBase.add(baremeBase), hh.isMarried(), hh.childCount(),
            salBase.add(dividends), false, rules.irScale()).total()
            .subtract(FrenchIrCalculator.compute(salBase, hh.isMarried(), hh.childCount(), salBase, false, rules.irScale()).total()).max(ZERO);
        BigDecimal baremeTotal = psOnly.add(baremeIr);

        boolean chooseBareme = Boolean.TRUE.equals(preferBareme) || (preferBareme == null && baremeTotal.compareTo(pfuTotal) < 0);
        if (chooseBareme) {
            trail.add(new FormulaLine("DIVIDENDS", "Dividendes au Barème progressif (abatt. 40% + PS " + rules.flatTax().socialLeviesPercent() + "%)",
                dividends, rules.flatTax().socialLeviesPercent(), psOnly.negate(), "art. 158 CGI"));
            return new DividendTax(psOnly, ZERO, baremeBase, dividends.subtract(baremeBase).max(ZERO), true);
        }
        trail.add(new FormulaLine("DIVIDENDS", "PFU sur dividendes (" + pfuPct + "%)", dividends, pfuPct, pfuTotal.negate(), "LFSS " + rules.year()));
        return new DividendTax(pfuTotal, pfuIrOnly, ZERO, dividends, false);
    }

    /**
     * Dividends above 10% (capital + CCA) for TNS / SELAS managers pay TNS social contributions instead of 18.6% PS,
     * but remain RCM for Income Tax: taxed either at 12.8% PFU IR or at 60% Barème IR (40% abatement, art. 158-3-2° CGI).
     */
    private DividendTax computeOver10DividendTax(BigDecimal divOver10, BigDecimal otherNetSalary, HouseholdInput hh,
                                                 Boolean preferBareme, TaxYearRules rules, List<FormulaLine> trail) {
        if (divOver10.signum() <= 0) {
            return DividendTax.NONE;
        }
        BigDecimal pfuIrPct = rules.flatTax().irPercent();
        BigDecimal pfuIr = pct(divOver10, pfuIrPct);
        BigDecimal baremeBase = divOver10.multiply(BigDecimal.ONE.subtract(rules.flatTax().dividendBaremeAbatementPercent()
            .divide(HUNDRED, 4, RoundingMode.HALF_UP))).max(ZERO);
        BigDecimal salBase = FrenchIrCalculator.netSalaryAfter10Percent(otherNetSalary, rules.irScale())
            .add(hh.spouseIncome()).add(hh.otherIncome());
        BigDecimal baremeIr = FrenchIrCalculator.compute(salBase.add(baremeBase), hh.isMarried(), hh.childCount(),
            salBase.add(divOver10), false, rules.irScale()).total()
            .subtract(FrenchIrCalculator.compute(salBase, hh.isMarried(), hh.childCount(), salBase, false, rules.irScale()).total()).max(ZERO);

        boolean chooseBareme = Boolean.TRUE.equals(preferBareme) || (preferBareme == null && baremeIr.compareTo(pfuIr) < 0);
        if (chooseBareme) {
            trail.add(new FormulaLine("DIVIDENDS", "IR sur dividendes > 10% au Barème (abatt. 40%)",
                divOver10, rules.flatTax().dividendBaremeAbatementPercent(), baremeIr.negate(), "art. 158-3-2° CGI"));
            return new DividendTax(ZERO, ZERO, baremeBase, divOver10.subtract(baremeBase).max(ZERO), true);
        }
        trail.add(new FormulaLine("DIVIDENDS", "IR forfaitaire PFU sur dividendes > 10% (" + pfuIrPct + "%)",
            divOver10, pfuIrPct, pfuIr.negate(), "art. 200 A CGI"));
        return new DividendTax(pfuIr, pfuIr, ZERO, divOver10, false);
    }

    private BigDecimal computePuma(BigDecimal grossSalary, BigDecimal capitalIncome, TaxYearRules rules,
                                   List<FormulaLine> trail, List<ComplianceAlert> alerts) {
        BigDecimal salaryFloor = rules.pass().multiply(rules.puma().salaryExemptionPassShare());
        BigDecimal capitalTrigger = rules.pass().multiply(rules.puma().capitalTriggerPassShare());
        if (grossSalary.compareTo(salaryFloor) >= 0 || capitalIncome.compareTo(capitalTrigger) <= 0) {
            return ZERO;
        }
        BigDecimal cappedCapital = capitalIncome.subtract(capitalTrigger).min(rules.pass().multiply(rules.puma().maxBasePassMultiple()));
        BigDecimal coefficient = BigDecimal.ONE.subtract(grossSalary.divide(salaryFloor, 4, RoundingMode.HALF_UP)).max(ZERO);
        BigDecimal puma = pct(cappedCapital.multiply(coefficient), rules.puma().ratePercent());
        if (puma.signum() > 0) {
            trail.add(new FormulaLine("PUMA", "Cotisation Subsidiaire Maladie (Taxe PUMa 6.5%)", cappedCapital,
                rules.puma().ratePercent(), puma.negate(), "art. L380-2 CSS"));
            alerts.add(new ComplianceAlert("WARNING", "PUMA_TRIGGERED",
                "Taxe PUMa déclenchée (" + puma + " €) : salaire brut < 20% PASS (" + salaryFloor + " €) avec revenus du capital > 50% PASS.",
                "art. L380-2 CSS"));
        }
        return puma;
    }

    private record IrWithPas(BigDecimal incomeTax, PasSummary pasSummary) {
    }

    private record IrInput(BigDecimal workspaceTaxable, BigDecimal pasBase, BigDecimal extraRfr,
                           BigDecimal pfuIrPaid, BigDecimal irReduction) {
    }

    private IrWithPas computeIrWithPas(BigDecimal workspaceTaxable, BigDecimal pasBase, HouseholdInput hh,
                                       BigDecimal irReduction, TaxYearRules rules, List<FormulaLine> trail,
                                       List<ComplianceAlert> alerts) {
        return computeIrWithPas(new IrInput(workspaceTaxable, pasBase, ZERO, ZERO, irReduction), hh, rules, trail, alerts);
    }

    private IrWithPas computeIrWithPas(IrInput in, HouseholdInput hh, TaxYearRules rules,
                                       List<FormulaLine> trail, List<ComplianceAlert> alerts) {
        BigDecimal safePasBase = in.pasBase().max(ZERO);
        if (Boolean.TRUE.equals(hh.useCustomPasRate()) && hh.personalPasRate() != null) {
            BigDecimal rate = hh.personalPasRate().max(ZERO).min(new BigDecimal("45"));
            BigDecimal netIr = pct(safePasBase, rate).subtract(in.irReduction()).max(ZERO);
            BigDecimal effRate = safePasBase.signum() > 0 ?
                netIr.multiply(HUNDRED).divide(safePasBase, 1, RoundingMode.HALF_UP) : ZERO;
            trail.add(new FormulaLine("IR", "Impôt sur le revenu au taux PAS direct (" + rate + "%)",
                safePasBase, rate, netIr.negate(), "Taux PAS impots.gouv.fr"));
            return new IrWithPas(netIr, new PasSummary(effRate, rate, netIr, netIr, ZERO, true));
        }
        BigDecimal netIr = incrementalIr(in.workspaceTaxable(), in.extraRfr(), in.pfuIrPaid(), hh, in.irReduction(), rules, trail);
        BigDecimal effRate = safePasBase.signum() > 0 ?
            netIr.multiply(HUNDRED).divide(safePasBase, 1, RoundingMode.HALF_UP) : ZERO;
        if (hh.personalPasRate() != null && hh.personalPasRate().signum() >= 0) {
            BigDecimal appliedPas = hh.personalPasRate().min(new BigDecimal("45"));
            BigDecimal withheld = pct(safePasBase, appliedPas);
            BigDecimal reg = netIr.subtract(withheld).setScale(2, RoundingMode.HALF_UP);
            if (reg.compareTo(new BigDecimal("2000")) > 0) {
                alerts.add(new ComplianceAlert("WARNING", "PAS_UNDER_WITHHELD",
                    "Régularisation IR estimée en sept. N+1 : +" + reg + " € à payer (taux PAS " + appliedPas +
                        "% vs taux réel " + effRate + "%).", "impots.gouv.fr"));
            } else if (reg.compareTo(new BigDecimal("-1000")) < 0) {
                alerts.add(new ComplianceAlert("INFO", "PAS_OVER_WITHHELD",
                    "Trop-perçu PAS estimé : " + reg.abs() + " € remboursés en été N+1 (modulation à la baisse possible).",
                    "impots.gouv.fr"));
            }
            return new IrWithPas(netIr, new PasSummary(effRate, appliedPas, withheld, netIr, reg, false));
        }
        return new IrWithPas(netIr, new PasSummary(effRate, effRate, netIr, netIr, ZERO, false));
    }

    private static ExpensesBreakdown buildExpensesBreakdown(LegalStatus status, SimulationInput input, BigDecimal statusOp,
                                                            SimulatorOptimizations.Bundle bundle, BigDecimal approxMarginalPct) {
        ExpensesInput exp = input.safeExpenses();
        BigDecimal hwAmort = exp.annualHardwareAmortization();
        BigDecimal taxFreeReimb = bundle.ikAmount().add(bundle.grandDeplacementAmount()).add(bundle.homeOfficeUtilities());
        BigDecimal totalDeductible = SimulatorOptimizations.isMicro(status) ?
            ZERO : statusOp.add(bundle.deductibleCompanyExpenses());
        BigDecimal potentialVat = exp.potentialVatAnnual(status);
        boolean vatOptIn = Boolean.TRUE.equals(input.vatOptIn());
        BigDecimal recoverableVat = vatOptIn ? potentialVat : ZERO;
        BigDecimal lostVat = vatOptIn ? ZERO : potentialVat;
        BigDecimal estTaxSavings = SimulatorOptimizations.isMicro(status) ?
            ZERO : pct(totalDeductible, approxMarginalPct);
        BigDecimal realOutlay = statusOp.add(bundle.soloMealsDeductible()).add(lostVat);
        BigDecimal realNetCost = realOutlay.subtract(estTaxSavings).max(ZERO).setScale(2, RoundingMode.HALF_UP);
        BigDecimal fundedPct = totalDeductible.signum() > 0 ?
            estTaxSavings.multiply(HUNDRED).divide(totalDeductible, 1, RoundingMode.HALF_UP).min(HUNDRED) : ZERO;
        return new ExpensesBreakdown(statusOp.setScale(2, RoundingMode.HALF_UP), totalDeductible.setScale(2, RoundingMode.HALF_UP),
            hwAmort.setScale(2, RoundingMode.HALF_UP), bundle.soloMealsDeductible().setScale(2, RoundingMode.HALF_UP),
            bundle.ikAmount().setScale(2, RoundingMode.HALF_UP), bundle.grandDeplacementAmount().setScale(2, RoundingMode.HALF_UP),
            bundle.homeOfficeUtilities().setScale(2, RoundingMode.HALF_UP), taxFreeReimb.setScale(2, RoundingMode.HALF_UP),
            recoverableVat, lostVat, estTaxSavings, realNetCost, fundedPct);
    }

    private BigDecimal incrementalIr(BigDecimal workspaceTaxable, BigDecimal extraRfr, BigDecimal pfuIrPaid,
                                     HouseholdInput hh, BigDecimal irReduction, TaxYearRules rules, List<FormulaLine> trail) {
        BigDecimal baseOther = hh.spouseIncome().add(hh.otherIncome());
        BigDecimal totalRfr = workspaceTaxable.add(baseOther).add(extraRfr == null ? ZERO : extraRfr.max(ZERO));
        FrenchIrCalculator.IrResult full = FrenchIrCalculator.compute(workspaceTaxable.add(baseOther), hh.isMarried(), hh.childCount(),
            totalRfr, pfuIrPaid, Boolean.TRUE.equals(hh.applyCdhr()), rules.irScale());
        BigDecimal baseTax = baseOther.signum() > 0 ?
            FrenchIrCalculator.compute(baseOther, hh.isMarried(), hh.childCount(), baseOther, false, rules.irScale()).total() : ZERO;
        BigDecimal netIr = full.total().subtract(baseTax).subtract(irReduction).max(ZERO);
        trail.add(new FormulaLine("IR", "Impôt sur le revenu foyer (TMI " + full.marginalRatePercent() + "%)",
            workspaceTaxable, full.marginalRatePercent(), netIr.negate(), "Barème IR " + rules.year()));
        return netIr;
    }

    private static BigDecimal effectivePfuPercent(HouseholdInput hh, TaxYearRules rules) {
        return hh.customPfuRate() != null && hh.customPfuRate().signum() >= 0 ? hh.customPfuRate() : rules.flatTax().totalPfuPercent();
    }

    private static int quartersFromBase(BigDecimal base, TaxYearRules rules) {
        if (base.signum() <= 0) {
            return 0;
        }
        BigDecimal oneQuarter = rules.smicHourlyGross().multiply(BigDecimal.valueOf(150));
        return Math.min(4, base.divide(oneQuarter, 0, RoundingMode.DOWN).intValue());
    }

    private record ResultDraft(
            LegalStatus status, int year, BigDecimal ca, BigDecimal expenses, BigDecimal social, BigDecimal isTax,
            BigDecimal ir, BigDecimal flatTaxPs, BigDecimal puma, BigDecimal netCash, BigDecimal perks,
            BigDecimal savings, BigDecimal retained, BigDecimal salaryGross, BigDecimal salaryNetBeforeIr,
            BigDecimal divGross, BigDecimal divNet, SocialProtectionScore protection,
            PasSummary pasSummary, ExpensesBreakdown expensesBreakdown,
            List<FormulaLine> trail, List<ComplianceAlert> alerts, List<SimulatorDtos.OptimizationDelta> deltas) {
        SimulationResult toResult() {
            BigDecimal monthly = netCash.divide(TWELVE, 2, RoundingMode.HALF_UP);
            BigDecimal totalWealth = netCash.add(perks).add(savings).add(retained).setScale(2, RoundingMode.HALF_UP);
            BigDecimal retentionPct = ca.signum() > 0 ?
                totalWealth.multiply(HUNDRED).divide(ca, 1, RoundingMode.HALF_UP) : ZERO;
            BigDecimal cdiEquiv = netCash.add(perks).add(savings)
                .divide(new BigDecimal("0.64"), 0, RoundingMode.HALF_UP);
            return new SimulationResult(status, year, ca.setScale(2, RoundingMode.HALF_UP), expenses.setScale(2, RoundingMode.HALF_UP),
                social.setScale(2, RoundingMode.HALF_UP), isTax.setScale(2, RoundingMode.HALF_UP), ir.setScale(2, RoundingMode.HALF_UP),
                flatTaxPs.setScale(2, RoundingMode.HALF_UP), puma.setScale(2, RoundingMode.HALF_UP),
                netCash.setScale(2, RoundingMode.HALF_UP), monthly, perks.setScale(2, RoundingMode.HALF_UP),
                savings.setScale(2, RoundingMode.HALF_UP), retained.setScale(2, RoundingMode.HALF_UP), totalWealth,
                retentionPct, cdiEquiv, salaryGross.setScale(2, RoundingMode.HALF_UP), salaryNetBeforeIr.setScale(2, RoundingMode.HALF_UP),
                divGross.setScale(2, RoundingMode.HALF_UP), divNet.setScale(2, RoundingMode.HALF_UP), protection,
                pasSummary, expensesBreakdown, trail, alerts, deltas);
        }
    }

    private static SimulationResult mergeCumul(LegalStatus status, SimulationResult a, SimulationResult b, ComplianceAlert alert) {
        List<FormulaLine> trail = new ArrayList<>(a.formulaTrail());
        trail.addAll(b.formulaTrail());
        List<ComplianceAlert> alerts = new ArrayList<>(a.alerts());
        alerts.addAll(b.alerts());
        alerts.add(alert);
        List<SimulatorDtos.OptimizationDelta> deltas = new ArrayList<>(a.optimizationDeltas());
        deltas.addAll(b.optimizationDeltas());
        SocialProtectionScore prot = new SocialProtectionScore(
            Math.min(4, a.socialProtection().retirementQuarters() + b.socialProtection().retirementQuarters()),
            a.socialProtection().estimatedAnnualPensionPoints().add(b.socialProtection().estimatedAnnualPensionPoints()),
            b.socialProtection().unemploymentCovered(),
            a.socialProtection().dailyAllowancesCovered(),
            b.socialProtection().pumaTriggered(),
            a.socialProtection().pumaAmount().add(b.socialProtection().pumaAmount()));
        BigDecimal totalIr = a.incomeTax().add(b.incomeTax());
        BigDecimal totalWithheld = a.pasSummary().pasWithheldAnnual().add(b.pasSummary().pasWithheldAnnual());
        BigDecimal totalReg = a.pasSummary().estimatedPasRegularization().add(b.pasSummary().estimatedPasRegularization());
        BigDecimal totalCa = a.annualRevenueHt().add(b.annualRevenueHt());
        BigDecimal effRate = totalIr.multiply(HUNDRED).divide(totalCa, 1, RoundingMode.HALF_UP);
        PasSummary mergedPas = new PasSummary(effRate, b.pasSummary().appliedPasRatePercent(),
            totalWithheld, totalIr, totalReg, b.pasSummary().customPasMode());
        return new ResultDraft(status, a.taxYear(), totalCa,
            a.operatingExpenses().add(b.operatingExpenses()), a.socialContributions().add(b.socialContributions()),
            a.corporateTax().add(b.corporateTax()), totalIr,
            a.flatTaxAndPs().add(b.flatTaxAndPs()), a.pumaTax().add(b.pumaTax()),
            a.netImmediateCashAnnual().add(b.netImmediateCashAnnual()), a.taxFreePerksAnnual().add(b.taxFreePerksAnnual()),
            a.retirementAndSavingsAnnual().add(b.retirementAndSavingsAnnual()), a.retainedCompanyCashAnnual().add(b.retainedCompanyCashAnnual()),
            a.salaryGross().add(b.salaryGross()), a.salaryNetBeforeIr().add(b.salaryNetBeforeIr()),
            a.dividendsGross().add(b.dividendsGross()), a.dividendsNet().add(b.dividendsNet()), prot,
            mergedPas, b.expensesBreakdown(), trail, alerts, deltas).toResult();
    }

    private static SimulationResult withStatusTag(SimulationResult base, LegalStatus status, ComplianceAlert alert) {
        List<ComplianceAlert> alerts = new ArrayList<>(base.alerts());
        alerts.add(alert);
        return new SimulationResult(status, base.taxYear(), base.annualRevenueHt(), base.operatingExpenses(),
            base.socialContributions(), base.corporateTax(), base.incomeTax(), base.flatTaxAndPs(), base.pumaTax(),
            base.netImmediateCashAnnual(), base.netImmediateCashMonthly(), base.taxFreePerksAnnual(),
            base.retirementAndSavingsAnnual(), base.retainedCompanyCashAnnual(), base.totalNetWealthAnnual(),
            base.effectiveRetentionPercent(), base.cdiEquivalentGrossAnnual(), base.salaryGross(), base.salaryNetBeforeIr(),
            base.dividendsGross(), base.dividendsNet(), base.socialProtection(), base.pasSummary(), base.expensesBreakdown(),
            base.formulaTrail(), alerts, base.optimizationDeltas());
    }

    private static BigDecimal score(SimulationResult res, OptimizationObjective obj) {
        return switch (obj) {
            case MAX_NET_CASH, MAX_NET_SAFE_PROTECTION -> res.netImmediateCashAnnual();
            case MAX_TOTAL_WEALTH, MAX_NET_UNDER_ARE -> res.totalNetWealthAnnual();
        };
    }

    private static SimulationInput withStatus(SimulationInput input, LegalStatus status) {
        return new SimulationInput(input.taxYear(), input.tjm(), input.billedDays(), input.forfaitRevenue(),
            input.vatOptIn(), status, input.safeHousehold(), input.safeExpenses(), input.safeRemuneration(),
            input.safeOptimizations(), input.activityYear(), input.taxZone());
    }

    private static SimulationInput withStatusAndTjm(SimulationInput input, LegalStatus status, BigDecimal tjm, int days) {
        return new SimulationInput(input.taxYear(), tjm, days, BigDecimal.ZERO, input.vatOptIn(), status,
            input.safeHousehold(), input.safeExpenses(), input.safeRemuneration(), input.safeOptimizations(),
            input.activityYear(), input.taxZone());
    }

    private static SimulationInput withRevenue(SimulationInput input, BigDecimal annualCa) {
        return new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, annualCa, input.vatOptIn(), input.status(),
            input.safeHousehold(), input.safeExpenses(), input.safeRemuneration(), input.safeOptimizations(),
            input.activityYear(), input.taxZone());
    }

    private static SimulationInput withRemuneration(SimulationInput input, BigDecimal salaryShare, boolean bareme) {
        RemunerationInput rem = input.safeRemuneration();
        RemunerationInput next = new RemunerationInput(salaryShare, rem.distributeDividends(), bareme, rem.shareCapital(),
            rem.ccaBalance(), rem.ccaInterestRate(), rem.accidentWorkRate(), rem.portageFeeRate(), rem.portageFeeMonthlyCap(),
            rem.portageExpenseShare(), rem.acreEligible(), rem.acreRateOverride(), rem.areDailyAmount(), rem.areRemainingDays(),
            rem.areMode(), rem.hasEmployee(), rem.employeeAnnualGross());
        return new SimulationInput(input.taxYear(), input.tjm(), input.billedDays(), input.forfaitRevenue(),
            input.vatOptIn(), input.status(), input.safeHousehold(), input.safeExpenses(), next, input.safeOptimizations(),
            input.activityYear(), input.taxZone());
    }

    private static SimulationInput withEmployee(SimulationInput input, boolean hasEmployee, BigDecimal empGross) {
        RemunerationInput rem = input.safeRemuneration();
        RemunerationInput next = new RemunerationInput(rem.salaryShare(), rem.distributeDividends(), rem.preferBaremeForDividends(),
            rem.shareCapital(), rem.ccaBalance(), rem.ccaInterestRate(), rem.accidentWorkRate(), rem.portageFeeRate(),
            rem.portageFeeMonthlyCap(), rem.portageExpenseShare(), rem.acreEligible(), rem.acreRateOverride(),
            rem.areDailyAmount(), rem.areRemainingDays(), rem.areMode(), hasEmployee, empGross);
        return new SimulationInput(input.taxYear(), input.tjm(), input.billedDays(), input.forfaitRevenue(),
            input.vatOptIn(), input.status(), input.safeHousehold(), input.safeExpenses(), next, input.safeOptimizations(),
            input.activityYear(), input.taxZone());
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v.max(ZERO);
    }

    private static BigDecimal pct(BigDecimal base, BigDecimal ratePercent) {
        return base.multiply(ratePercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }
}
