package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationDelta;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.tax.KilometreScale;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static dev.swirlit.indezy.simulator.SimulatorOptimizations.HUNDRED;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.TWELVE;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.employeeEmployerRate;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.isCompany;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.isPortageLike;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.nz;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.pct;
import static dev.swirlit.indezy.simulator.SimulatorOptimizations.statusWedge;

/**
 * Mobility, company vehicle, home office, employee payroll, and employee-benefit (CESU, ANCV, FMD, May/CSE, crèche)
 * optimization levers extracted from {@link SimulatorOptimizations}.
 */
final class SimulatorMobilityAndBenefits {

    private SimulatorMobilityAndBenefits() {
    }

    static void applyMobilityAndHome(SimulatorOptimizations.Acc acc, LegalStatus status, boolean realExpensesAllowed,
                                     boolean employeeEligible, ExpensesInput exp, TaxYearRules rules) {
        BigDecimal wedge = statusWedge(status);
        int km = exp.kmPerYear() == null ? 0 : Math.max(0, exp.kmPerYear());
        if (km > 0) {
            VehicleType vType = exp.vehicleType() == null ? VehicleType.CAR : exp.vehicleType();
            BigDecimal ik = KilometreScale.amount(vType, exp.vehicleHorsepower(), BigDecimal.valueOf(km),
                Boolean.TRUE.equals(exp.vehicleElectric()));
            if (realExpensesAllowed) {
                acc.deductible = acc.deductible.add(ik);
                acc.perks = acc.perks.add(ik);
                acc.ikAmount = acc.ikAmount.add(ik);
                acc.trail.add(new FormulaLine("MOBILITY", "Indemnités kilométriques (IK)", BigDecimal.valueOf(km), null, ik, "BOI-BAREME-000001"));
                acc.deltas.add(new OptimizationDelta("IK", "Indemnités kilométriques",
                    ik.multiply(wedge).setScale(2, RoundingMode.HALF_UP), true, "0% charges & 0% IR"));
            } else {
                acc.deltas.add(new OptimizationDelta("IK", "Indemnités kilométriques", BigDecimal.ZERO, false, "Non déductible en Micro-entreprise"));
            }
        }

        applyCompanyVehicle(acc, status, exp, rules, wedge);
        applyBikeAndGrandDeplacement(acc, status, employeeEligible, exp, rules, wedge);
        applyMealsAndHomeOffice(acc, realExpensesAllowed, exp, rules);
    }

    private static void applyBikeAndGrandDeplacement(SimulatorOptimizations.Acc acc, LegalStatus status, boolean employeeEligible,
                                                     ExpensesInput exp, TaxYearRules rules, BigDecimal wedge) {
        BigDecimal bikeLease = nz(exp.companyBikeLeaseAnnual());
        if (bikeLease.signum() > 0 && isCompany(status)) {
            acc.deductible = acc.deductible.add(bikeLease);
            acc.perks = acc.perks.add(bikeLease);
            // art. 220 undecies A CGI: 25% IS reduction strictly requires bikes put at the disposal of employees
            BigDecimal bikeCredit = employeeEligible ? pct(bikeLease, rules.vehicles().companyBikeTaxCreditPercent()) : BigDecimal.ZERO;
            acc.isCredits = acc.isCredits.add(bikeCredit);
            if (employeeEligible) {
                acc.trail.add(new FormulaLine("MOBILITY", "Vélo de fonction (0% AEN + 25% réduction IS)", bikeLease,
                    rules.vehicles().companyBikeTaxCreditPercent(), bikeCredit, "art. 220 undecies A CGI"));
                acc.deltas.add(new OptimizationDelta("COMPANY_BIKE", "Vélo de fonction LLD",
                    bikeLease.multiply(wedge).add(bikeCredit).setScale(2, RoundingMode.HALF_UP), true, "0% AEN + 25% réduction IS (≥ 1 salarié)"));
            } else {
                acc.trail.add(new FormulaLine("MOBILITY", "Vélo de fonction (loyer déductible, 0% réduction IS sans salarié)", bikeLease,
                    null, bikeLease, "art. 220 undecies A CGI"));
                acc.alerts.add(new ComplianceAlert("INFO", "COMPANY_BIKE_IS_REQUIRES_EMPLOYEE",
                    "La réduction d'IS de 25 % pour flotte de vélos (art. 220 undecies A CGI) exige au moins 1 salarié. En dirigeant seul, seul le loyer pro reste déductible.",
                    "art. 220 undecies A CGI"));
                acc.deltas.add(new OptimizationDelta("COMPANY_BIKE", "Vélo de fonction LLD",
                    bikeLease.multiply(wedge).setScale(2, RoundingMode.HALF_UP), true, "Déductible (réduction IS 25% réservée aux sociétés avec salarié)"));
            }
        }

        int gdDays = exp.grandDeplacementDays() == null ? 0 : Math.max(0, exp.grandDeplacementDays());
        if (gdDays > 0) {
            if (employeeEligible) {
                BigDecimal dailyLodging = Boolean.FALSE.equals(exp.grandDeplacementParis()) ?
                    rules.grandDeplacement().lodgingProvince() : rules.grandDeplacement().lodgingParisIdf();
                BigDecimal dailyTotal = rules.grandDeplacement().mealAllowance().multiply(BigDecimal.valueOf(2)).add(dailyLodging);
                int monthNum = exp.grandDeplacementMonthNumber() == null ? 1 : Math.max(1, exp.grandDeplacementMonthNumber());
                BigDecimal factor = monthNum >= 25 ?
                    BigDecimal.ONE.subtract(rules.grandDeplacement().discountAfterMonth24Percent().divide(HUNDRED, 4, RoundingMode.HALF_UP)) :
                    monthNum >= 4 ?
                    BigDecimal.ONE.subtract(rules.grandDeplacement().discountAfterMonth3Percent().divide(HUNDRED, 4, RoundingMode.HALF_UP)) :
                    BigDecimal.ONE;
                BigDecimal gdAmount = dailyTotal.multiply(BigDecimal.valueOf(gdDays)).multiply(factor).setScale(2, RoundingMode.HALF_UP);
                acc.deductible = acc.deductible.add(gdAmount);
                acc.perks = acc.perks.add(gdAmount);
                acc.grandDeplacementAmount = acc.grandDeplacementAmount.add(gdAmount);
                acc.trail.add(new FormulaLine("MOBILITY", "Frais de Grand Déplacement URSSAF (salarié / Portage)", BigDecimal.valueOf(gdDays),
                    factor.multiply(HUNDRED), gdAmount, "BOSS / URSSAF 2026"));
                acc.deltas.add(new OptimizationDelta("GRAND_DEPLACEMENT", "Indemnités Grand Déplacement",
                    gdAmount.multiply(new BigDecimal("0.50")).setScale(2, RoundingMode.HALF_UP), true, "≥ 50 km & ≥ 1h30 trajet (Portage / salarié)"));
            } else if (isCompany(status)) {
                acc.alerts.add(new ComplianceAlert("WARNING", "GRAND_DEPLACEMENT_REEL_MANDATAIRE",
                    "Mandataire social seul : les forfaits URSSAF de grand déplacement sont réservés aux salariés (BOSS). Remboursez l'hôtel et les repas aux frais réels sur justificatifs.",
                    "BOSS / URSSAF"));
                acc.deltas.add(new OptimizationDelta("GRAND_DEPLACEMENT", "Forfaits Grand Déplacement URSSAF",
                    BigDecimal.ZERO, false, "Réservé Portage / salariés (frais réels en dirigeant seul)"));
            }
        }
    }

    private static void applyMealsAndHomeOffice(SimulatorOptimizations.Acc acc, boolean realExpensesAllowed,
                                                ExpensesInput exp, TaxYearRules rules) {
        int mealDays = exp.mealAloneDays() == null ? 0 : Math.max(0, exp.mealAloneDays());
        if (mealDays > 0 && realExpensesAllowed) {
            BigDecimal avgTtc = exp.soloMealAvgTtc() == null ? rules.mealDeduction().dailyCeiling() :
                nz(exp.soloMealAvgTtc()).min(rules.mealDeduction().dailyCeiling());
            BigDecimal perDay = avgTtc.subtract(rules.mealDeduction().homeMealValue()).max(BigDecimal.ZERO);
            BigDecimal mealDeductible = perDay.multiply(BigDecimal.valueOf(mealDays)).setScale(2, RoundingMode.HALF_UP);
            acc.deductible = acc.deductible.add(mealDeductible);
            acc.soloMealsDeductible = acc.soloMealsDeductible.add(mealDeductible);
            acc.trail.add(new FormulaLine("EXPENSES", "Frais supplémentaires de repas (" + perDay + " €/j)",
                BigDecimal.valueOf(mealDays), null, mealDeductible, "DGFiP 2026"));
        }

        BigDecimal homeUtils = nz(exp.homeOfficeUtilitiesAnnual());
        BigDecimal homeRentAnnual = nz(exp.homeOfficeRentMonthly()).multiply(TWELVE);
        if (realExpensesAllowed && homeUtils.signum() > 0) {
            acc.deductible = acc.deductible.add(homeUtils);
            acc.perks = acc.perks.add(homeUtils);
            acc.homeOfficeUtilities = acc.homeOfficeUtilities.add(homeUtils);
            acc.trail.add(new FormulaLine("HOME_OFFICE", "Quote-part charges domicile (remboursement net)",
                homeUtils, null, homeUtils, "Convention d'occupation"));
        }
        if (realExpensesAllowed && homeRentAnnual.signum() > 0) {
            BigDecimal abatement = rules.realEstate().microFoncierAbatementPercent().divide(HUNDRED, 4, RoundingMode.HALF_UP);
            BigDecimal taxableRental = homeRentAnnual.multiply(BigDecimal.ONE.subtract(abatement)).setScale(2, RoundingMode.HALF_UP);
            BigDecimal rentalPs = pct(taxableRental, rules.flatTax().socialLeviesPercent());
            acc.deductible = acc.deductible.add(homeRentAnnual);
            acc.homeRentPersonalGross = acc.homeRentPersonalGross.add(homeRentAnnual);
            acc.homeRentTaxableIrBase = acc.homeRentTaxableIrBase.add(taxableRental);
            acc.homeRentPs = acc.homeRentPs.add(rentalPs);
            acc.trail.add(new FormulaLine("HOME_OFFICE", "Loyer bureau domicile (Micro-foncier 30% + IR + " +
                rules.flatTax().socialLeviesPercent() + "% PS)", homeRentAnnual,
                rules.flatTax().socialLeviesPercent(), rentalPs.negate(), "art. 32 CGI"));
            if (homeRentAnnual.compareTo(rules.realEstate().microFoncierCap()) > 0) {
                acc.alerts.add(new ComplianceAlert("INFO", "HOME_RENT_MICRO_FONCIER_CAP",
                    "Loyer annuel > " + rules.realEstate().microFoncierCap() +
                        " € : régime réel foncier obligatoire au-delà du plafond Micro-foncier.", "art. 32 CGI"));
            }
        }
    }

    private static void applyCompanyVehicle(SimulatorOptimizations.Acc acc, LegalStatus status, ExpensesInput exp,
                                            TaxYearRules rules, BigDecimal wedge) {
        BigDecimal annualCost = nz(exp.companyVehicleAnnualCost());
        if (annualCost.signum() <= 0 || !isCompany(status)) {
            return;
        }
        int co2 = exp.companyVehicleCo2Grams() == null ? 0 : Math.max(0, exp.companyVehicleCo2Grams());
        boolean isEv = co2 == 0;
        boolean ecoScore = isEv && !Boolean.FALSE.equals(exp.companyVehicleElectricEcoScore());
        BigDecimal purchasePrice = nz(exp.companyVehiclePurchasePrice());
        BigDecimal andCap = exp.companyVehicleAndCap() != null && exp.companyVehicleAndCap().signum() > 0 ?
            exp.companyVehicleAndCap() :
            co2 < 20 ? rules.vehicles().andCapElectric() :
            co2 < 50 ? rules.vehicles().andCapLowCo2() :
            co2 <= 130 ? rules.vehicles().andCapMidCo2() : rules.vehicles().andCapHighCo2();
        BigDecimal annualAnd = purchasePrice.compareTo(andCap) > 0 ?
            purchasePrice.subtract(andCap).divide(BigDecimal.valueOf(5), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal tvs = co2 <= 20 ? BigDecimal.ZERO :
            co2 <= 100 ? new BigDecimal("150") :
            co2 <= 130 ? new BigDecimal("450") :
            co2 <= 160 ? new BigDecimal("1200") : new BigDecimal("2800");

        // BOSS 2026 forfaitaire AEN (30% of annual LLD/cost); EV eco-score 2025-2027: 70% abatement capped at €4,641.60/yr
        BigDecimal rawAen = pct(annualCost, new BigDecimal("30"));
        BigDecimal evAbatement = ecoScore ?
            pct(rawAen, rules.vehicles().evAenAbatementPercent()).min(rules.vehicles().evAenForfaitCap()) : BigDecimal.ZERO;
        BigDecimal taxableAen = rawAen.subtract(evAbatement).max(BigDecimal.ZERO);
        BigDecimal aenSocial = pct(taxableAen, new BigDecimal("45"));

        BigDecimal netDeductible = annualCost.subtract(annualAnd).max(BigDecimal.ZERO);
        acc.deductible = acc.deductible.add(netDeductible);
        acc.companyNonDeductibleOutlay = acc.companyNonDeductibleOutlay.add(annualAnd).add(tvs);
        acc.companyVehicleAenTaxable = acc.companyVehicleAenTaxable.add(taxableAen);
        acc.companyVehicleAenSocial = acc.companyVehicleAenSocial.add(aenSocial);
        acc.companyVehicleAndReintegration = acc.companyVehicleAndReintegration.add(annualAnd);
        acc.companyVehicleTvs = acc.companyVehicleTvs.add(tvs);
        acc.perks = acc.perks.add(annualCost);
        acc.trail.add(new FormulaLine("MOBILITY", ecoScore ?
            "Véhicule société 100% Électrique (AEN -70% plaf. 4 641,60 €, 0 € TVS)" :
            "Véhicule société (AND " + annualAnd + " €, TVS " + tvs + " €, AEN " + taxableAen + " €)",
            annualCost, null, annualCost, "Arrêté 25 fév. 2025 / BOSS 2026"));
        BigDecimal netDelta = annualCost.multiply(wedge).subtract(aenSocial).subtract(tvs).setScale(2, RoundingMode.HALF_UP);
        acc.deltas.add(new OptimizationDelta("COMPANY_VEHICLE",
            ecoScore ? "Véhicule de société Électrique (-70% AEN)" : "Véhicule de société",
            netDelta, true, ecoScore ? "Abattement AEN 70% + 0 € TVS + recharge exonérée" : "AND + TVS + AEN 30%"));
    }

    static void applyEmployeePayroll(SimulatorOptimizations.Acc acc, LegalStatus status, RemunerationInput rem, TaxYearRules rules) {
        BigDecimal empGross = nz(rem.employeeAnnualGross());
        if (isCompany(status) && Boolean.TRUE.equals(rem.hasEmployee()) && empGross.signum() > 0) {
            BigDecimal rate = employeeEmployerRate(empGross, rules.smicAnnualGross());
            BigDecimal empEmployerCharges = pct(empGross, rate);
            BigDecimal empTotalCost = empGross.add(empEmployerCharges);
            acc.deductible = acc.deductible.add(empTotalCost);
            acc.trail.add(new FormulaLine("STAFF", "Masse salariale salarié (brut + charges patronales)",
                empGross, rate, empTotalCost.negate(), "URSSAF / art. L241-13 CSS"));
        }
    }

    static void applyBenefitsAndMay(SimulatorOptimizations.Acc acc, LegalStatus status, boolean realExpensesAllowed,
                                    boolean employeeEligible, OptimizationsInput opt, TaxYearRules rules) {
        BigDecimal cesu = nz(opt.cesuAnnual()).min(rules.benefits().cesuAnnualCap());
        if (cesu.signum() > 0 && (isCompany(status) || isPortageLike(status))) {
            acc.deductible = acc.deductible.add(cesu);
            acc.perks = acc.perks.add(cesu);
            BigDecimal cif = (isCompany(status) && employeeEligible) ?
                pct(cesu, rules.benefits().cesuFamilyTaxCreditPercent()) : BigDecimal.ZERO;
            acc.isCredits = acc.isCredits.add(cif);
            if (cif.signum() > 0) {
                acc.trail.add(new FormulaLine("BENEFITS", "CESU préfinancé + 25% CIF (≥ 1 salarié)", cesu,
                    rules.benefits().cesuFamilyTaxCreditPercent(), cesu.add(cif), "art. L7233-5 / 244 quater F CGI"));
                acc.deltas.add(new OptimizationDelta("CESU", "CESU Préfinancé",
                    cesu.multiply(new BigDecimal("0.45")).add(cif).setScale(2, RoundingMode.HALF_UP), true, "0% charges/IR + 25% CIF"));
            } else {
                acc.trail.add(new FormulaLine("BENEFITS", "CESU préfinancé (0% charges & IR, sans CIF en dirigeant seul)", cesu,
                    null, cesu, "art. L7233-5 C. trav. / BOI-BIC-CHG-40-50-10"));
                if (isCompany(status)) {
                    acc.alerts.add(new ComplianceAlert("INFO", "CESU_CIF_REQUIRES_EMPLOYEE",
                        "CESU préfinancé exonéré (max 2 591 €/an) autorisé en dirigeant seul, mais le Crédit d'Impôt Famille de 25 % (art. 244 quater F CGI) exige au moins 1 salarié.",
                        "art. 244 quater F CGI"));
                }
                acc.deltas.add(new OptimizationDelta("CESU", "CESU Préfinancé",
                    cesu.multiply(new BigDecimal("0.45")).setScale(2, RoundingMode.HALF_UP), true, "Éligible dirigeant solo & Portage (0% charges & IR)"));
            }
        }

        BigDecimal rawAncv = nz(opt.ancvAnnual());
        if (rawAncv.signum() > 0 && realExpensesAllowed) {
            BigDecimal effectiveCap = employeeEligible ? rules.benefits().ancvFiscalCap() : rules.benefits().ancvSocialCap();
            BigDecimal ancv = rawAncv.min(effectiveCap);
            acc.deductible = acc.deductible.add(ancv);
            BigDecimal csg = pct(ancv.min(rules.benefits().ancvSocialCap()), new BigDecimal("9.7"));
            acc.perks = acc.perks.add(ancv.subtract(csg).max(BigDecimal.ZERO));
            acc.trail.add(new FormulaLine("BENEFITS", employeeEligible ?
                "Chèques-Vacances ANCV (salarié / Portage)" : "Chèques-Vacances ANCV (plafond dirigeant 30% SMIC)",
                ancv, new BigDecimal("9.7"), ancv.subtract(csg).max(BigDecimal.ZERO), "URSSAF / ANCV 2026"));
            if (!employeeEligible && rawAncv.compareTo(effectiveCap) > 0) {
                acc.alerts.add(new ComplianceAlert("INFO", "ANCV_SOLO_CAP_30_SMIC",
                    "Dirigeant sans salarié : l'exonération ANCV est plafonnée à 30 % du SMIC mensuel brut (" + effectiveCap +
                        " €/an, hors CSG-CRDS 9,7 %). L'excédent serait soumis à cotisations et IR.",
                    "URSSAF / art. L411-9 C. tourisme"));
            }
        }

        applyDailyPerksMayAndCreche(acc, status, employeeEligible, opt, rules);
    }

    private static void applyDailyPerksMayAndCreche(SimulatorOptimizations.Acc acc, LegalStatus status,
                                                    boolean employeeEligible, OptimizationsInput opt, TaxYearRules rules) {
        BigDecimal fmd = nz(opt.fmdAnnual()).min(nz(opt.transitPassAnnual()).signum() > 0 ?
            rules.benefits().fmdCombinedCap() : rules.benefits().fmdSoloCap());
        BigDecimal transitEmployer = nz(opt.transitPassAnnual()).multiply(new BigDecimal("0.50")).setScale(2, RoundingMode.HALF_UP);
        int remoteDays = opt.remoteDaysPerWeek() == null ? 0 : Math.min(5, Math.max(0, opt.remoteDaysPerWeek()));
        BigDecimal remoteAllowance = rules.benefits().remoteMonthlyPerWeeklyDay()
            .multiply(BigDecimal.valueOf(remoteDays)).min(rules.benefits().remoteMonthlyMax()).multiply(TWELVE);
        BigDecimal dailyPerks = fmd.add(transitEmployer).add(remoteAllowance);
        if (dailyPerks.signum() > 0) {
            if (employeeEligible) {
                acc.deductible = acc.deductible.add(dailyPerks);
                acc.perks = acc.perks.add(dailyPerks);
                acc.trail.add(new FormulaLine("BENEFITS", "FMD, transport 50% & forfait télétravail URSSAF",
                    dailyPerks, null, dailyPerks, "BOSS / URSSAF 2026"));
            } else if (isCompany(status)) {
                acc.alerts.add(new ComplianceAlert("WARNING", "DAILY_PERKS_REQUIRE_EMPLOYEE",
                    "FMD, forfait télétravail URSSAF et prise en charge 50 % Navigo sont réservés aux salariés (Portage ou ≥ 1 salarié). " +
                        "En mandataire social seul, utilisez les frais réels justifiés (quote-part domicile, IK).",
                    "BOSS / URSSAF"));
                acc.deltas.add(new OptimizationDelta("FMD", "FMD / Télétravail forfaitaire / Transport 50%",
                    BigDecimal.ZERO, false, "Réservé Portage / salariés (frais réels en dirigeant seul)"));
            }
        }

        BigDecimal mayBudget = nz(opt.mayBudgetAnnual());
        if (Boolean.TRUE.equals(opt.mayCseEnabled()) || mayBudget.signum() > 0) {
            int giftEvents = opt.chequesCadeauxEvents() == null ? 0 : Math.min(11, Math.max(0, opt.chequesCadeauxEvents()));
            BigDecimal gifts = rules.benefits().giftVoucherCapPerEvent().multiply(BigDecimal.valueOf(giftEvents));
            BigDecimal culture = nz(opt.chequesCultureAnnual());
            int trDays = opt.titresRestaurantDays() == null ? 0 : Math.min(230, Math.max(0, opt.titresRestaurantDays()));
            BigDecimal trEmployer = rules.benefits().mealVoucherEmployerMaxPerDay().multiply(BigDecimal.valueOf(trDays));
            BigDecimal maySaas = nz(opt.maySaasMonthly()).multiply(TWELVE);
            BigDecimal itemizedMay = gifts.add(culture).add(trEmployer);
            BigDecimal totalMay = mayBudget.signum() > 0 ? mayBudget.max(itemizedMay) : itemizedMay;
            if (employeeEligible) {
                if (totalMay.signum() > 0) {
                    acc.deductible = acc.deductible.add(totalMay).add(maySaas);
                    acc.perks = acc.perks.add(totalMay);
                    acc.trail.add(new FormulaLine("MAY_CSE",
                        "Cagnotte May.fr / CSE (TR, cadeaux, culture, sport/loisirs)",
                        totalMay, null, totalMay.subtract(maySaas), "URSSAF / May.fr"));
                    if (isCompany(status)) {
                        acc.alerts.add(new ComplianceAlert("INFO", "MAY_COLLECTIVE_RULE",
                            "Cagnotte May.fr en société : attribution collective et non discriminatoire obligatoire pour les salariés " +
                                "(respect des plafonds URSSAF par enveloppe : TR 7,32 €/j, cadeaux 200 €/événement, culture non plafonnée).",
                            "BOSS / URSSAF"));
                    }
                    acc.deltas.add(new OptimizationDelta("MAY_CSE", "Cagnotte May.fr / CSE",
                        totalMay.multiply(new BigDecimal("0.45")).subtract(maySaas).setScale(2, RoundingMode.HALF_UP),
                        true, isPortageLike(status) ? "Inclus en Portage salarial" : "Débloqué avec ≥ 1 salarié"));
                }
            } else {
                acc.alerts.add(new ComplianceAlert("WARNING", "MAY_REQUIRES_EMPLOYEE",
                    "May.fr / CSE (cagnotte avantages, chèques cadeaux, culture, titres-restaurant) requiert le Portage salarial " +
                        "ou au moins 1 salarié hors dirigeant.",
                    "BOSS / URSSAF"));
                acc.deltas.add(new OptimizationDelta("MAY_CSE", "Cagnotte May.fr / CSE",
                    BigDecimal.ZERO, false, "Requiert Portage ou ≥ 1 salarié"));
            }
        }

        BigDecimal creche = nz(opt.crecheAnnual());
        if (creche.signum() > 0 && isCompany(status)) {
            if (employeeEligible) {
                acc.deductible = acc.deductible.add(creche);
                acc.perks = acc.perks.add(creche);
                BigDecimal crecheCredit = pct(creche, rules.benefits().crecheTaxCreditPercent());
                acc.isCredits = acc.isCredits.add(crecheCredit);
                acc.trail.add(new FormulaLine("BENEFITS", "Crèche d'entreprise (50% CIF)", creche,
                    rules.benefits().crecheTaxCreditPercent(), crecheCredit, "art. 244 quater F CGI"));
            } else {
                acc.alerts.add(new ComplianceAlert("WARNING", "CRECHE_REQUIRES_EMPLOYEE",
                    "La crèche d'entreprise et le Crédit d'Impôt Famille de 50 % (art. 244 quater F CGI) exigent au moins 1 salarié (risque d'avantage en nature occulte / ABS en dirigeant seul).",
                    "art. 244 quater F CGI / BOFiP"));
                acc.deltas.add(new OptimizationDelta("CRECHE", "Crèche d'entreprise",
                    BigDecimal.ZERO, false, "Requiert ≥ 1 salarié (art. 244 quater F CGI)"));
            }
        }
    }
}
