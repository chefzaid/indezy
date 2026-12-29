package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.simulator.SimulatorDtos.AreArceComparison;
import dev.swirlit.indezy.simulator.SimulatorDtos.AreMode;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.HoldingProjection;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.MultiYearProjection;
import dev.swirlit.indezy.simulator.SimulatorDtos.MultiYearStep;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.StaffRoiResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.YearProjection;
import dev.swirlit.indezy.tax.FrenchIrCalculator;
import dev.swirlit.indezy.tax.TaxParametersRegistry;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import static dev.swirlit.indezy.simulator.SimulatorTaxMath.computeCorporateTax;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.nz;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.pct;

/**
 * Multi-scenario projections extracted from {@link SimulatorEngine}: ARE vs ARCE comparison, 1-employee staff ROI,
 * Holding + SCI IS/IR projection, and 3–10 year status trajectories.
 */
final class SimulatorProjections {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private SimulatorProjections() {
    }

    static AreArceComparison compareAreArce(SimulatorEngine engine, SimulationInput input, int horizonMonths) {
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
            maintienAreGross = dailyAre.multiply(BigDecimal.valueOf(activeDaysInHorizon));
            SimulationResult zeroSalarySasu = engine.simulate(
                SimulatorEngine.withRemuneration(SimulatorEngine.withStatus(input, LegalStatus.SASU_IS), BigDecimal.ZERO, false));
            BigDecimal annualRetained = zeroSalarySasu.dividendsGross().add(zeroSalarySasu.retainedCompanyCashAnnual());
            maintienRetained = annualRetained.multiply(years).setScale(2, RoundingMode.HALF_UP);
            maintienTrail.add(new FormulaLine("ARE", "Maintien ARE 100% (SASU PV non-rémunération)", dailyAre, null,
                maintienAreGross, "France Travail SASU"));
            maintienTrail.add(new FormulaLine("ARE", "Trésorerie nette IS accumulée en SASU", annualRetained, null,
                maintienRetained, "Distribution post-ARE"));
            alerts.add(new ComplianceAlert("INFO", "SASU_ZERO_SALARY_ACRE",
                "En SASU avec 0 € de salaire pendant l'ARE, l'exonération ACRE n'est pas consommée mais 100% de l'ARE est préservée.",
                "URSSAF / France Travail"));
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
        SimulationResult businessSim = engine.simulate(input);
        BigDecimal arceTotalWealth = arceNetCash.add(businessSim.totalNetWealthAnnual().multiply(years)).setScale(2, RoundingMode.HALF_UP);

        BigDecimal pfu = SimulatorEngine.effectivePfuPercent(hh, rules);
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

    static StaffRoiResult evaluateStaffRoi(SimulatorEngine engine, SimulationInput input) {
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());
        BigDecimal empGross = nz(input.safeRemuneration().employeeAnnualGross());
        if (empGross.signum() <= 0) {
            empGross = rules.smicAnnualGross().multiply(new BigDecimal("0.20")).setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal empEmployerRate = SimulatorOptimizations.employeeEmployerRate(empGross, rules.smicAnnualGross());
        BigDecimal empEmployerCharges = pct(empGross, empEmployerRate);
        BigDecimal empTotalCost = empGross.add(empEmployerCharges);

        SimulationInput withoutStaff = SimulatorEngine.withEmployee(input, false, BigDecimal.ZERO);
        SimulationInput withStaff = SimulatorEngine.withEmployee(input, true, empGross);
        SimulationResult base = engine.simulate(withoutStaff);
        SimulationResult unlocked = engine.simulate(withStaff);

        BigDecimal unlockedPerksAndSavings = unlocked.taxFreePerksAnnual().add(unlocked.retirementAndSavingsAnnual())
            .subtract(base.taxFreePerksAnnual().add(base.retirementAndSavingsAnnual())).max(ZERO);
        BigDecimal unlockedTaxSavings = base.corporateTax().add(base.socialContributions()).add(base.incomeTax()).add(base.flatTaxAndPs())
            .subtract(unlocked.corporateTax().add(unlocked.socialContributions()).add(unlocked.incomeTax()).add(unlocked.flatTaxAndPs()))
            .max(ZERO);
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
            new FormulaLine("STAFF", "Charges patronales après Réduction Générale (Fillon)", empGross, empEmployerRate, empEmployerCharges, "URSSAF"),
            new FormulaLine("STAFF", "Avantages & épargne salariale débloqués (May, PEE, PERCOL, Intéressement)", unlockedPerksAndSavings, null,
                unlockedPerksAndSavings, "Code du travail"),
            new FormulaLine("STAFF", "Économie fiscale & sociale nette", unlockedTaxSavings, null, unlockedTaxSavings, "IS / IR / URSSAF")
        );
        return new StaffRoiResult(empGross, empTotalCost, unlockedPerksAndSavings, unlockedTaxSavings, netImpact,
            netImpact.signum() > 0, trail);
    }

    static HoldingProjection evaluateHolding(SimulatorEngine engine, SimulationInput input) {
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());
        OptimizationsInput opt = input.safeOptimizations();
        HouseholdInput hh = input.safeHousehold();

        LegalStatus opCoStatus = opt.holdingOpCoStatus() == LegalStatus.EURL_IS ? LegalStatus.EURL_IS : LegalStatus.SASU_IS;
        SimulationResult opCo = engine.simulate(SimulatorEngine.withStatus(input, opCoStatus));
        BigDecimal operatingIs = opCo.corporateTax();
        BigDecimal upstream = opCo.dividendsGross().add(opCo.retainedCompanyCashAnnual()).max(ZERO);
        BigDecimal profitBeforeIs = upstream.add(operatingIs).max(ZERO);

        boolean integration = Boolean.TRUE.equals(opt.holdingIntegrationFiscale());
        BigDecimal qpfcPercent = integration ? rules.holding().integrationFiscaleQpfcPercent() : rules.holding().mereFilleQpfcPercent();
        BigDecimal qpfcBase = pct(upstream, qpfcPercent);
        BigDecimal holdingTax = computeCorporateTax(qpfcBase, rules.corporateTax());
        BigDecimal overhead = nz(opt.holdingOverheadAnnual()).signum() > 0 ? nz(opt.holdingOverheadAnnual()) : new BigDecimal("2500");
        BigDecimal netInHolding = upstream.subtract(holdingTax).subtract(overhead).max(ZERO);

        BigDecimal pfuPercent = SimulatorEngine.effectivePfuPercent(hh, rules);
        BigDecimal ifPersonalNow = upstream.multiply(BigDecimal.ONE.subtract(pfuPercent.divide(HUNDRED, 4, RoundingMode.HALF_UP)))
            .setScale(2, RoundingMode.HALF_UP);
        BigDecimal deferralGain = netInHolding.subtract(ifPersonalNow);
        BigDecimal effectiveFriction = pfuPercent.subtract(qpfcPercent.multiply(new BigDecimal("0.25")));
        BigDecimal breakEvenSurplus = effectiveFriction.signum() > 0 ?
            overhead.multiply(HUNDRED).divide(effectiveFriction, 2, RoundingMode.HALF_UP) : ZERO;

        BigDecimal sciPrice = nz(opt.sciPurchasePrice());
        BigDecimal sciYear1Cashflow = ZERO;
        BigDecimal sci10YrEquity = ZERO;
        if (sciPrice.signum() > 0) {
            BigDecimal yieldPct = nz(opt.sciGrossYieldPercent()).signum() > 0 ? nz(opt.sciGrossYieldPercent()) : new BigDecimal("6.0");
            BigDecimal grossRent = pct(sciPrice, yieldPct);
            BigDecimal downPayment = netInHolding.min(sciPrice.multiply(new BigDecimal("0.30")));
            BigDecimal loan = sciPrice.subtract(downPayment).max(ZERO);
            BigDecimal annualDebtService = loan.multiply(new BigDecimal("0.072")).setScale(2, RoundingMode.HALF_UP);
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

    static MultiYearProjection projectMultiYear(SimulatorEngine engine, SimulationInput baseInput, List<MultiYearStep> steps) {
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
            SimulationResult res = engine.simulate(yrInput);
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
}
