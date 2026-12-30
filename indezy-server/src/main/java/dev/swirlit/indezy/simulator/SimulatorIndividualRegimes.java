package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.MicroActivity;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesBreakdown;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.PasSummary;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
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
import static dev.swirlit.indezy.simulator.SimulatorEngine.buildExpensesBreakdown;
import static dev.swirlit.indezy.simulator.SimulatorEngine.pct;
import static dev.swirlit.indezy.simulator.SimulatorEngine.quartersFromBase;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.applyZoneProfitExemption;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.computeTnsWithAcre;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.effectiveOperatingForYearAndZone;

/**
 * Deterministic calculators for non-corporate individual regimes (Micro-entreprise BNC/CIPAV/BIC,
 * Entreprise Individuelle IR, Portage salarial, and CAE) extracted from {@link SimulatorEngine}.
 */
final class SimulatorIndividualRegimes {

    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);

    private SimulatorIndividualRegimes() {
    }

    static SimulationResult simulateMicro(SimulatorEngine engine, LegalStatus status, SimulationInput input, TaxYearRules rules) {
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
            SimulatorEngine.IrWithPas irPas = engine.computeIrWithPas(
                microIrBase, taxableMicro, hh, bundle.personalIrTaxReduction(), rules, trail, alerts);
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

        return new SimulatorEngine.ResultDraft(status, rules.year(), ca, realExpenses, social, ZERO, ir, ZERO, ZERO,
            netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), ZERO,
            ZERO, ZERO, ZERO, ZERO, protection, pasSummary, expBreakdown, trail, alerts, bundle.deltas()).toResult();
    }

    static SimulationResult simulateEiIr(SimulatorEngine engine, SimulationInput input, TaxYearRules rules) {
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
        SimulatorEngine.IrWithPas irPas = engine.computeIrWithPas(taxableIr, netProfitAfterTns.add(bundle.homeRentTaxableIrBase()), hh,
            bundle.personalIrTaxReduction(), rules, trail, alerts);
        BigDecimal ir = irPas.incomeTax();

        BigDecimal homeRentNetBeforeIr = bundle.homeRentPersonalGross().subtract(bundle.homeRentPs());
        BigDecimal netCash = netProfitAfterTns.add(homeRentNetBeforeIr).subtract(ir)
            .subtract(bundle.companyNonDeductibleOutlay()).subtract(bundle.personalCashOutlay()).max(ZERO);
        int quarters = quartersFromBase(netProfitAfterTns, rules);
        SocialProtectionScore protection = new SocialProtectionScore(quarters, BigDecimal.valueOf(quarters * 16L), false, true, false, ZERO);
        ExpensesBreakdown expBreakdown = buildExpensesBreakdown(LegalStatus.EI_IR, input, statusOp, bundle, new BigDecimal("45"));

        return new SimulatorEngine.ResultDraft(LegalStatus.EI_IR, rules.year(), ca, operatingExpenses, tns, ZERO, ir, bundle.homeRentPs(), ZERO,
            netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), ZERO,
            netProfitAfterTns, netProfitAfterTns, ZERO, ZERO, protection, irPas.pasSummary(), expBreakdown,
            trail, alerts, bundle.deltas()).toResult();
    }

    static SimulationResult simulatePortage(SimulatorEngine engine, LegalStatus status, SimulationInput input, TaxYearRules rules) {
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
        SimulatorEngine.IrWithPas irPas = engine.computeIrWithPas(taxableIr, netBeforeIr.add(bundle.homeRentTaxableIrBase()), hh,
            bundle.personalIrTaxReduction(), rules, trail, alerts);
        BigDecimal ir = irPas.incomeTax();
        BigDecimal homeRentNetBeforeIr = bundle.homeRentPersonalGross().subtract(bundle.homeRentPs());
        BigDecimal netCash = netBeforeIr.add(homeRentNetBeforeIr).subtract(ir).subtract(bundle.personalCashOutlay()).max(ZERO);

        int quarters = quartersFromBase(grossSalary, rules);
        SocialProtectionScore protection = new SocialProtectionScore(quarters, BigDecimal.valueOf(quarters * 26L), true, true, false, ZERO);
        ExpensesBreakdown expBreakdown = buildExpensesBreakdown(status, input, statusOp, bundle, new BigDecimal("52"));

        return new SimulatorEngine.ResultDraft(status, rules.year(), ca, managementFee.add(reimbursedExpenses), employerCharges.add(employeeCharges),
            ZERO, ir, bundle.homeRentPs(), ZERO, netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), ZERO,
            grossSalary, netBeforeIr, ZERO, ZERO, protection, irPas.pasSummary(), expBreakdown,
            trail, alerts, bundle.deltas()).toResult();
    }
}
