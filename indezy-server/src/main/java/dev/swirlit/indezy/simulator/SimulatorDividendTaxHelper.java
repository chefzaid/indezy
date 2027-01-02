package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesBreakdown;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.SocialProtectionScore;
import dev.swirlit.indezy.tax.FrenchIrCalculator;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import static dev.swirlit.indezy.simulator.SimulatorEngine.HUNDRED;
import static dev.swirlit.indezy.simulator.SimulatorEngine.ZERO;
import static dev.swirlit.indezy.simulator.SimulatorEngine.buildExpensesBreakdown;
import static dev.swirlit.indezy.simulator.SimulatorEngine.effectivePfuPercent;
import static dev.swirlit.indezy.simulator.SimulatorEngine.nz;
import static dev.swirlit.indezy.simulator.SimulatorEngine.pct;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.applyZoneProfitExemption;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.computeTnsWithAcre;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.effectiveOperatingForYearAndZone;

/**
 * Dividend taxation (PFU vs Barème, >10% capital+CCA TNS/SELAS split) and SASU-à-l'IR regime simulation extracted
 * from {@link SimulatorCompanyRegimes}.
 */
final class SimulatorDividendTaxHelper {

    private SimulatorDividendTaxHelper() {
    }

    record SelasDividendSplit(BigDecimal divUnder10, BigDecimal divOver10, BigDecimal tnsOnDividends) {
    }

    record DividendTax(BigDecimal flatTaxAndPs, BigDecimal pfuIrPaid, BigDecimal addedToBaremeIrBase,
                       BigDecimal extraRfr, boolean usedBareme) {
        static final DividendTax NONE = new DividendTax(ZERO, ZERO, ZERO, ZERO, false);
    }

    static SimulationResult simulateSasuIr(SimulatorEngine engine, SimulationInput input, TaxYearRules rules) {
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
        BigDecimal puma = engine.computePuma(hh.cdiGross(), profit, rules, trail, alerts);
        BigDecimal taxableProfitAfterZone = applyZoneProfitExemption(profit, input.effectiveTaxZone(),
            input.effectiveActivityYear(), rules, trail);
        BigDecimal irBase = taxableProfitAfterZone.add(bundle.homeRentTaxableIrBase())
            .subtract(bundle.personalIrBaseDeduction()).max(ZERO);
        SimulatorEngine.IrWithPas irPas = engine.computeIrWithPas(irBase, profit.add(bundle.homeRentTaxableIrBase()), hh,
            bundle.personalIrTaxReduction(), rules, trail, alerts);
        BigDecimal ir = irPas.incomeTax();
        BigDecimal homeRentNetBeforeIr = bundle.homeRentPersonalGross().subtract(bundle.homeRentPs());
        BigDecimal netCash = profit.add(homeRentNetBeforeIr).subtract(ps).subtract(ir).subtract(puma)
            .subtract(bundle.companyNonDeductibleOutlay()).subtract(bundle.personalCashOutlay()).max(ZERO);
        SocialProtectionScore protection = new SocialProtectionScore(0, ZERO, false, false, puma.signum() > 0, puma);
        ExpensesBreakdown expBreakdown = buildExpensesBreakdown(LegalStatus.SASU_IR, input, statusOp, bundle, new BigDecimal("42"));

        return new SimulatorEngine.ResultDraft(LegalStatus.SASU_IR, rules.year(), ca, operatingExpenses, ZERO, ZERO, ir, ps.add(bundle.homeRentPs()), puma,
            netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), ZERO,
            ZERO, ZERO, profit, profit.subtract(ps).max(ZERO), protection, irPas.pasSummary(), expBreakdown,
            trail, alerts, bundle.deltas()).toResult();
    }

    static SelasDividendSplit splitSelasDividends(LegalStatus status, BigDecimal dividendsGross, RemunerationInput rem,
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

    static DividendTax computeDividendTax(BigDecimal dividends, BigDecimal otherNetSalary, HouseholdInput hh,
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
    static DividendTax computeOver10DividendTax(BigDecimal divOver10, BigDecimal otherNetSalary, HouseholdInput hh,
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
}
