package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.MicroActivity;
import dev.swirlit.indezy.simulator.SimulatorDtos.AreArceComparison;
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
import dev.swirlit.indezy.tax.FrenchFigures;
import dev.swirlit.indezy.tax.FrenchIrCalculator;
import dev.swirlit.indezy.tax.TaxParametersRegistry;
import dev.swirlit.indezy.tax.TaxYearRules;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static dev.swirlit.indezy.simulator.SimulatorTaxMath.applyZoneProfitExemption;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.computeTnsWithAcre;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.effectiveOperatingForYearAndZone;

/**
 * Pure deterministic French freelance financial, legal-status and fiscal-optimization calculation engine.
 * Side-effect-free, uses {@link BigDecimal} throughout, and builds a full line-item {@link FormulaLine} audit trail
 * and {@link ComplianceAlert} list for every status.
 */
@Service
public class SimulatorEngine {

    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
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
            case EI_IS, EURL_IS, SELARL_IS -> SimulatorCompanyRegimes.simulateEurlIs(this, status, input, rules, false);
            case EURL_IR -> SimulatorCompanyRegimes.simulateEurlIr(this, input, rules);
            case SARL_MINORITAIRE, SASU_IS, SELAS_IS -> SimulatorCompanyRegimes.simulateSasuIs(this, status, input, rules, false);
            case SASU_IR -> SimulatorCompanyRegimes.simulateSasuIr(this, input, rules);
            case PORTAGE, CAE -> simulatePortage(status, input, rules);
            case CUMUL_MICRO_SASU -> SimulatorCumulRegimes.simulateCumulMicroSasu(this, input, rules);
            case CUMUL_PORTAGE_MICRO -> SimulatorCumulRegimes.simulateCumulPortageMicro(this, input, rules);
            case CUMUL_CDI_MICRO -> SimulatorCumulRegimes.simulateCumulCdiMicro(this, input, rules);
            case CUMUL_CDI_SASU -> SimulatorCumulRegimes.simulateCumulCdiSasu(this, input, rules);
            case HOLDING_SASU_IS -> SimulatorCompanyRegimes.simulateSasuIs(this, status, input, rules, true);
            case HOLDING_EURL_IS -> SimulatorCompanyRegimes.simulateEurlIs(this, status, input, rules, true);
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
        return SimulatorProjections.compareAreArce(this, input, horizonMonths);
    }

    /** Evaluates 1-employee (e.g., part-time spouse at SMIC with Fillon reduction) net ROI vs unlocked perks/savings. */
    public StaffRoiResult evaluateStaffRoi(SimulationInput input) {
        return SimulatorProjections.evaluateStaffRoi(this, input);
    }

    /** Evaluates Holding (Mère-Fille 5% QPFC vs Intégration Fiscale 1% QPFC) + SCI IS/IR projection & break-even. */
    public HoldingProjection evaluateHolding(SimulationInput input) {
        return SimulatorProjections.evaluateHolding(this, input);
    }

    /** Multi-year (3–10 years) status trajectory projection. */
    public MultiYearProjection projectMultiYear(SimulationInput baseInput, List<MultiYearStep> steps) {
        return SimulatorProjections.projectMultiYear(this, baseInput, steps);
    }

    // -------------------------------------------------------------------------
    // Per-status deterministic calculators
    // -------------------------------------------------------------------------

    SimulationResult simulateMicro(LegalStatus status, SimulationInput input, TaxYearRules rules) {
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

    SimulationResult simulateEiIr(SimulationInput input, TaxYearRules rules) {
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

    SimulationResult simulatePortage(LegalStatus status, SimulationInput input, TaxYearRules rules) {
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

    BigDecimal computePuma(BigDecimal grossSalary, BigDecimal capitalIncome, TaxYearRules rules,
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

    record IrWithPas(BigDecimal incomeTax, PasSummary pasSummary) {
    }

    record IrInput(BigDecimal workspaceTaxable, BigDecimal pasBase, BigDecimal extraRfr,
                   BigDecimal pfuIrPaid, BigDecimal irReduction) {
    }

    IrWithPas computeIrWithPas(BigDecimal workspaceTaxable, BigDecimal pasBase, HouseholdInput hh,
                               BigDecimal irReduction, TaxYearRules rules, List<FormulaLine> trail,
                               List<ComplianceAlert> alerts) {
        return computeIrWithPas(new IrInput(workspaceTaxable, pasBase, ZERO, ZERO, irReduction), hh, rules, trail, alerts);
    }

    IrWithPas computeIrWithPas(IrInput in, HouseholdInput hh, TaxYearRules rules,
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

    static ExpensesBreakdown buildExpensesBreakdown(LegalStatus status, SimulationInput input, BigDecimal statusOp,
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

    static BigDecimal effectivePfuPercent(HouseholdInput hh, TaxYearRules rules) {
        return hh.customPfuRate() != null && hh.customPfuRate().signum() >= 0 ? hh.customPfuRate() : rules.flatTax().totalPfuPercent();
    }

    static int quartersFromBase(BigDecimal base, TaxYearRules rules) {
        if (base.signum() <= 0) {
            return 0;
        }
        BigDecimal oneQuarter = rules.smicHourlyGross().multiply(BigDecimal.valueOf(150));
        return Math.min(4, base.divide(oneQuarter, 0, RoundingMode.DOWN).intValue());
    }

    record ResultDraft(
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

    private static BigDecimal score(SimulationResult res, OptimizationObjective obj) {
        return switch (obj) {
            case MAX_NET_CASH, MAX_NET_SAFE_PROTECTION -> res.netImmediateCashAnnual();
            case MAX_TOTAL_WEALTH, MAX_NET_UNDER_ARE -> res.totalNetWealthAnnual();
        };
    }

    static SimulationInput withStatus(SimulationInput input, LegalStatus status) {
        return new SimulationInput(input.taxYear(), input.tjm(), input.billedDays(), input.forfaitRevenue(),
            input.vatOptIn(), status, input.safeHousehold(), input.safeExpenses(), input.safeRemuneration(),
            input.safeOptimizations(), input.activityYear(), input.taxZone());
    }

    private static SimulationInput withStatusAndTjm(SimulationInput input, LegalStatus status, BigDecimal tjm, int days) {
        return new SimulationInput(input.taxYear(), tjm, days, BigDecimal.ZERO, input.vatOptIn(), status,
            input.safeHousehold(), input.safeExpenses(), input.safeRemuneration(), input.safeOptimizations(),
            input.activityYear(), input.taxZone());
    }

    static SimulationInput withRemuneration(SimulationInput input, BigDecimal salaryShare, boolean bareme) {
        RemunerationInput rem = input.safeRemuneration();
        RemunerationInput next = new RemunerationInput(salaryShare, rem.distributeDividends(), bareme, rem.shareCapital(),
            rem.ccaBalance(), rem.ccaInterestRate(), rem.accidentWorkRate(), rem.portageFeeRate(), rem.portageFeeMonthlyCap(),
            rem.portageExpenseShare(), rem.acreEligible(), rem.acreRateOverride(), rem.areDailyAmount(), rem.areRemainingDays(),
            rem.areMode(), rem.hasEmployee(), rem.employeeAnnualGross());
        return new SimulationInput(input.taxYear(), input.tjm(), input.billedDays(), input.forfaitRevenue(),
            input.vatOptIn(), input.status(), input.safeHousehold(), input.safeExpenses(), next, input.safeOptimizations(),
            input.activityYear(), input.taxZone());
    }

    static SimulationInput withEmployee(SimulationInput input, boolean hasEmployee, BigDecimal empGross) {
        RemunerationInput rem = input.safeRemuneration();
        RemunerationInput next = new RemunerationInput(rem.salaryShare(), rem.distributeDividends(), rem.preferBaremeForDividends(),
            rem.shareCapital(), rem.ccaBalance(), rem.ccaInterestRate(), rem.accidentWorkRate(), rem.portageFeeRate(),
            rem.portageFeeMonthlyCap(), rem.portageExpenseShare(), rem.acreEligible(), rem.acreRateOverride(),
            rem.areDailyAmount(), rem.areRemainingDays(), rem.areMode(), hasEmployee, empGross);
        return new SimulationInput(input.taxYear(), input.tjm(), input.billedDays(), input.forfaitRevenue(),
            input.vatOptIn(), input.status(), input.safeHousehold(), input.safeExpenses(), next, input.safeOptimizations(),
            input.activityYear(), input.taxZone());
    }

    static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v.max(ZERO);
    }

    static BigDecimal pct(BigDecimal base, BigDecimal ratePercent) {
        return base.multiply(ratePercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }
}
