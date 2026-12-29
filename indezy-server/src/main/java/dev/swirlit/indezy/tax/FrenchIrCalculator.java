package dev.swirlit.indezy.tax;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Pure deterministic French household income tax (IR), décote, quotient familial cap, CEHR, CDHR and
 * système du quotient (art. 163-0 A CGI) calculator.
 */
public final class FrenchIrCalculator {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final BigDecimal HALF = new BigDecimal("0.5");

    private FrenchIrCalculator() {
    }

    public record IrResult(BigDecimal incomeTax, BigDecimal cehr, BigDecimal cdhrTopUp, BigDecimal marginalRatePercent) {
        public BigDecimal total() {
            return incomeTax.add(cehr).add(cdhrTopUp);
        }
    }

    /** Computes French household tax parts (1 single / 2 couple + 0.5 per first two children + 1 per 3rd+). */
    public static BigDecimal partsFiscales(boolean married, int children) {
        BigDecimal base = married ? TWO : BigDecimal.ONE;
        int kids = Math.max(0, children);
        BigDecimal childParts = kids <= 2 ?
            HALF.multiply(BigDecimal.valueOf(kids)) :
            BigDecimal.ONE.add(BigDecimal.valueOf(kids - 2L));
        return base.add(childParts);
    }

    /** Applies the standard 10% salary deduction (clamped between statutory min and max). */
    public static BigDecimal netSalaryAfter10Percent(BigDecimal netTaxableSalary, TaxYearRules.IrScale scale) {
        if (netTaxableSalary == null || netTaxableSalary.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal tenPct = netTaxableSalary.multiply(scale.salaryDeductionPercent())
            .divide(HUNDRED, 2, RoundingMode.HALF_UP);
        BigDecimal deduction = tenPct.max(scale.salaryDeductionMin()).min(scale.salaryDeductionMax()).min(netTaxableSalary);
        return netTaxableSalary.subtract(deduction).max(BigDecimal.ZERO);
    }

    /**
     * Computes household progressive IR on {@code taxableIncome}, applying quotient familial capping, décote, CEHR
     * and optional CDHR floor.
     */
    /** Computes IR + CEHR + optional CDHR for the household with no PFU IR credit. */
    public static IrResult compute(BigDecimal taxableIncome, boolean married, int children,
                                   BigDecimal rfrForHighIncome, boolean applyCdhr, TaxYearRules.IrScale scale) {
        return compute(taxableIncome, married, children, rfrForHighIncome, BigDecimal.ZERO, applyCdhr, scale);
    }

    /** Computes IR + CEHR + optional CDHR for the household, crediting PFU 12.8% IR already paid against CDHR. */
    public static IrResult compute(BigDecimal taxableIncome, boolean married, int children,
                                   BigDecimal rfrForHighIncome, BigDecimal pfuIrAlreadyPaid,
                                   boolean applyCdhr, TaxYearRules.IrScale scale) {
        BigDecimal income = taxableIncome == null ? BigDecimal.ZERO : taxableIncome.max(BigDecimal.ZERO);
        BigDecimal parts = partsFiscales(married, children);
        BigDecimal baseParts = married ? TWO : BigDecimal.ONE;

        BigDecimal rawWithAllParts = rawProgressiveTax(income, parts, scale);
        BigDecimal tax = rawWithAllParts;
        boolean qfCapped = false;
        if (parts.compareTo(baseParts) > 0) {
            BigDecimal rawBase = rawProgressiveTax(income, baseParts, scale);
            BigDecimal halfShares = parts.subtract(baseParts).multiply(TWO);
            BigDecimal maxAdvantage = scale.qfCapPerHalfShare().multiply(halfShares);
            BigDecimal floored = rawBase.subtract(maxAdvantage).max(BigDecimal.ZERO);
            if (floored.compareTo(rawWithAllParts) > 0) {
                tax = floored;
                qfCapped = true;
            }
        }

        // Décote (impots.gouv.fr)
        BigDecimal decoteThreshold = married ? scale.decoteCoupleThreshold() : scale.decoteSingleThreshold();
        if (tax.signum() > 0 && tax.compareTo(decoteThreshold) < 0) {
            BigDecimal decoteBase = married ? scale.decoteCoupleBase() : scale.decoteSingleBase();
            BigDecimal decote = decoteBase.subtract(tax.multiply(scale.decoteRatePercent()).divide(HUNDRED, 2, RoundingMode.HALF_UP));
            if (decote.signum() > 0) {
                tax = tax.subtract(decote).max(BigDecimal.ZERO);
            }
        }

        BigDecimal rfr = rfrForHighIncome == null ? income : rfrForHighIncome.max(income);
        BigDecimal cehr = computeCehr(rfr, married, scale);
        BigDecimal cdhrTopUp = BigDecimal.ZERO;
        if (applyCdhr && rfr.compareTo(married ? scale.cehrCoupleBracket1() : scale.cehrSingleBracket1()) > 0) {
            BigDecimal floor = rfr.multiply(scale.cdhrFloorPercent()).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            BigDecimal pfuCredit = pfuIrAlreadyPaid == null ? BigDecimal.ZERO : pfuIrAlreadyPaid.max(BigDecimal.ZERO);
            BigDecimal paid = tax.add(cehr).add(pfuCredit);
            if (floor.compareTo(paid) > 0) {
                cdhrTopUp = floor.subtract(paid);
            }
        }
        BigDecimal tmiParts = qfCapped ? baseParts : parts;
        BigDecimal marginal = marginalRate(income.divide(tmiParts, 2, RoundingMode.HALF_UP), scale);
        return new IrResult(tax.setScale(2, RoundingMode.HALF_UP), cehr.setScale(2, RoundingMode.HALF_UP),
            cdhrTopUp.setScale(2, RoundingMode.HALF_UP), marginal);
    }

    /**
     * Système du quotient (art. 163-0 A CGI) for exceptional income (e.g., ARCE capital): taxes a quarter of the
     * exceptional amount on top of ordinary income and multiplies the incremental tax by 4.
     */
    public static BigDecimal taxWithQuotientSystem(BigDecimal ordinaryIncome, BigDecimal exceptionalIncome,
                                                   boolean married, int children, TaxYearRules.IrScale scale) {
        if (exceptionalIncome == null || exceptionalIncome.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal ordinary = ordinaryIncome == null ? BigDecimal.ZERO : ordinaryIncome.max(BigDecimal.ZERO);
        BigDecimal quarter = exceptionalIncome.divide(BigDecimal.valueOf(4), 2, RoundingMode.HALF_UP);
        BigDecimal baseTax = compute(ordinary, married, children, ordinary, false, scale).incomeTax();
        BigDecimal withQuarter = compute(ordinary.add(quarter), married, children, ordinary.add(quarter), false, scale).incomeTax();
        return withQuarter.subtract(baseTax).multiply(BigDecimal.valueOf(4)).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal rawProgressiveTax(BigDecimal income, BigDecimal parts, TaxYearRules.IrScale scale) {
        BigDecimal quotient = income.divide(parts, 6, RoundingMode.HALF_UP);
        BigDecimal perPart = BigDecimal.ZERO;
        BigDecimal lower = BigDecimal.ZERO;
        for (TaxYearRules.IrBracket bracket : scale.brackets()) {
            BigDecimal upper = bracket.upperLimit();
            if (upper == null || quotient.compareTo(upper) <= 0) {
                BigDecimal slice = quotient.subtract(lower).max(BigDecimal.ZERO);
                perPart = perPart.add(slice.multiply(bracket.ratePercent()).divide(HUNDRED, 6, RoundingMode.HALF_UP));
                break;
            }
            BigDecimal slice = upper.subtract(lower).max(BigDecimal.ZERO);
            perPart = perPart.add(slice.multiply(bracket.ratePercent()).divide(HUNDRED, 6, RoundingMode.HALF_UP));
            lower = upper;
        }
        return perPart.multiply(parts).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal marginalRate(BigDecimal quotient, TaxYearRules.IrScale scale) {
        for (TaxYearRules.IrBracket bracket : scale.brackets()) {
            if (bracket.upperLimit() == null || quotient.compareTo(bracket.upperLimit()) <= 0) {
                return bracket.ratePercent();
            }
        }
        return BigDecimal.ZERO;
    }

    private static BigDecimal computeCehr(BigDecimal rfr, boolean married, TaxYearRules.IrScale scale) {
        BigDecimal b1 = married ? scale.cehrCoupleBracket1() : scale.cehrSingleBracket1();
        BigDecimal b2 = married ? scale.cehrCoupleBracket2() : scale.cehrSingleBracket2();
        if (rfr.compareTo(b1) <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal firstSlice = rfr.min(b2).subtract(b1).max(BigDecimal.ZERO);
        BigDecimal secondSlice = rfr.subtract(b2).max(BigDecimal.ZERO);
        return firstSlice.multiply(new BigDecimal("0.03"))
            .add(secondSlice.multiply(new BigDecimal("0.04")))
            .setScale(2, RoundingMode.HALF_UP);
    }
}
