package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.TaxZoneRegime;
import dev.swirlit.indezy.tax.IndependentContributions;
import dev.swirlit.indezy.tax.PresidentContributions;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Pure statutory tax & contribution helpers extracted from {@link SimulatorEngine}: CFE &amp; tax-zone exemptions,
 * LFSS 2026 ACRE curves, TNS &amp; president gross-to-budget solvers, IS brackets, treasury yield, and holding QPFC.
 */
final class SimulatorTaxMath {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private SimulatorTaxMath() {
    }

    static BigDecimal effectiveOperatingForYearAndZone(ExpensesInput exp, LegalStatus status, int activityYear,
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

    static BigDecimal applyZoneProfitExemption(BigDecimal profit, TaxZoneRegime zone, int activityYear,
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

    static BigDecimal computeTnsWithAcre(BigDecimal profitBeforeTns, RemunerationInput rem, TaxYearRules rules,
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
    static BigDecimal acreDegressiveRate(BigDecimal income, RemunerationInput rem, TaxYearRules rules,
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

    static BigDecimal tnsAcreEligibleAmount(IndependentContributions.Contributions contrib) {
        return contrib.lines().stream()
            .filter(l -> l.kind() == IndependentContributions.Kind.HEALTH ||
                l.kind() == IndependentContributions.Kind.DAILY_ALLOWANCES ||
                l.kind() == IndependentContributions.Kind.BASE_PENSION ||
                l.kind() == IndependentContributions.Kind.DISABILITY ||
                l.kind() == IndependentContributions.Kind.FAMILY)
            .map(IndependentContributions.Line::amount)
            .reduce(ZERO, BigDecimal::add);
    }

    static BigDecimal presidentAcreEligibleEmployer(PresidentContributions.Payslip payslip) {
        return payslip.lines().stream()
            .filter(l -> l.kind() == PresidentContributions.Kind.HEALTH ||
                l.kind() == PresidentContributions.Kind.FAMILY ||
                l.kind() == PresidentContributions.Kind.PENSION_UNCAPPED ||
                l.kind() == PresidentContributions.Kind.PENSION_CAPPED)
            .map(PresidentContributions.Line::employer)
            .reduce(ZERO, BigDecimal::add);
    }

    static BigDecimal extrapolateTnsAbove3Pass(BigDecimal profit, BigDecimal pass) {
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

    static BigDecimal solvePresidentGross(BigDecimal budget, BigDecimal accidentRate) {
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

    static BigDecimal computeCorporateTax(BigDecimal profit, TaxYearRules.CorporateTax ct) {
        if (profit.signum() <= 0) {
            return ZERO;
        }
        BigDecimal reducedSlice = profit.min(ct.reducedLimit());
        BigDecimal standardSlice = profit.subtract(ct.reducedLimit()).max(ZERO);
        return pct(reducedSlice, ct.reducedRatePercent()).add(pct(standardSlice, ct.standardRatePercent()))
            .setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal applyTreasuryAndScpi(BigDecimal baseRetained, BigDecimal scpiUsufruitNet,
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

    static BigDecimal holdingNetCash(BigDecimal distributable, OptimizationsInput opt, TaxYearRules rules, List<FormulaLine> trail) {
        boolean integration = Boolean.TRUE.equals(opt.holdingIntegrationFiscale());
        BigDecimal qpfcPct = integration ? rules.holding().integrationFiscaleQpfcPercent() : rules.holding().mereFilleQpfcPercent();
        BigDecimal qpfcTax = computeCorporateTax(pct(distributable, qpfcPct), rules.corporateTax());
        BigDecimal overhead = nz(opt.holdingOverheadAnnual()).signum() > 0 ? nz(opt.holdingOverheadAnnual()) : new BigDecimal("2500");
        BigDecimal net = distributable.subtract(qpfcTax).subtract(overhead).max(ZERO);
        trail.add(new FormulaLine("HOLDING", "Remontée Holding (QPFC " + qpfcPct + "% + frais)", distributable, qpfcPct,
            qpfcTax.add(overhead).negate(), integration ? "art. 223 A CGI" : "art. 145 & 216 CGI"));
        return net;
    }

    static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v.max(ZERO);
    }

    static BigDecimal pct(BigDecimal base, BigDecimal ratePercent) {
        return base.multiply(ratePercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }
}
