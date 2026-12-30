package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.PasSummary;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.SocialProtectionScore;
import dev.swirlit.indezy.simulator.SimulatorDtos.TaxZoneRegime;
import dev.swirlit.indezy.tax.FrenchFigures;
import dev.swirlit.indezy.tax.FrenchIrCalculator;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import static dev.swirlit.indezy.simulator.SimulatorEngine.HUNDRED;
import static dev.swirlit.indezy.simulator.SimulatorEngine.ZERO;
import static dev.swirlit.indezy.simulator.SimulatorEngine.quartersFromBase;

/**
 * Pure deterministic combined-activity ("cumul") simulations extracted from {@link SimulatorEngine}:
 * Micro + SASU, Portage + Micro, CDI + Micro, and CDI + SASU.
 */
final class SimulatorCumulRegimes {

    private SimulatorCumulRegimes() {
    }

    static SimulationResult simulateCumulMicroSasu(SimulatorEngine engine, SimulationInput input, TaxYearRules rules) {
        BigDecimal ca = input.annualRevenueHt();
        BigDecimal microSlice = ca.min(FrenchFigures.of(rules.year()).microServicesCeiling());
        BigDecimal sasuSlice = ca.subtract(microSlice).max(ZERO);
        if (sasuSlice.signum() <= 0) {
            SimulationResult microPart = engine.simulateMicro(LegalStatus.MICRO_BNC, withRevenue(input, microSlice), rules);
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
        SimulationResult microPart = engine.simulateMicro(LegalStatus.MICRO_BNC, microInput, rules);
        // Stack Micro taxable income onto the SASU leg's household IR so 0%/11% brackets & décote are never double-counted
        BigDecimal microTaxableIr = microUsedVfl(microPart) ? ZERO : microSlice.multiply(new BigDecimal("0.66")).setScale(2, RoundingMode.HALF_UP);
        SimulationInput sasuInput = new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, sasuSlice, input.vatOptIn(),
            LegalStatus.SASU_IS, input.safeHousehold().withAddedOtherIncome(microTaxableIr), input.safeExpenses(),
            input.safeRemuneration(), input.safeOptimizations(), input.activityYear(), input.taxZone());
        SimulationResult sasuPart = SimulatorCompanyRegimes.simulateSasuIs(engine, LegalStatus.SASU_IS, sasuInput, rules, false);
        return mergeCumul(LegalStatus.CUMUL_MICRO_SASU, microPart, sasuPart,
            new ComplianceAlert("RISK", "CUMUL_DISTINCT_ACTIVITY",
                "Cumul Micro-BNC (" + microSlice + " €) + SASU (" + sasuSlice + " €) : " +
                    "légal uniquement pour 2 activités réellement distinctes (clientèles, codes NAF et comptabilités séparés, " +
                    "sans facturation du mandat social). Scinder une même mission/activité = abus de droit " +
                    "(art. L64 LPF, majoration jusqu'à 80 %). Strictement interdit en EURL (TNS).",
                "art. L64 LPF / URSSAF"));
    }

    static SimulationResult simulateCumulPortageMicro(SimulatorEngine engine, SimulationInput input, TaxYearRules rules) {
        BigDecimal ca = input.annualRevenueHt();
        BigDecimal microSlice = ca.min(FrenchFigures.of(rules.year()).microServicesCeiling());
        BigDecimal portageSlice = ca.subtract(microSlice).max(ZERO);
        if (portageSlice.signum() <= 0) {
            SimulationResult microPart = engine.simulateMicro(LegalStatus.MICRO_BNC, withRevenue(input, microSlice), rules);
            return withStatusTag(microPart, LegalStatus.CUMUL_PORTAGE_MICRO,
                new ComplianceAlert("INFO", "CUMUL_DISTINCT_ACTIVITY",
                    "Le cumul Portage + Micro exige des prestations et clients distincts.", "URSSAF"));
        }
        SimulationInput microInput = new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, microSlice, input.vatOptIn(),
            LegalStatus.MICRO_BNC, input.safeHousehold(), ExpensesInput.ZERO_ALL, input.safeRemuneration(),
            input.safeOptimizations().withoutPersonalLevers(), input.activityYear(), TaxZoneRegime.NONE);
        SimulationResult microPart = engine.simulateMicro(LegalStatus.MICRO_BNC, microInput, rules);
        BigDecimal microTaxableIr = microUsedVfl(microPart) ? ZERO : microSlice.multiply(new BigDecimal("0.66")).setScale(2, RoundingMode.HALF_UP);
        SimulationInput portageInput = new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, portageSlice, input.vatOptIn(),
            LegalStatus.PORTAGE, input.safeHousehold().withAddedOtherIncome(microTaxableIr), input.safeExpenses(),
            input.safeRemuneration(), input.safeOptimizations(), input.activityYear(), input.taxZone());
        SimulationResult portagePart = engine.simulatePortage(LegalStatus.PORTAGE, portageInput, rules);
        return mergeCumul(LegalStatus.CUMUL_PORTAGE_MICRO, microPart, portagePart,
            new ComplianceAlert("INFO", "CUMUL_DISTINCT_ACTIVITY",
                "Cumul Micro (" + microSlice + " €) + Portage (" + portageSlice + " €) : ouvre droits chômage ARE et épargne salariale.", "Code du travail"));
    }

    static SimulationResult simulateCumulCdiMicro(SimulatorEngine engine, SimulationInput input, TaxYearRules rules) {
        HouseholdInput hh = input.safeHousehold();
        BigDecimal cdiGross = hh.cdiGross().signum() > 0 ? hh.cdiGross() : new BigDecimal("55000");
        BigDecimal cdiNetTaxable = FrenchIrCalculator.netSalaryAfter10Percent(
            cdiGross.multiply(new BigDecimal("0.77")).setScale(2, RoundingMode.HALF_UP), rules.irScale());
        HouseholdInput stackedHh = hh.withAddedOtherIncome(cdiNetTaxable);
        SimulationInput microInput = new SimulationInput(input.taxYear(), input.tjm(), input.billedDays(), input.forfaitRevenue(),
            input.vatOptIn(), LegalStatus.MICRO_BNC, stackedHh, input.safeExpenses(), input.safeRemuneration(),
            input.safeOptimizations(), input.activityYear(), input.taxZone());
        SimulationResult base = engine.simulateMicro(LegalStatus.MICRO_BNC, microInput, rules);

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

    static SimulationResult simulateCumulCdiSasu(SimulatorEngine engine, SimulationInput input, TaxYearRules rules) {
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
        SimulationResult base = SimulatorCompanyRegimes.simulateSasuIs(engine, LegalStatus.SASU_IS, sasuInput, rules, false);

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

    private static boolean microUsedVfl(SimulationResult microPart) {
        return microPart.formulaTrail().stream().anyMatch(f -> "IR".equals(f.category()) && f.label().contains("Versement libératoire"));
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
        return new SimulatorEngine.ResultDraft(status, a.taxYear(), totalCa,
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

    private static SimulationInput withRevenue(SimulationInput input, BigDecimal annualCa) {
        return new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, annualCa, input.vatOptIn(), input.status(),
            input.safeHousehold(), input.safeExpenses(), input.safeRemuneration(), input.safeOptimizations(),
            input.activityYear(), input.taxZone());
    }
}
