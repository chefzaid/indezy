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
import java.util.ArrayList;
import java.util.List;

/**
 * Evaluates all statutory French freelance tax and remuneration optimization levers, enforcing strict legal
 * eligibility rules per status (solo vs. >=1 employee vs. Portage vs. Micro).
 */
final class SimulatorOptimizations {

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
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

    private static final class Acc {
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

        applyMobilityAndHome(acc, status, realExpensesAllowed, employeeEligible, exp, rules);
        applyEmployeePayroll(acc, status, rem, rules);
        applyBenefitsAndMay(acc, status, realExpensesAllowed, employeeEligible, opt, rules);
        applySavingsAndRetirement(acc, status, realExpensesAllowed, employeeEligible, grossSalaryOrRem, opt, rules);
        applyInnovationIpAndNiches(acc, status, annualCaHt, opt, rules);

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
    private static BigDecimal statusWedge(LegalStatus status) {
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

    private static void applyMobilityAndHome(Acc acc, LegalStatus status, boolean realExpensesAllowed,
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

    private static void applyCompanyVehicle(Acc acc, LegalStatus status, ExpensesInput exp,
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
        // Personal mobility benefit enjoyed by founder (annual car cost minus social/AEN friction)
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

    private static void applyEmployeePayroll(Acc acc, LegalStatus status, RemunerationInput rem, TaxYearRules rules) {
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

    private static void applyBenefitsAndMay(Acc acc, LegalStatus status, boolean realExpensesAllowed,
                                            boolean employeeEligible, OptimizationsInput opt, TaxYearRules rules) {
        BigDecimal cesu = nz(opt.cesuAnnual()).min(rules.benefits().cesuAnnualCap());
        if (cesu.signum() > 0 && (isCompany(status) || isPortageLike(status))) {
            acc.deductible = acc.deductible.add(cesu);
            acc.perks = acc.perks.add(cesu);
            // art. 244 quater F CGI: 25% Crédit d'Impôt Famille strictly requires >= 1 employee (excluded for solo directors)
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
            // Solo directors (no employees): URSSAF social & IR exemption is capped at 30% monthly gross SMIC (~560 EUR/yr)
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

    private static void applySavingsAndRetirement(Acc acc, LegalStatus status, boolean realExpensesAllowed,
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
                // Loi Madelin (art. 154 bis CGI): deductible from BNC/IS, reintegrated into TNS social base (art. L131-6 CSS)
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

    private static void applyInnovationIpAndNiches(Acc acc, LegalStatus status, BigDecimal annualCaHt,
                                                   OptimizationsInput opt, TaxYearRules rules) {
        if (isCompany(status)) {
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
                // Temporary usufruct expires at €0 value: net annual wealth gain is rent after IS minus capital amortization.
                BigDecimal netAnnualWealth = annualRent.subtract(isOnUsufruit).subtract(annualAmort).max(BigDecimal.ZERO);
                acc.scpiUsufruitAnnualNet = acc.scpiUsufruitAnnualNet.add(netAnnualWealth);
                acc.trail.add(new FormulaLine("PATRIMOINE", "Usufruit temporaire SCPI (" + duration + " ans, amorti à 100%)",
                    usufruit, yieldPct, netAnnualWealth, "Démembrement trésorerie IS"));
                acc.deltas.add(new OptimizationDelta("SCPI_USUFRUIT", "Usufruit temporaire SCPI",
                    netAnnualWealth, true, "Loyers nets d'IS et d'amortissement (" + annualAmort + " €/an)"));
            }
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

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v.max(BigDecimal.ZERO);
    }

    private static BigDecimal pct(BigDecimal base, BigDecimal ratePercent) {
        return base.multiply(ratePercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }
}
