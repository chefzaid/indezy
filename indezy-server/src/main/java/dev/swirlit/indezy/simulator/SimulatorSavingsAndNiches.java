package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationDelta;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static dev.swirlit.indezy.simulator.SimulatorOptimizations.HUNDRED;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.isCompany;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.isCorporateTaxCompany;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.isPortageLike;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.isTns;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.nz;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.pct;

/**
 * Employee savings, retirement (PER, Madelin, VPLR), innovation/IP (art, mécénat, CIR/CII, trademark royalties,
 * IP Box, SCPI usufruit), and personal tax niches (Girardin, dons) extracted from {@link SimulatorOptimizations}.
 */
final class SimulatorSavingsAndNiches {

    private SimulatorSavingsAndNiches() {
    }

    static void applySavingsAndRetirement(SimulatorOptimizations.Acc acc, LegalStatus status, boolean realExpensesAllowed,
                                          boolean employeeEligible, BigDecimal grossSalaryOrRem,
                                          OptimizationsInput opt, TaxYearRules rules) {
        BigDecimal pee = nz(opt.peeEmployerAbondement()).min(rules.pass().multiply(rules.benefits().peeEmployerMaxPassShare()));
        BigDecimal percol = nz(opt.percolEmployerAbondement()).min(rules.pass().multiply(rules.benefits().percolEmployerMaxPassShare()));
        BigDecimal interessement = nz(opt.interessementAmount()).min(rules.pass().multiply(rules.benefits().interessementIndividualPassShare()));
        BigDecimal rawPpv = nz(opt.ppvAmount());
        BigDecimal ppvCap = interessement.signum() > 0 ? rules.benefits().ppvEnhancedCap() : rules.benefits().ppvStandardCap();
        BigDecimal ppv = rawPpv.min(ppvCap);
        BigDecimal totalEpargne = pee.add(percol).add(interessement).add(ppv);
        if (totalEpargne.signum() > 0) {
            if (employeeEligible) {
                if (rawPpv.compareTo(ppvCap) > 0 && interessement.signum() == 0) {
                    acc.alerts.add(new ComplianceAlert("INFO", "PPV_CAP_3000_WITHOUT_INTERESSEMENT",
                        "Prime de Partage de la Valeur plafonnée à 3 000 €/an sans accord d'intéressement (6 000 € avec intéressement).",
                        "Loi 2022-1158 / URSSAF"));
                }
                BigDecimal csgCrds = pct(pee.add(percol).add(interessement), new BigDecimal("9.7"));
                acc.deductible = acc.deductible.add(totalEpargne);
                acc.savings = acc.savings.add(totalEpargne.subtract(csgCrds).max(BigDecimal.ZERO));
                acc.trail.add(new FormulaLine("SAVINGS", "Épargne salariale (PEE/PERCOL/Intéressement/PPV)",
                    totalEpargne, new BigDecimal("9.7"), totalEpargne.subtract(csgCrds), "0% forfait social < 50 sal."));
                acc.deltas.add(new OptimizationDelta("EPARGNE_SALARIALE", "PEE / PERCOL / Intéressement",
                    totalEpargne.multiply(new BigDecimal("0.42")).setScale(2, RoundingMode.HALF_UP), true, "0% IR, 0% forfait social"));
            } else {
                acc.alerts.add(new ComplianceAlert("WARNING", "EPARGNE_REQUIRES_EMPLOYEE",
                    "PEE, PERCOL et Intéressement nécessitent au moins 1 salarié (ou le Portage salarial).", "Code du travail L3332-2"));
                acc.deltas.add(new OptimizationDelta("EPARGNE_SALARIALE", "PEE / PERCOL / Intéressement",
                    BigDecimal.ZERO, false, "Requiert Portage ou ≥ 1 salarié"));
            }
        }

        BigDecimal perIn = nz(opt.perIndividuelContribution());
        if (perIn.signum() > 0) {
            BigDecimal eightPass = rules.pass().multiply(BigDecimal.valueOf(8));
            BigDecimal perFloor = rules.pass().multiply(rules.benefits().perMadelinBasePassShare());
            BigDecimal annualCap = pct(grossSalaryOrRem.min(eightPass), rules.benefits().perSalariePercent())
                .max(perFloor).min(rules.benefits().perSalarieMaxCap());
            BigDecimal totalCap = annualCap.add(nz(opt.perUnusedCarryForward()));
            BigDecimal allowedPer = perIn.min(totalCap);
            acc.irDeduction = acc.irDeduction.add(allowedPer);
            acc.savings = acc.savings.add(allowedPer);
            acc.personalCashOutlay = acc.personalCashOutlay.add(allowedPer);
            acc.trail.add(new FormulaLine("RETIREMENT", "PER Individuel (déductible IR, report 5 ans)",
                allowedPer, null, allowedPer, "art. 163 quatervicies CGI"));
            if (perIn.compareTo(totalCap) > 0) {
                acc.alerts.add(new ComplianceAlert("INFO", "PER_CAP_APPLIED",
                    "Versement PER Individuel plafonné à " + totalCap + " € (plafond annuel + report disponible).",
                    "art. 163 quatervicies CGI"));
            }
        }

        BigDecimal perMadelin = nz(opt.perMadelinContribution());
        if (perMadelin.signum() > 0) {
            if (isTns(status)) {
                BigDecimal eightPass = rules.pass().multiply(BigDecimal.valueOf(8));
                BigDecimal cappedRem = grossSalaryOrRem.min(eightPass);
                BigDecimal tranche1 = pct(cappedRem, new BigDecimal("10"));
                BigDecimal tranche2 = pct(cappedRem.subtract(rules.pass()).max(BigDecimal.ZERO), new BigDecimal("15"));
                BigDecimal floor = rules.pass().multiply(rules.benefits().perMadelinBasePassShare());
                BigDecimal madelinCap = tranche1.add(tranche2).max(floor).min(rules.benefits().perMadelinMaxCap());
                BigDecimal allowedMadelin = perMadelin.min(madelinCap);
                acc.deductible = acc.deductible.add(allowedMadelin);
                acc.savings = acc.savings.add(allowedMadelin);
                acc.madelinTnsReintegration = acc.madelinTnsReintegration.add(allowedMadelin);
                acc.trail.add(new FormulaLine("RETIREMENT", "PER Madelin TNS (déduit société, réintégré assiette TNS)",
                    allowedMadelin, null, allowedMadelin, "art. 154 bis CGI"));
                if (perMadelin.compareTo(madelinCap) > 0) {
                    acc.alerts.add(new ComplianceAlert("INFO", "PER_MADELIN_CAP_APPLIED",
                        "Versement PER Madelin TNS plafonné à " + madelinCap + " € (max 88 911 € en 2026).", "art. 154 bis CGI"));
                }
            } else {
                acc.alerts.add(new ComplianceAlert("WARNING", "PER_MADELIN_TNS_ONLY",
                    "Le PER Madelin (art. 154 bis CGI) est réservé aux TNS (EI, EURL, SELARL). Utilisez le PER Individuel.",
                    "art. 154 bis CGI"));
            }
        }

        BigDecimal madelin = nz(opt.madelinMutuellePrevoyance());
        if (madelin.signum() > 0 && realExpensesAllowed) {
            acc.deductible = acc.deductible.add(madelin);
            acc.perks = acc.perks.add(madelin);
            if (isTns(status)) {
                acc.madelinTnsReintegration = acc.madelinTnsReintegration.add(madelin);
                acc.trail.add(new FormulaLine("PROTECTION", "Mutuelle & Prévoyance Madelin TNS (déduit, réintégré assiette TNS)",
                    madelin, null, madelin, "art. 154 bis CGI / L131-6 CSS"));
            } else {
                acc.trail.add(new FormulaLine("PROTECTION", isPortageLike(status) ?
                    "Mutuelle & Prévoyance collective (Portage)" : "Mutuelle & Prévoyance collective (DUE requise en SASU)",
                    madelin, null, madelin, "art. L242-1 CSS"));
            }
        }

        int quartersBought = opt.rachatTrimestresCount() == null ? 0 : Math.min(12, Math.max(0, opt.rachatTrimestresCount()));
        if (quartersBought > 0) {
            BigDecimal costPerQ = opt.rachatTrimestresCostPerQuarter() == null ? new BigDecimal("4500") : nz(opt.rachatTrimestresCostPerQuarter());
            BigDecimal totalVplr = costPerQ.multiply(BigDecimal.valueOf(quartersBought));
            acc.irDeduction = acc.irDeduction.add(totalVplr);
            acc.savings = acc.savings.add(totalVplr);
            acc.personalCashOutlay = acc.personalCashOutlay.add(totalVplr);
            acc.trail.add(new FormulaLine("RETIREMENT", "Rachat de trimestres VPLR (100% déductible IR sans plafond)",
                totalVplr, HUNDRED, totalVplr, "art. 156 CGI"));
        }
    }

    static void applyInnovationIpAndNiches(SimulatorOptimizations.Acc acc, LegalStatus status, BigDecimal annualCaHt,
                                           OptimizationsInput opt, TaxYearRules rules) {
        if (isCompany(status)) {
            applyCompanyInnovationAndPatrimoine(acc, status, annualCaHt, opt, rules);
        }

        BigDecimal standardNiches = nz(opt.personalNichesAmount()).min(rules.personalNiches().standardCap());
        BigDecimal girardinInvest = nz(opt.girardinAmount());
        BigDecimal girardinReduction = BigDecimal.ZERO;
        if (girardinInvest.signum() > 0) {
            BigDecimal remainingCap = rules.personalNiches().extendedCap().subtract(standardNiches).max(BigDecimal.ZERO);
            girardinReduction = pct(girardinInvest, rules.personalNiches().girardinYieldPercent()).min(remainingCap);
            acc.personalCashOutlay = acc.personalCashOutlay.add(girardinInvest);
            acc.trail.add(new FormulaLine("NICHES", "Girardin Industriel (plafond 18 k€, décaissement personnel)", girardinInvest,
                rules.personalNiches().girardinYieldPercent(), girardinReduction, "art. 199 undecies B CGI"));
        }
        BigDecimal dons = nz(opt.donsPersonalAmount());
        BigDecimal donsReduction = BigDecimal.ZERO;
        if (dons.signum() > 0) {
            if (Boolean.TRUE.equals(opt.donsColuche())) {
                BigDecimal colucheSlice = dons.min(rules.personalNiches().donsColucheCap());
                BigDecimal rest = dons.subtract(colucheSlice).max(BigDecimal.ZERO);
                donsReduction = pct(colucheSlice, rules.personalNiches().donsColucheCreditPercent())
                    .add(pct(rest, rules.personalNiches().donsCreditPercent()));
            } else {
                donsReduction = pct(dons, rules.personalNiches().donsCreditPercent());
            }
            acc.personalCashOutlay = acc.personalCashOutlay.add(dons);
            acc.trail.add(new FormulaLine("NICHES", Boolean.TRUE.equals(opt.donsColuche()) ?
                "Dons personnels (75% Coluche / 66%, hors plafond 10 k€)" : "Dons personnels (66%, hors plafond 10 k€)",
                dons, Boolean.TRUE.equals(opt.donsColuche()) ? rules.personalNiches().donsColucheCreditPercent() :
                rules.personalNiches().donsCreditPercent(), donsReduction, "art. 200 CGI"));
        }
        acc.irReduction = standardNiches.add(girardinReduction).add(donsReduction);
        if (standardNiches.signum() > 0) {
            acc.trail.add(new FormulaLine("NICHES", "Niches fiscales IR (plafond 10 k€)", standardNiches, null, standardNiches, "art. 200-0 A CGI"));
        }
    }

    private static void applyCompanyInnovationAndPatrimoine(SimulatorOptimizations.Acc acc, LegalStatus status,
                                                            BigDecimal annualCaHt, OptimizationsInput opt, TaxYearRules rules) {
        BigDecimal art = nz(opt.artPurchaseAnnual());
        if (art.signum() > 0) {
            BigDecimal annualArtCap = rules.innovationArt().artFloorAmount()
                .max(pct(annualCaHt, rules.innovationArt().artRevenuePercent()));
            BigDecimal annualArtDeduction = art.divide(BigDecimal.valueOf(rules.innovationArt().artDeductionYears()), 2, RoundingMode.HALF_UP)
                .min(annualArtCap);
            acc.deductible = acc.deductible.add(annualArtDeduction);
            acc.trail.add(new FormulaLine("ART_INNOVATION", "Œuvre d'art artiste vivant (1/5e/an)", art, null, annualArtDeduction, "art. 238 bis AB CGI"));
            acc.alerts.add(new ComplianceAlert("INFO", "ART_DISPLAY_RULE",
                "L'œuvre d'art doit être exposée dans un lieu accessible au public ou aux salariés pendant 5 ans.", "art. 238 bis AB CGI"));
        }
        BigDecimal mecenat = nz(opt.mecenatAnnual());
        if (mecenat.signum() > 0) {
            BigDecimal mecenatCap = rules.innovationArt().mecenatFloorAmount()
                .max(pct(annualCaHt, rules.innovationArt().mecenatRevenuePercent()));
            BigDecimal eligibleMecenat = mecenat.min(mecenatCap);
            BigDecimal credit = pct(eligibleMecenat, rules.innovationArt().mecenatCreditPercent());
            acc.isCredits = acc.isCredits.add(credit);
            acc.companyNonDeductibleOutlay = acc.companyNonDeductibleOutlay.add(mecenat);
            acc.trail.add(new FormulaLine("ART_INNOVATION", "Mécénat d'entreprise (60% IS, plafond max 20 k€ / 0.5% CA)",
                eligibleMecenat, rules.innovationArt().mecenatCreditPercent(), credit, "art. 238 bis CGI"));
            if (mecenat.compareTo(mecenatCap) > 0) {
                acc.alerts.add(new ComplianceAlert("INFO", "MECENAT_CAP_APPLIED",
                    "Mécénat plafonné à " + mecenatCap + " € (excédent reportable 5 ans).", "art. 238 bis CGI"));
            }
        }
        BigDecimal cir = nz(opt.cirEligibleExpenses());
        if (cir.signum() > 0) {
            BigDecimal credit = pct(cir, rules.innovationArt().cirRatePercent());
            acc.isCredits = acc.isCredits.add(credit);
            acc.trail.add(new FormulaLine("ART_INNOVATION", "Crédit d'Impôt Recherche (CIR 30%)", cir,
                rules.innovationArt().cirRatePercent(), credit, "art. 244 quater B CGI"));
        }
        BigDecimal cii = nz(opt.ciiEligibleExpenses()).min(rules.innovationArt().ciiExpenseCap());
        if (cii.signum() > 0) {
            BigDecimal credit = pct(cii, rules.innovationArt().ciiRatePercent());
            acc.isCredits = acc.isCredits.add(credit);
            acc.trail.add(new FormulaLine("ART_INNOVATION", "Crédit d'Impôt Innovation (CII 20%)", cii,
                rules.innovationArt().ciiRatePercent(), credit, "art. 244 quater B CGI"));
        }
        BigDecimal royaltyRate = isCorporateTaxCompany(status) ? nz(opt.trademarkRoyaltyRate()).min(new BigDecimal("15")) : BigDecimal.ZERO;
        if (royaltyRate.signum() > 0) {
            acc.royaltyExpense = pct(annualCaHt, royaltyRate);
            acc.deductible = acc.deductible.add(acc.royaltyExpense);
            BigDecimal psOnBnc = pct(acc.royaltyExpense.multiply(new BigDecimal("0.66")), rules.flatTax().socialLeviesPercent());
            acc.royaltyPersonalNet = acc.royaltyExpense.subtract(psOnBnc).max(BigDecimal.ZERO);
            acc.trail.add(new FormulaLine("IP", "Redevance de marque (BNC 34% abattement, 0% charges)",
                annualCaHt, royaltyRate, acc.royaltyExpense, "INPI / BNC non-pro"));
            acc.alerts.add(new ComplianceAlert("RISK", "TRADEMARK_AUDIT_GUARD",
                "Redevance de marque : exige un dépôt INPI personnel, un contrat de licence valorisé et une exploitation réelle (risque acte anormal de gestion).",
                "BOFiP / CE"));
        }
        BigDecimal ipBox = isCorporateTaxCompany(status) ? nz(opt.ipBoxEligibleProfit()) : BigDecimal.ZERO;
        if (ipBox.signum() > 0) {
            BigDecimal deltaRate = rules.corporateTax().standardRatePercent().subtract(rules.holding().ipBoxRatePercent());
            acc.ipBoxSavings = pct(ipBox, deltaRate);
            acc.isCredits = acc.isCredits.add(acc.ipBoxSavings);
            acc.trail.add(new FormulaLine("IP", "IP Box logiciels/brevets (IS réduit 10%)", ipBox,
                rules.holding().ipBoxRatePercent(), acc.ipBoxSavings, "art. 238 CGI"));
            acc.deltas.add(new OptimizationDelta("IP_BOX", "IP Box (IS 10%)", acc.ipBoxSavings, true, "art. 238 CGI"));
        }

        BigDecimal usufruit = isCorporateTaxCompany(status) ? nz(opt.usufruitAmount()) : BigDecimal.ZERO;
        if (usufruit.signum() > 0) {
            int duration = opt.usufruitDurationYears() == null ? 10 : Math.max(3, Math.min(20, opt.usufruitDurationYears()));
            BigDecimal keyPct = duration <= 5 ? rules.realEstate().usufruit5YrPercent() :
                duration <= 10 ? rules.realEstate().usufruit10YrPercent() : rules.realEstate().usufruit15YrPercent();
            BigDecimal yieldPct = opt.usufruitGrossYieldPercent() != null && opt.usufruitGrossYieldPercent().signum() > 0 ?
                opt.usufruitGrossYieldPercent() : new BigDecimal("5.5");
            BigDecimal fullValue = usufruit.multiply(HUNDRED).divide(keyPct, 2, RoundingMode.HALF_UP);
            BigDecimal annualRent = pct(fullValue, yieldPct);
            BigDecimal annualAmort = usufruit.divide(BigDecimal.valueOf(duration), 2, RoundingMode.HALF_UP);
            BigDecimal taxableProfit = annualRent.subtract(annualAmort).max(BigDecimal.ZERO);
            BigDecimal isOnUsufruit = pct(taxableProfit, rules.corporateTax().reducedRatePercent());
            BigDecimal netAnnualWealth = annualRent.subtract(isOnUsufruit).subtract(annualAmort).max(BigDecimal.ZERO);
            acc.scpiUsufruitAnnualNet = acc.scpiUsufruitAnnualNet.add(netAnnualWealth);
            acc.trail.add(new FormulaLine("PATRIMOINE", "Usufruit temporaire SCPI (" + duration + " ans, amorti à 100%)",
                usufruit, yieldPct, netAnnualWealth, "Démembrement trésorerie IS"));
            acc.deltas.add(new OptimizationDelta("SCPI_USUFRUIT", "Usufruit temporaire SCPI",
                netAnnualWealth, true, "Loyers nets d'IS et d'amortissement (" + annualAmort + " €/an)"));
        }
    }
}
