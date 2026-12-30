package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationDelta;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Evaluates all statutory French freelance tax and remuneration optimization levers, enforcing strict legal
 * eligibility rules per status (solo vs. >=1 employee vs. Portage vs. Micro). Delegates mobility/benefits to
 * {@link SimulatorMobilityAndBenefits} and savings/retirement/innovation/niches to {@link SimulatorSavingsAndNiches}.
 */
final class SimulatorOptimizations {

    static final BigDecimal HUNDRED = new BigDecimal("100");
    static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    static final BigDecimal EMPLOYEE_FILLON_EMPLOYER_RATE = new BigDecimal("10.5");
    static final BigDecimal EMPLOYEE_FULL_EMPLOYER_RATE = new BigDecimal("42.0");
    private static final BigDecimal FILLON_EXIT_SMIC_MULTIPLE = new BigDecimal("1.6");

    private SimulatorOptimizations() {
    }

    /**
     * Effective employer social contribution rate for an employee salary under French Réduction Générale (ex-Fillon):
     * 10.5% at <= 1.0 SMIC, linearly phasing out to 42.0% at >= 1.6 SMIC (art. L241-13 CSS).
     */
    static BigDecimal employeeEmployerRate(BigDecimal empGross, BigDecimal smicAnnual) {
        if (empGross == null || empGross.signum() <= 0 || smicAnnual == null || smicAnnual.signum() <= 0) {
            return EMPLOYEE_FILLON_EMPLOYER_RATE;
        }
        if (empGross.compareTo(smicAnnual) <= 0) {
            return EMPLOYEE_FILLON_EMPLOYER_RATE;
        }
        BigDecimal exit = smicAnnual.multiply(FILLON_EXIT_SMIC_MULTIPLE);
        if (empGross.compareTo(exit) >= 0) {
            return EMPLOYEE_FULL_EMPLOYER_RATE;
        }
        BigDecimal progress = empGross.subtract(smicAnnual)
            .divide(exit.subtract(smicAnnual), 4, RoundingMode.HALF_UP);
        return EMPLOYEE_FILLON_EMPLOYER_RATE.add(
            EMPLOYEE_FULL_EMPLOYER_RATE.subtract(EMPLOYEE_FILLON_EMPLOYER_RATE).multiply(progress))
            .setScale(2, RoundingMode.HALF_UP);
    }

    /** Aggregated effect of all enabled optimization levers for one simulation run. */
    record Bundle(
        BigDecimal deductibleCompanyExpenses,
        BigDecimal taxFreePerksToFounder,
        BigDecimal savingsAndRetirementToFounder,
        BigDecimal corporateTaxCredits,
        BigDecimal personalIrBaseDeduction,
        BigDecimal personalIrTaxReduction,
        BigDecimal trademarkRoyaltyExpense,
        BigDecimal trademarkNetPersonalIncome,
        BigDecimal ipBoxTaxSavings,
        BigDecimal personalCashOutlay,
        BigDecimal companyNonDeductibleOutlay,
        BigDecimal madelinTnsReintegration,
        BigDecimal homeRentPersonalGross,
        BigDecimal homeRentTaxableIrBase,
        BigDecimal homeRentPs,
        BigDecimal ikAmount,
        BigDecimal grandDeplacementAmount,
        BigDecimal soloMealsDeductible,
        BigDecimal homeOfficeUtilities,
        BigDecimal companyVehicleAenTaxable,
        BigDecimal companyVehicleAenSocial,
        BigDecimal companyVehicleAndReintegration,
        BigDecimal companyVehicleTvs,
        BigDecimal scpiUsufruitAnnualNet,
        List<FormulaLine> trail,
        List<ComplianceAlert> alerts,
        List<OptimizationDelta> deltas
    ) {
        static final Bundle EMPTY = new Bundle(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            List.of(), List.of(), List.of());
    }

    static final class Acc {
        BigDecimal deductible = BigDecimal.ZERO;
        BigDecimal perks = BigDecimal.ZERO;
        BigDecimal savings = BigDecimal.ZERO;
        BigDecimal isCredits = BigDecimal.ZERO;
        BigDecimal irDeduction = BigDecimal.ZERO;
        BigDecimal irReduction = BigDecimal.ZERO;
        BigDecimal royaltyExpense = BigDecimal.ZERO;
        BigDecimal royaltyPersonalNet = BigDecimal.ZERO;
        BigDecimal ipBoxSavings = BigDecimal.ZERO;
        BigDecimal personalCashOutlay = BigDecimal.ZERO;
        BigDecimal companyNonDeductibleOutlay = BigDecimal.ZERO;
        BigDecimal madelinTnsReintegration = BigDecimal.ZERO;
        BigDecimal homeRentPersonalGross = BigDecimal.ZERO;
        BigDecimal homeRentTaxableIrBase = BigDecimal.ZERO;
        BigDecimal homeRentPs = BigDecimal.ZERO;
        BigDecimal ikAmount = BigDecimal.ZERO;
        BigDecimal grandDeplacementAmount = BigDecimal.ZERO;
        BigDecimal soloMealsDeductible = BigDecimal.ZERO;
        BigDecimal homeOfficeUtilities = BigDecimal.ZERO;
        BigDecimal companyVehicleAenTaxable = BigDecimal.ZERO;
        BigDecimal companyVehicleAenSocial = BigDecimal.ZERO;
        BigDecimal companyVehicleAndReintegration = BigDecimal.ZERO;
        BigDecimal companyVehicleTvs = BigDecimal.ZERO;
        BigDecimal scpiUsufruitAnnualNet = BigDecimal.ZERO;
        final List<FormulaLine> trail = new ArrayList<>();
        final List<ComplianceAlert> alerts = new ArrayList<>();
        final List<OptimizationDelta> deltas = new ArrayList<>();
    }

    static boolean isMicro(LegalStatus status) {
        return status == LegalStatus.MICRO_BNC || status == LegalStatus.MICRO_BNC_CIPAV || status == LegalStatus.MICRO_BIC_SERVICES;
    }

    static boolean isTns(LegalStatus status) {
        return status == LegalStatus.EI_IR || status == LegalStatus.EI_IS ||
            status == LegalStatus.EURL_IR || status == LegalStatus.EURL_IS ||
            status == LegalStatus.SELARL_IS || status == LegalStatus.HOLDING_EURL_IS;
    }

    static boolean isCompany(LegalStatus status) {
        return status == LegalStatus.EURL_IS || status == LegalStatus.EURL_IR || status == LegalStatus.SARL_MINORITAIRE ||
            status == LegalStatus.SASU_IS || status == LegalStatus.SASU_IR ||
            status == LegalStatus.SELARL_IS || status == LegalStatus.SELAS_IS ||
            status == LegalStatus.HOLDING_SASU_IS || status == LegalStatus.HOLDING_EURL_IS ||
            status == LegalStatus.EI_IS;
    }

    static boolean isCorporateTaxCompany(LegalStatus status) {
        return isCompany(status) && status != LegalStatus.EURL_IR && status != LegalStatus.SASU_IR;
    }

    static boolean isPortageLike(LegalStatus status) {
        return status == LegalStatus.PORTAGE || status == LegalStatus.CAE;
    }

    /** Whether employee-benefit / épargne salariale levers (May/CSE, PEE, PERCOL, intéressement) are legally unlocked. */
    static boolean hasEmployeeBenefitEligibility(LegalStatus status, RemunerationInput rem) {
        return isPortageLike(status) || (isCompany(status) && Boolean.TRUE.equals(rem.hasEmployee()));
    }

    static Bundle evaluate(LegalStatus status, BigDecimal annualCaHt, BigDecimal grossSalaryOrRem,
                           ExpensesInput exp, RemunerationInput rem, OptimizationsInput opt, TaxYearRules rules) {
        if (annualCaHt == null || annualCaHt.signum() <= 0) {
            return Bundle.EMPTY;
        }
        Acc acc = new Acc();
        boolean realExpensesAllowed = !isMicro(status);
        boolean employeeEligible = hasEmployeeBenefitEligibility(status, rem);

        SimulatorMobilityAndBenefits.applyMobilityAndHome(acc, status, realExpensesAllowed, employeeEligible, exp, rules);
        SimulatorMobilityAndBenefits.applyEmployeePayroll(acc, status, rem, rules);
        SimulatorMobilityAndBenefits.applyBenefitsAndMay(acc, status, realExpensesAllowed, employeeEligible, opt, rules);
        SimulatorSavingsAndNiches.applySavingsAndRetirement(acc, status, realExpensesAllowed, employeeEligible, grossSalaryOrRem, opt, rules);
        SimulatorSavingsAndNiches.applyInnovationIpAndNiches(acc, status, annualCaHt, opt, rules);

        return new Bundle(acc.deductible, acc.perks, acc.savings, acc.isCredits, acc.irDeduction, acc.irReduction,
            acc.royaltyExpense, acc.royaltyPersonalNet, acc.ipBoxSavings,
            acc.personalCashOutlay, acc.companyNonDeductibleOutlay, acc.madelinTnsReintegration,
            acc.homeRentPersonalGross, acc.homeRentTaxableIrBase, acc.homeRentPs,
            acc.ikAmount, acc.grandDeplacementAmount, acc.soloMealsDeductible, acc.homeOfficeUtilities,
            acc.companyVehicleAenTaxable, acc.companyVehicleAenSocial, acc.companyVehicleAndReintegration,
            acc.companyVehicleTvs, acc.scpiUsufruitAnnualNet,
            acc.trail, acc.alerts, acc.deltas);
    }

    /** Status-realistic marginal tax/social wedge for quick lever delta previews. */
    static BigDecimal statusWedge(LegalStatus status) {
        if (isMicro(status)) {
            return BigDecimal.ZERO;
        }
        if (isPortageLike(status)) {
            return new BigDecimal("0.50");
        }
        if (isTns(status)) {
            return new BigDecimal("0.45");
        }
        return new BigDecimal("0.42");
    }

    static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v.max(BigDecimal.ZERO);
    }

    static BigDecimal pct(BigDecimal base, BigDecimal ratePercent) {
        return base.multiply(ratePercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }
}
