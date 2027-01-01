package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.LeversAnalysis;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationDelta;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RecommendedLever;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.tax.TaxParametersRegistry;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Package-private optimization-levers analyzer extracted from {@link SimulatorAnalytics}. */
final class SimulatorLeversAnalyzer {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private SimulatorLeversAnalyzer() {
    }

    static LeversAnalysis analyzeLevers(SimulatorEngine engine, SimulationInput input) {
        if (input.annualRevenueHt().signum() <= 0) {
            return new LeversAnalysis(List.of(), List.of());
        }
        SimulationResult current = engine.simulate(input);
        LegalStatus status = current.status();
        OptimizationsInput opt = input.safeOptimizations();
        ExpensesInput exp = input.safeExpenses();
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());

        List<OptimizationDelta> active = new ArrayList<>();
        List<RecommendedLever> recs = new ArrayList<>();
        boolean employeeEligible = SimulatorOptimizations.hasEmployeeBenefitEligibility(status, input.safeRemuneration());

        analyzeBenefitsAndMayLevers(engine, input, current, rules, active, recs);

        // 4. PER Individuel (art. 163 quatervicies CGI)
        if (nz(opt.perIndividuelContribution()).signum() > 0) {
            BigDecimal gain = deltaWhenZeroed(engine, current, withOpt(input, setPerInd(opt, BigDecimal.ZERO)));
            active.add(new OptimizationDelta("PER_INDIVIDUEL", "PER Individuel", gain, true, "Économie d'IR nette (TMI)"));
        } else {
            BigDecimal suggested = new BigDecimal("4806");
            BigDecimal gain = deltaWhenAdded(engine, current, withOpt(input, setPerInd(opt, suggested)));
            if (gain.signum() > 0) {
                recs.add(new RecommendedLever("PER_INDIVIDUEL", "Verser sur un PER Individuel (4 806 €/an)", "optimizations.perIndividuelContribution",
                    suggested, gain, "Déductible du revenu imposable (gain net immédiat = TMI × versement).", "art. 163 quatervicies CGI"));
            }
        }

        // 5. PER Madelin TNS (art. 154 bis CGI)
        if (SimulatorOptimizations.isTns(status)) {
            if (nz(opt.perMadelinContribution()).signum() > 0) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withOpt(input, setPerMadelin(opt, BigDecimal.ZERO)));
                active.add(new OptimizationDelta("PER_MADELIN", "PER Madelin TNS", gain, true, "Déduit société, réintégré TNS"));
            } else {
                BigDecimal suggested = new BigDecimal("6000");
                BigDecimal gain = deltaWhenAdded(engine, current, withOpt(input, setPerMadelin(opt, suggested)));
                if (gain.signum() > 0) {
                    recs.add(new RecommendedLever("PER_MADELIN", "Activer le PER Madelin TNS (6 000 €/an)", "optimizations.perMadelinContribution",
                        suggested, gain, "Financé directement par l'entreprise (plafond jusqu'à 88 911 € en 2026).", "art. 154 bis CGI"));
                }
            }
        }

        // 6. Indemnités Kilométriques (IK)
        if (!SimulatorOptimizations.isMicro(status)) {
            if (exp.kmPerYear() != null && exp.kmPerYear() > 0) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withExpenses(input, replaceVehicle(exp, 0,
                    exp.companyVehicleAnnualCost(), exp.companyVehiclePurchasePrice(),
                    exp.companyVehicleCo2Grams(), exp.companyVehicleElectricEcoScore())));
                active.add(new OptimizationDelta("IK", "Indemnités kilométriques", gain, true, "0% charges & 0% IR"));
            } else {
                BigDecimal gain = deltaWhenAdded(engine, current, withExpenses(input, replaceVehicle(exp, 4000,
                    exp.companyVehicleAnnualCost(), exp.companyVehiclePurchasePrice(),
                    exp.companyVehicleCo2Grams(), exp.companyVehicleElectricEcoScore())));
                if (gain.signum() > 0) {
                    recs.add(new RecommendedLever("IK", "Déclarer vos Indemnités Kilométriques (4 000 km/an)", "expenses.kmPerYear",
                        new BigDecimal("4000"), gain, "Remboursement exonéré de charges et d'IR sur déplacements pro.", "BOI-BAREME-000001"));
                }
            }
        }

        // 7. Vélo de fonction LLD (0% AEN; +25% IS reduction strictly when company has >= 1 employee)
        if (SimulatorOptimizations.isCompany(status)) {
            if (nz(exp.companyBikeLeaseAnnual()).signum() > 0) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withExpenses(input, setBike(exp, BigDecimal.ZERO)));
                active.add(new OptimizationDelta("COMPANY_BIKE", "Vélo de fonction LLD", gain, true,
                    employeeEligible ? "0% AEN + 25% crédit IS" : "Loyer pro déductible (crédit IS 25% réservé ≥ 1 salarié)"));
            } else {
                BigDecimal suggested = new BigDecimal("1800");
                BigDecimal gain = deltaWhenAdded(engine, current, withExpenses(input, setBike(exp, suggested)));
                if (gain.signum() > 0) {
                    recs.add(new RecommendedLever("COMPANY_BIKE", "Vélo de fonction LLD (1 800 €/an)", "expenses.companyBikeLeaseAnnual",
                        suggested, gain,
                        employeeEligible ? "0% avantage en nature + 25% de réduction d'IS sur le loyer 36 mois." :
                            "Loyer pro déductible (la réduction d'IS de 25% est réservée aux entreprises employant au moins 1 salarié).",
                        "art. 220 undecies A CGI"));
                }
            }
        }

        // 8. Quote-part charges bureau domicile
        if (!SimulatorOptimizations.isMicro(status) && nz(exp.homeOfficeUtilitiesAnnual()).signum() == 0) {
            BigDecimal suggested = new BigDecimal("1200");
            BigDecimal gain = deltaWhenAdded(engine, current, withExpenses(input, setHomeUtils(exp, suggested)));
            if (gain.signum() > 0) {
                recs.add(new RecommendedLever("HOME_OFFICE", "Quote-part charges bureau domicile (1 200 €/an)",
                    "expenses.homeOfficeUtilitiesAnnual", suggested, gain,
                    "Remboursement net au prorata m² (électricité, internet, assurance, taxe foncière).", "Convention d'occupation"));
            }
        }

        recs.sort(Comparator.comparing(RecommendedLever::estimatedNetGainAnnual).reversed());
        return new LeversAnalysis(active, recs);
    }

    private static void analyzeBenefitsAndMayLevers(SimulatorEngine engine, SimulationInput input, SimulationResult current,
                                                    TaxYearRules rules, List<OptimizationDelta> active,
                                                    List<RecommendedLever> recs) {
        LegalStatus status = current.status();
        OptimizationsInput opt = input.safeOptimizations();
        boolean employeeEligible = SimulatorOptimizations.hasEmployeeBenefitEligibility(status, input.safeRemuneration());

        // 1. CESU préfinancé (0% charges & 0% IR; +25% CIF strictly when company has >= 1 salaried employee)
        if (!SimulatorOptimizations.isMicro(status)) {
            if (nz(opt.cesuAnnual()).signum() > 0) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withOpt(input, setCesu(opt, BigDecimal.ZERO)));
                String detail = SimulatorOptimizations.isCompany(status) && employeeEligible ?
                    "0% charges, 0% IR + 25% Crédit d'Impôt Famille" : "0% charges, 0% IR (CIF 25% réservé ≥ 1 salarié)";
                active.add(new OptimizationDelta("CESU", "CESU Préfinancé", gain, true, detail));
            } else {
                BigDecimal suggested = rules.benefits().cesuAnnualCap();
                BigDecimal gain = deltaWhenAdded(engine, current, withOpt(input, setCesu(opt, suggested)));
                if (gain.signum() > 0) {
                    String rationale = SimulatorOptimizations.isCompany(status) && employeeEligible ?
                        "Exonéré de charges et d'IR jusqu'à 2 591 €/an + 25% de Crédit d'Impôt Famille." :
                        "Exonéré de charges et d'IR jusqu'à 2 591 €/an (le CIF 25% nécessite ≥ 1 salarié).";
                    recs.add(new RecommendedLever("CESU", "Activer le CESU Préfinancé (" + suggested.intValue() + " €/an)",
                        "optimizations.cesuAnnual", suggested, gain, rationale, "art. L7233-4 C. trav. / 244 quater F CGI"));
                }
            }
        }

        // 2. Chèques-Vacances ANCV (30% SMIC cap for solo directors; 1 SMIC for Portage / >= 1 employee)
        if (!SimulatorOptimizations.isMicro(status)) {
            BigDecimal ancvCap = employeeEligible ? rules.benefits().ancvFiscalCap() : rules.benefits().ancvSocialCap();
            if (nz(opt.ancvAnnual()).signum() > 0) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withOpt(input, setAncv(opt, BigDecimal.ZERO)));
                active.add(new OptimizationDelta("ANCV", "Chèques-Vacances ANCV", gain, true,
                    employeeEligible ? "0% charges sociales & 0% IR" : "Plafonné à 30% SMIC mensuel brut (dirigeant solo)"));
            } else {
                BigDecimal gain = deltaWhenAdded(engine, current, withOpt(input, setAncv(opt, ancvCap)));
                if (gain.signum() > 0) {
                    recs.add(new RecommendedLever("ANCV", "Activer les Chèques-Vacances ANCV (" + ancvCap.intValue() + " €/an)",
                        "optimizations.ancvAnnual", ancvCap, gain,
                        employeeEligible ? "Jusqu'à 1 SMIC mensuel brut exonéré d'IR et de cotisations." :
                            "Dirigeant sans salarié : exonéré de cotisations hors CSG-CRDS jusqu'à 30% du SMIC mensuel.",
                        "art. L411-18 C. tourisme"));
                }
            }
        }

        // 3. Forfait Mobilités Durables (strictly reserved for salaried / Portage / >= 1 employee)
        if (employeeEligible) {
            if (nz(opt.fmdAnnual()).signum() > 0) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withOpt(input, setFmd(opt, BigDecimal.ZERO)));
                active.add(new OptimizationDelta("FMD", "Forfait Mobilités Durables", gain, true, "0% charges & 0% IR"));
            } else {
                BigDecimal suggested = rules.benefits().fmdSoloCap();
                BigDecimal gain = deltaWhenAdded(engine, current, withOpt(input, setFmd(opt, suggested)));
                if (gain.signum() > 0) {
                    recs.add(new RecommendedLever("FMD", "Activer le Forfait Mobilités Durables (600 €/an)",
                        "optimizations.fmdAnnual", suggested, gain,
                        "Réservé aux salariés (portage ou société avec ≥ 1 salarié) : vélo, covoiturage ou trottinette.",
                        "art. L3261-3-1 C. trav."));
                }
            }
        }

        // 4. May.fr — Cagnotte avantages salariés / CSE (Portage or company with >= 1 salaried employee)
        if (employeeEligible) {
            boolean mayActive = nz(opt.mayBudgetAnnual()).signum() > 0 || Boolean.TRUE.equals(opt.mayCseEnabled());
            if (mayActive) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withOpt(input, setMayBudget(opt, false, BigDecimal.ZERO)));
                active.add(new OptimizationDelta("MAY_CSE", "May.fr (Cagnotte avantages / CSE)", gain, true,
                    "0% charges sociales & 0% IR (TR, cadeaux URSSAF, culture, loisirs)"));
            } else {
                BigDecimal suggested = new BigDecimal("3000");
                BigDecimal gain = deltaWhenAdded(engine, current, withOpt(input, setMayBudget(opt, true, suggested)));
                if (gain.signum() > 0) {
                    recs.add(new RecommendedLever("MAY_CSE", "Activer la cagnotte May.fr (3 000 €/an)",
                        "optimizations.mayBudgetAnnual", suggested, gain,
                        "Convertit votre budget avantages (portage ou société ≥ 1 salarié) en pouvoir d'achat net 0% charges / 0% IR.",
                        "URSSAF CSE / BOSS 2026"));
                }
            }
        }
    }

    static SimulationInput withExpenses(SimulationInput in, ExpensesInput exp) {
        return new SimulationInput(in.taxYear(), in.tjm(), in.billedDays(), in.forfaitRevenue(), in.vatOptIn(),
            in.status(), in.safeHousehold(), exp, in.safeRemuneration(), in.safeOptimizations(), in.activityYear(), in.taxZone());
    }

    static ExpensesInput replaceVehicle(ExpensesInput e, int km, BigDecimal vehCost, BigDecimal vehPrice,
                                        Integer co2, Boolean ecoScore) {
        return new ExpensesInput(e.accountant(), e.bankAndInsurance(), e.cfe(), e.saasAndHardware(), e.officeAndCoworking(),
            e.travelAndMeals(), e.otherDeductible(), e.subcontracting(), km, e.vehicleHorsepower(), e.vehicleElectric(),
            vehCost, e.companyVehicleAndCap(), e.companyBikeLeaseAnnual(), e.homeOfficeRentMonthly(),
            e.homeOfficeUtilitiesAnnual(), e.grandDeplacementDays(), e.grandDeplacementParis(),
            e.grandDeplacementMonthNumber(), e.mealAloneDays(), e.forceStatusOverhead(), e.businessMealsAnnual(),
            e.soloMealAvgTtc(), e.telecomInternetAnnual(), e.hardwareUnder500Annual(), e.hardwareEquipmentPurchaseHt(),
            e.hardwareAmortizationYears(), e.trainingAnnual(), e.vehicleType(), vehPrice, co2, ecoScore);
    }

    private static BigDecimal deltaWhenZeroed(SimulatorEngine engine, SimulationResult current, SimulationInput withoutLever) {
        return current.totalNetWealthAnnual().subtract(engine.simulate(withoutLever).totalNetWealthAnnual())
            .setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal deltaWhenAdded(SimulatorEngine engine, SimulationResult current, SimulationInput withLever) {
        return engine.simulate(withLever).totalNetWealthAnnual().subtract(current.totalNetWealthAnnual())
            .setScale(2, RoundingMode.HALF_UP);
    }

    private static SimulationInput withOpt(SimulationInput in, OptimizationsInput opt) {
        return new SimulationInput(in.taxYear(), in.tjm(), in.billedDays(), in.forfaitRevenue(), in.vatOptIn(),
            in.status(), in.safeHousehold(), in.safeExpenses(), in.safeRemuneration(), opt, in.activityYear(), in.taxZone());
    }

    private static ExpensesInput setBike(ExpensesInput e, BigDecimal bike) {
        return new ExpensesInput(e.accountant(), e.bankAndInsurance(), e.cfe(), e.saasAndHardware(), e.officeAndCoworking(),
            e.travelAndMeals(), e.otherDeductible(), e.subcontracting(), e.kmPerYear(), e.vehicleHorsepower(), e.vehicleElectric(),
            e.companyVehicleAnnualCost(), e.companyVehicleAndCap(), bike, e.homeOfficeRentMonthly(),
            e.homeOfficeUtilitiesAnnual(), e.grandDeplacementDays(), e.grandDeplacementParis(),
            e.grandDeplacementMonthNumber(), e.mealAloneDays(), e.forceStatusOverhead(), e.businessMealsAnnual(),
            e.soloMealAvgTtc(), e.telecomInternetAnnual(), e.hardwareUnder500Annual(), e.hardwareEquipmentPurchaseHt(),
            e.hardwareAmortizationYears(), e.trainingAnnual(), e.vehicleType(), e.companyVehiclePurchasePrice(),
            e.companyVehicleCo2Grams(), e.companyVehicleElectricEcoScore());
    }

    private static ExpensesInput setHomeUtils(ExpensesInput e, BigDecimal utils) {
        return new ExpensesInput(e.accountant(), e.bankAndInsurance(), e.cfe(), e.saasAndHardware(), e.officeAndCoworking(),
            e.travelAndMeals(), e.otherDeductible(), e.subcontracting(), e.kmPerYear(), e.vehicleHorsepower(), e.vehicleElectric(),
            e.companyVehicleAnnualCost(), e.companyVehicleAndCap(), e.companyBikeLeaseAnnual(), e.homeOfficeRentMonthly(),
            utils, e.grandDeplacementDays(), e.grandDeplacementParis(),
            e.grandDeplacementMonthNumber(), e.mealAloneDays(), e.forceStatusOverhead(), e.businessMealsAnnual(),
            e.soloMealAvgTtc(), e.telecomInternetAnnual(), e.hardwareUnder500Annual(), e.hardwareEquipmentPurchaseHt(),
            e.hardwareAmortizationYears(), e.trainingAnnual(), e.vehicleType(), e.companyVehiclePurchasePrice(),
            e.companyVehicleCo2Grams(), e.companyVehicleElectricEcoScore());
    }

    private static OptimizationsInput setCesu(OptimizationsInput o, BigDecimal v) {
        return new OptimizationsInput(o.mayCseEnabled(), o.maySaasMonthly(), o.chequesCadeauxEvents(), o.chequesCultureAnnual(),
            o.titresRestaurantDays(), v, o.ancvAnnual(), o.fmdAnnual(), o.transitPassAnnual(), o.remoteDaysPerWeek(),
            o.crecheAnnual(), o.peeEmployerAbondement(), o.percolEmployerAbondement(), o.interessementAmount(), o.ppvAmount(),
            o.perIndividuelContribution(), o.rachatTrimestresCount(), o.rachatTrimestresCostPerQuarter(), o.madelinMutuellePrevoyance(),
            o.artPurchaseAnnual(), o.mecenatAnnual(), o.cirEligibleExpenses(), o.ciiEligibleExpenses(), o.trademarkRoyaltyRate(),
            o.ipBoxEligibleProfit(), o.holdingEnabled(), o.holdingIntegrationFiscale(), o.holdingOverheadAnnual(),
            o.sciPurchasePrice(), o.sciGrossYieldPercent(), o.sciIsMode(), o.usufruitAmount(), o.personalNichesAmount(),
            o.girardinAmount(), o.perMadelinContribution(), o.perUnusedCarryForward(), o.donsPersonalAmount(), o.donsColuche(),
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus(), o.mayBudgetAnnual());
    }

    private static OptimizationsInput setAncv(OptimizationsInput o, BigDecimal v) {
        return new OptimizationsInput(o.mayCseEnabled(), o.maySaasMonthly(), o.chequesCadeauxEvents(), o.chequesCultureAnnual(),
            o.titresRestaurantDays(), o.cesuAnnual(), v, o.fmdAnnual(), o.transitPassAnnual(), o.remoteDaysPerWeek(),
            o.crecheAnnual(), o.peeEmployerAbondement(), o.percolEmployerAbondement(), o.interessementAmount(), o.ppvAmount(),
            o.perIndividuelContribution(), o.rachatTrimestresCount(), o.rachatTrimestresCostPerQuarter(), o.madelinMutuellePrevoyance(),
            o.artPurchaseAnnual(), o.mecenatAnnual(), o.cirEligibleExpenses(), o.ciiEligibleExpenses(), o.trademarkRoyaltyRate(),
            o.ipBoxEligibleProfit(), o.holdingEnabled(), o.holdingIntegrationFiscale(), o.holdingOverheadAnnual(),
            o.sciPurchasePrice(), o.sciGrossYieldPercent(), o.sciIsMode(), o.usufruitAmount(), o.personalNichesAmount(),
            o.girardinAmount(), o.perMadelinContribution(), o.perUnusedCarryForward(), o.donsPersonalAmount(), o.donsColuche(),
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus(), o.mayBudgetAnnual());
    }

    private static OptimizationsInput setFmd(OptimizationsInput o, BigDecimal v) {
        return new OptimizationsInput(o.mayCseEnabled(), o.maySaasMonthly(), o.chequesCadeauxEvents(), o.chequesCultureAnnual(),
            o.titresRestaurantDays(), o.cesuAnnual(), o.ancvAnnual(), v, o.transitPassAnnual(), o.remoteDaysPerWeek(),
            o.crecheAnnual(), o.peeEmployerAbondement(), o.percolEmployerAbondement(), o.interessementAmount(), o.ppvAmount(),
            o.perIndividuelContribution(), o.rachatTrimestresCount(), o.rachatTrimestresCostPerQuarter(), o.madelinMutuellePrevoyance(),
            o.artPurchaseAnnual(), o.mecenatAnnual(), o.cirEligibleExpenses(), o.ciiEligibleExpenses(), o.trademarkRoyaltyRate(),
            o.ipBoxEligibleProfit(), o.holdingEnabled(), o.holdingIntegrationFiscale(), o.holdingOverheadAnnual(),
            o.sciPurchasePrice(), o.sciGrossYieldPercent(), o.sciIsMode(), o.usufruitAmount(), o.personalNichesAmount(),
            o.girardinAmount(), o.perMadelinContribution(), o.perUnusedCarryForward(), o.donsPersonalAmount(), o.donsColuche(),
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus(), o.mayBudgetAnnual());
    }

    private static OptimizationsInput setMayBudget(OptimizationsInput o, boolean enabled, BigDecimal budget) {
        Integer gifts = enabled ? o.chequesCadeauxEvents() : Integer.valueOf(0);
        Integer trDays = enabled ? o.titresRestaurantDays() : Integer.valueOf(0);
        return new OptimizationsInput(enabled, o.maySaasMonthly(), gifts,
            enabled ? o.chequesCultureAnnual() : BigDecimal.ZERO, trDays,
            o.cesuAnnual(), o.ancvAnnual(), o.fmdAnnual(), o.transitPassAnnual(), o.remoteDaysPerWeek(),
            o.crecheAnnual(), o.peeEmployerAbondement(), o.percolEmployerAbondement(), o.interessementAmount(), o.ppvAmount(),
            o.perIndividuelContribution(), o.rachatTrimestresCount(), o.rachatTrimestresCostPerQuarter(), o.madelinMutuellePrevoyance(),
            o.artPurchaseAnnual(), o.mecenatAnnual(), o.cirEligibleExpenses(), o.ciiEligibleExpenses(), o.trademarkRoyaltyRate(),
            o.ipBoxEligibleProfit(), o.holdingEnabled(), o.holdingIntegrationFiscale(), o.holdingOverheadAnnual(),
            o.sciPurchasePrice(), o.sciGrossYieldPercent(), o.sciIsMode(), o.usufruitAmount(), o.personalNichesAmount(),
            o.girardinAmount(), o.perMadelinContribution(), o.perUnusedCarryForward(), o.donsPersonalAmount(), o.donsColuche(),
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus(), budget);
    }

    private static OptimizationsInput setPerInd(OptimizationsInput o, BigDecimal v) {
        return new OptimizationsInput(o.mayCseEnabled(), o.maySaasMonthly(), o.chequesCadeauxEvents(), o.chequesCultureAnnual(),
            o.titresRestaurantDays(), o.cesuAnnual(), o.ancvAnnual(), o.fmdAnnual(), o.transitPassAnnual(), o.remoteDaysPerWeek(),
            o.crecheAnnual(), o.peeEmployerAbondement(), o.percolEmployerAbondement(), o.interessementAmount(), o.ppvAmount(),
            v, o.rachatTrimestresCount(), o.rachatTrimestresCostPerQuarter(), o.madelinMutuellePrevoyance(),
            o.artPurchaseAnnual(), o.mecenatAnnual(), o.cirEligibleExpenses(), o.ciiEligibleExpenses(), o.trademarkRoyaltyRate(),
            o.ipBoxEligibleProfit(), o.holdingEnabled(), o.holdingIntegrationFiscale(), o.holdingOverheadAnnual(),
            o.sciPurchasePrice(), o.sciGrossYieldPercent(), o.sciIsMode(), o.usufruitAmount(), o.personalNichesAmount(),
            o.girardinAmount(), o.perMadelinContribution(), o.perUnusedCarryForward(), o.donsPersonalAmount(), o.donsColuche(),
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus(), o.mayBudgetAnnual());
    }

    private static OptimizationsInput setPerMadelin(OptimizationsInput o, BigDecimal v) {
        return new OptimizationsInput(o.mayCseEnabled(), o.maySaasMonthly(), o.chequesCadeauxEvents(), o.chequesCultureAnnual(),
            o.titresRestaurantDays(), o.cesuAnnual(), o.ancvAnnual(), o.fmdAnnual(), o.transitPassAnnual(), o.remoteDaysPerWeek(),
            o.crecheAnnual(), o.peeEmployerAbondement(), o.percolEmployerAbondement(), o.interessementAmount(), o.ppvAmount(),
            o.perIndividuelContribution(), o.rachatTrimestresCount(), o.rachatTrimestresCostPerQuarter(), o.madelinMutuellePrevoyance(),
            o.artPurchaseAnnual(), o.mecenatAnnual(), o.cirEligibleExpenses(), o.ciiEligibleExpenses(), o.trademarkRoyaltyRate(),
            o.ipBoxEligibleProfit(), o.holdingEnabled(), o.holdingIntegrationFiscale(), o.holdingOverheadAnnual(),
            o.sciPurchasePrice(), o.sciGrossYieldPercent(), o.sciIsMode(), o.usufruitAmount(), o.personalNichesAmount(),
            o.girardinAmount(), v, o.perUnusedCarryForward(), o.donsPersonalAmount(), o.donsColuche(),
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus(), o.mayBudgetAnnual());
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v.max(ZERO);
    }
}
