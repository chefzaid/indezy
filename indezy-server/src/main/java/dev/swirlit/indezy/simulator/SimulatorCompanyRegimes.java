package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.simulator.SimulatorDividendTaxHelper.DividendTax;
import dev.swirlit.indezy.simulator.SimulatorDividendTaxHelper.SelasDividendSplit;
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
import dev.swirlit.indezy.simulator.SimulatorDtos.TaxZoneRegime;
import dev.swirlit.indezy.tax.FrenchIrCalculator;
import dev.swirlit.indezy.tax.PresidentContributions;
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
import static dev.swirlit.indezy.simulator.SimulatorEngine.quartersFromBase;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.acreDegressiveRate;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.applyTreasuryAndScpi;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.applyZoneProfitExemption;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.computeCorporateTax;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.computeTnsWithAcre;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.effectiveOperatingForYearAndZone;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.holdingNetCash;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.presidentAcreEligibleEmployer;
import static dev.swirlit.indezy.simulator.SimulatorTaxMath.solvePresidentGross;

/**
 * Pure deterministic company-regime simulations extracted from {@link SimulatorEngine}:
 * EURL/EI/SELARL à l'IS, EURL à l'IR, SASU/SARL minoritaire/SELAS à l'IS, SASU à l'IR, and dividend taxation.
 */
final class SimulatorCompanyRegimes {

    private SimulatorCompanyRegimes() {
    }

    static SimulationResult simulateEurlIr(SimulatorEngine engine, SimulationInput input, TaxYearRules rules) {
        SimulationResult base = engine.simulateEiIr(input, rules);
        return new SimulationResult(LegalStatus.EURL_IR, base.taxYear(), base.annualRevenueHt(), base.operatingExpenses(),
            base.socialContributions(), base.corporateTax(), base.incomeTax(), base.flatTaxAndPs(), base.pumaTax(),
            base.netImmediateCashAnnual(), base.netImmediateCashMonthly(), base.taxFreePerksAnnual(),
            base.retirementAndSavingsAnnual(), base.retainedCompanyCashAnnual(), base.totalNetWealthAnnual(),
            base.effectiveRetentionPercent(), base.cdiEquivalentGrossAnnual(), base.salaryGross(), base.salaryNetBeforeIr(),
            base.dividendsGross(), base.dividendsNet(), base.socialProtection(), base.pasSummary(), base.expensesBreakdown(),
            base.formulaTrail(), base.alerts(), base.optimizationDeltas());
    }

    static SimulationResult simulateEurlIs(SimulatorEngine engine, LegalStatus status, SimulationInput input,
                                           TaxYearRules rules, boolean viaHolding) {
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

        DividendTax divTaxUnder10 = SimulatorDividendTaxHelper.computeDividendTax(divUnder10, netRem, hh, rem.preferBaremeForDividends(), rules, trail);
        DividendTax divTaxOver10 = SimulatorDividendTaxHelper.computeOver10DividendTax(divOver10, netRem, hh, rem.preferBaremeForDividends(), rules, trail);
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
        SimulatorEngine.IrWithPas irPas = engine.computeIrWithPas(
            new SimulatorEngine.IrInput(taxableSalaryIr, pasBase, extraRfr, pfuIrPaid, bundle.personalIrTaxReduction()),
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

        return new SimulatorEngine.ResultDraft(status, rules.year(), ca, operatingExpenses, totalSocial, isTax, ir, flatTaxAndPs, ZERO,
            netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), retainedCash,
            netRem, netRem, dividendsGross, dividendsNet, protection, irPas.pasSummary(), expBreakdown,
            trail, alerts, bundle.deltas()).toResult();
    }

    static SimulationResult simulateSasuIs(SimulatorEngine engine, LegalStatus status, SimulationInput input,
                                           TaxYearRules rules, boolean viaHolding) {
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
        SelasDividendSplit selasSplit = SimulatorDividendTaxHelper.splitSelasDividends(status, dividendsGross, rem, rules, trail, alerts);
        BigDecimal pfuRate = effectivePfuPercent(hh, rules);
        BigDecimal ccaNet = ccaInterest.multiply(BigDecimal.ONE.subtract(pfuRate.divide(HUNDRED, 4, RoundingMode.HALF_UP)));
        BigDecimal ccaFlatTax = ccaInterest.subtract(ccaNet);

        DividendTax divTax = SimulatorDividendTaxHelper.computeDividendTax(selasSplit.divUnder10(), netSalaryBeforeIr, hh,
            rem.preferBaremeForDividends(), rules, trail);
        DividendTax selasOver10Tax = SimulatorDividendTaxHelper.computeOver10DividendTax(selasSplit.divOver10(), netSalaryBeforeIr, hh,
            rem.preferBaremeForDividends(), rules, trail);

        // Taxe PUMa (CSM): triggered if salary (incl. any CDI salary) < 20% PASS and capital income > 50% PASS
        BigDecimal capitalIncome = selasSplit.divUnder10().add(ccaInterest);
        BigDecimal combinedGrossForProtection = grossSalary.add(hh.cdiGross());
        BigDecimal pumaTax = engine.computePuma(combinedGrossForProtection, capitalIncome, rules, trail, alerts);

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
        SimulatorEngine.IrWithPas irPas = engine.computeIrWithPas(
            new SimulatorEngine.IrInput(taxableIrBase, pasBase, extraRfr, pfuIrPaid, bundle.personalIrTaxReduction()),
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

        return new SimulatorEngine.ResultDraft(status, rules.year(), ca, operatingExpenses, totalSocial, isTax, ir, flatTaxAndPs, pumaTax,
            netCash, bundle.taxFreePerksToFounder(), bundle.savingsAndRetirementToFounder(), retainedCash,
            grossSalary, netSalaryBeforeIr, dividendsGross, dividendsNet, protection, irPas.pasSummary(), expBreakdown,
            trail, alerts, bundle.deltas()).toResult();
    }

    static SimulationResult simulateSasuIr(SimulatorEngine engine, SimulationInput input, TaxYearRules rules) {
        return SimulatorDividendTaxHelper.simulateSasuIr(engine, input, rules);
    }
}
