package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.LeversAnalysis;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationDelta;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RecommendedLever;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.VehicleComparison;
import dev.swirlit.indezy.tax.KilometreScale;
import dev.swirlit.indezy.tax.TaxParametersRegistry;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Exact differential analytics for the Simulators engine: IK vs. Company Vehicle comparator,
 * true marginal lever deltas (toggling each lever off against the full engine), and ranked
 * next-lever recommendations with 1-click apply targets.
 */
final class SimulatorAnalytics {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private SimulatorAnalytics() {
    }

    static VehicleComparison compareVehicleOptions(SimulatorEngine engine, SimulationInput input) {
        ExpensesInput exp = input.safeExpenses();
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());

        int km = exp.kmPerYear() == null || exp.kmPerYear() <= 0 ? 8000 : exp.kmPerYear();
        int hp = exp.vehicleHorsepower() == null ? 5 : exp.vehicleHorsepower();
        boolean ikElectric = Boolean.TRUE.equals(exp.vehicleElectric());
        VehicleType vType = exp.vehicleType() == null ? VehicleType.CAR : exp.vehicleType();
        BigDecimal ikAmount = KilometreScale.amount(vType, hp, BigDecimal.valueOf(km), ikElectric);

        BigDecimal vehCost = nz(exp.companyVehicleAnnualCost()).signum() > 0 ?
            nz(exp.companyVehicleAnnualCost()) : new BigDecimal("7200");
        BigDecimal vehPrice = nz(exp.companyVehiclePurchasePrice()).signum() > 0 ?
            nz(exp.companyVehiclePurchasePrice()) : new BigDecimal("42000");
        int co2 = exp.companyVehicleCo2Grams() == null ? 0 : Math.max(0, exp.companyVehicleCo2Grams());
        boolean ecoScore = co2 == 0 && !Boolean.FALSE.equals(exp.companyVehicleElectricEcoScore());

        // Baseline with neither IK nor company vehicle
        SimulationInput baseNone = withExpenses(input, replaceVehicle(exp, 0, BigDecimal.ZERO, BigDecimal.ZERO, 0, true));
        SimulationResult noneRes = engine.simulate(baseNone);

        // Option A: IK only
        SimulationInput ikInput = withExpenses(input, replaceVehicle(exp, km, BigDecimal.ZERO, BigDecimal.ZERO, 0, true));
        SimulationResult ikRes = engine.simulate(ikInput);
        BigDecimal ikImpact = ikRes.totalNetWealthAnnual().subtract(noneRes.totalNetWealthAnnual()).setScale(2, RoundingMode.HALF_UP);

        // Option B: Company Vehicle only
        SimulationInput vehInput = withExpenses(input, replaceVehicle(exp, 0, vehCost, vehPrice, co2, ecoScore));
        SimulationResult vehRes = engine.simulate(vehInput);
        BigDecimal vehImpact = vehRes.totalNetWealthAnnual().subtract(noneRes.totalNetWealthAnnual()).setScale(2, RoundingMode.HALF_UP);

        SimulatorOptimizations.Bundle vehBundle = SimulatorOptimizations.evaluate(
            input.status() == null ? LegalStatus.SASU_IS : input.status(),
            input.annualRevenueHt(), input.annualRevenueHt(),
            vehInput.safeExpenses(), input.safeRemuneration(), input.safeOptimizations(), rules);

        boolean vehWins = vehImpact.compareTo(ikImpact) > 0;
        String recommended = vehWins ? "COMPANY_VEHICLE" : "IK";
        BigDecimal advantage = vehImpact.subtract(ikImpact).abs().setScale(2, RoundingMode.HALF_UP);

        List<FormulaLine> trail = List.of(
            new FormulaLine("VEHICLE", "Option A — Indemnités kilométriques (" + km + " km, " + hp + " CV)",
                BigDecimal.valueOf(km), null, ikAmount, "BOI-BAREME-000001"),
            new FormulaLine("VEHICLE", "Option A — Gain patrimoine net annuel (IK)", ikAmount, null, ikImpact, "0% charges, 0% IR"),
            new FormulaLine("VEHICLE", "Option B — Coût annuel véhicule société (LLD/achat)", vehCost, null, vehCost.negate(), "Charges société"),
            new FormulaLine("VEHICLE", "Option B — AEN imposable" + (ecoScore ? " (après abattement EV -70%)" : ""),
                vehCost, null, vehBundle.companyVehicleAenTaxable(), "BOSS 2026 / Arrêté 25 fév. 2025"),
            new FormulaLine("VEHICLE", "Option B — Gain patrimoine net annuel (Véhicule société)",
                vehCost, null, vehImpact, "AND " + vehBundle.companyVehicleAndReintegration() + " € / TVS " + vehBundle.companyVehicleTvs() + " €")
        );
        return new VehicleComparison(ikAmount, ikImpact, vehCost, vehBundle.companyVehicleAndReintegration(),
            vehBundle.companyVehicleTvs(), vehBundle.companyVehicleAenTaxable(), vehImpact, recommended, advantage, trail);
    }

    static LeversAnalysis analyzeLevers(SimulatorEngine engine, SimulationInput input) {
        SimulationResult current = engine.simulate(input);
        LegalStatus status = current.status();
        OptimizationsInput opt = input.safeOptimizations();
        ExpensesInput exp = input.safeExpenses();
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());

        List<OptimizationDelta> active = new ArrayList<>();
        List<RecommendedLever> recs = new ArrayList<>();

        // 1. CESU Préfinancé (2,591 EUR + 25% CIF)
        if (SimulatorOptimizations.isCompany(status) || SimulatorOptimizations.isPortageLike(status)) {
            if (nz(opt.cesuAnnual()).signum() > 0) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withOpt(input, setCesu(opt, BigDecimal.ZERO)));
                active.add(new OptimizationDelta("CESU", "CESU Préfinancé", gain, true, "0% charges, 0% IR + 25% CIF"));
            } else {
                BigDecimal suggested = rules.benefits().cesuAnnualCap();
                BigDecimal gain = deltaWhenAdded(engine, current, withOpt(input, setCesu(opt, suggested)));
                if (gain.signum() > 0) {
                    recs.add(new RecommendedLever("CESU", "Activer le CESU préfinancé (2 591 €/an)", "optimizations.cesuAnnual",
                        suggested, gain, "Exonéré de charges/IR + 25% de crédit d'impôt famille (dirigeant solo éligible).",
                        "art. L7233-4 / 244 quater F CGI"));
                }
            }
        }

        // 2. Chèques-Vacances ANCV (1,867 EUR)
        if (!SimulatorOptimizations.isMicro(status)) {
            if (nz(opt.ancvAnnual()).signum() > 0) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withOpt(input, setAncv(opt, BigDecimal.ZERO)));
                active.add(new OptimizationDelta("ANCV", "Chèques-Vacances ANCV", gain, true, "Déductible résultat, 0% IR"));
            } else {
                BigDecimal suggested = rules.benefits().ancvFiscalCap();
                BigDecimal gain = deltaWhenAdded(engine, current, withOpt(input, setAncv(opt, suggested)));
                if (gain.signum() > 0) {
                    recs.add(new RecommendedLever("ANCV", "Chèques-Vacances ANCV (1 867 €/an)", "optimizations.ancvAnnual",
                        suggested, gain, "Financés par la société sans IR (hors CSG 9,7% sur la tranche sociale).", "URSSAF 2026"));
                }
            }
        }

        // 3. FMD + Télétravail
        if (SimulatorOptimizations.isCompany(status) || SimulatorOptimizations.isPortageLike(status)) {
            if (nz(opt.fmdAnnual()).signum() > 0) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withOpt(input, setFmd(opt, BigDecimal.ZERO)));
                active.add(new OptimizationDelta("FMD", "Forfait Mobilités Durables", gain, true, "0% charges & 0% IR"));
            } else {
                BigDecimal suggested = rules.benefits().fmdSoloCap();
                BigDecimal gain = deltaWhenAdded(engine, current, withOpt(input, setFmd(opt, suggested)));
                if (gain.signum() > 0) {
                    recs.add(new RecommendedLever("FMD", "Forfait Mobilités Durables (600 €/an)", "optimizations.fmdAnnual",
                        suggested, gain, "Exonération totale de cotisations et d'IR pour trajets vélo/covoiturage.", "URSSAF 2026"));
                }
            }
        }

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

        // 7. Vélo de fonction LLD (0% AEN + 25% réduction IS)
        if (SimulatorOptimizations.isCompany(status)) {
            if (nz(exp.companyBikeLeaseAnnual()).signum() > 0) {
                BigDecimal gain = deltaWhenZeroed(engine, current, withExpenses(input, setBike(exp, BigDecimal.ZERO)));
                active.add(new OptimizationDelta("COMPANY_BIKE", "Vélo de fonction LLD", gain, true, "0% AEN + 25% crédit IS"));
            } else {
                BigDecimal suggested = new BigDecimal("1800");
                BigDecimal gain = deltaWhenAdded(engine, current, withExpenses(input, setBike(exp, suggested)));
                if (gain.signum() > 0) {
                    recs.add(new RecommendedLever("COMPANY_BIKE", "Vélo de fonction LLD (1 800 €/an)", "expenses.companyBikeLeaseAnnual",
                        suggested, gain, "0% avantage en nature + 25% de réduction d'IS sur le loyer 36 mois.", "art. 220 undecies A CGI"));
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

    private static BigDecimal deltaWhenZeroed(SimulatorEngine engine, SimulationResult current, SimulationInput withoutLever) {
        return current.totalNetWealthAnnual().subtract(engine.simulate(withoutLever).totalNetWealthAnnual())
            .setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal deltaWhenAdded(SimulatorEngine engine, SimulationResult current, SimulationInput withLever) {
        return engine.simulate(withLever).totalNetWealthAnnual().subtract(current.totalNetWealthAnnual())
            .setScale(2, RoundingMode.HALF_UP);
    }

    private static SimulationInput withExpenses(SimulationInput in, ExpensesInput exp) {
        return new SimulationInput(in.taxYear(), in.tjm(), in.billedDays(), in.forfaitRevenue(), in.vatOptIn(),
            in.status(), in.safeHousehold(), exp, in.safeRemuneration(), in.safeOptimizations(), in.activityYear(), in.taxZone());
    }

    private static SimulationInput withOpt(SimulationInput in, OptimizationsInput opt) {
        return new SimulationInput(in.taxYear(), in.tjm(), in.billedDays(), in.forfaitRevenue(), in.vatOptIn(),
            in.status(), in.safeHousehold(), in.safeExpenses(), in.safeRemuneration(), opt, in.activityYear(), in.taxZone());
    }

    private static ExpensesInput replaceVehicle(ExpensesInput e, int km, BigDecimal vehCost, BigDecimal vehPrice,
                                                Integer co2, Boolean ecoScore) {
        return new ExpensesInput(e.accountant(), e.bankAndInsurance(), e.cfe(), e.saasAndHardware(), e.officeAndCoworking(),
            e.travelAndMeals(), e.otherDeductible(), e.subcontracting(), km, e.vehicleHorsepower(), e.vehicleElectric(),
            vehCost, e.companyVehicleAndCap(), e.companyBikeLeaseAnnual(), e.homeOfficeRentMonthly(),
            e.homeOfficeUtilitiesAnnual(), e.grandDeplacementDays(), e.grandDeplacementParis(),
            e.grandDeplacementMonthNumber(), e.mealAloneDays(), e.forceStatusOverhead(), e.businessMealsAnnual(),
            e.soloMealAvgTtc(), e.telecomInternetAnnual(), e.hardwareUnder500Annual(), e.hardwareEquipmentPurchaseHt(),
            e.hardwareAmortizationYears(), e.trainingAnnual(), e.vehicleType(), vehPrice, co2, ecoScore);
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
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus());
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
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus());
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
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus());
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
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus());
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
            o.usufruitDurationYears(), o.usufruitGrossYieldPercent(), o.treasuryYieldPercent(), o.holdingOpCoStatus());
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v.max(ZERO);
    }
}
