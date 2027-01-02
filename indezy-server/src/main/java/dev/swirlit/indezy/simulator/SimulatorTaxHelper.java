package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesBreakdown;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.PasSummary;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorEngine.IrInput;
import dev.swirlit.indezy.simulator.SimulatorEngine.IrWithPas;
import dev.swirlit.indezy.tax.FrenchIrCalculator;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import static dev.swirlit.indezy.simulator.SimulatorEngine.HUNDRED;
import static dev.swirlit.indezy.simulator.SimulatorEngine.ZERO;
import static dev.swirlit.indezy.simulator.SimulatorEngine.pct;

/**
 * Household IR/PAS, PUMa subsidiary health tax, expenses breakdown, and social-quarter helpers
 * extracted from {@link SimulatorEngine}.
 */
final class SimulatorTaxHelper {

    private SimulatorTaxHelper() {
    }

    static BigDecimal computePuma(BigDecimal grossSalary, BigDecimal capitalIncome, TaxYearRules rules,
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

    static IrWithPas computeIrWithPas(IrInput in, HouseholdInput hh, TaxYearRules rules,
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

    private static BigDecimal incrementalIr(BigDecimal workspaceTaxable, BigDecimal extraRfr, BigDecimal pfuIrPaid,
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
}
