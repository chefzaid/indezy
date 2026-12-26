package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.simulator.SimulatorDtos.CrossoverResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.CrossoverSeries;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.LeversAnalysis;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationDelta;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RecommendedLever;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.SweepMarker;
import dev.swirlit.indezy.simulator.SimulatorDtos.SweepPoint;
import dev.swirlit.indezy.simulator.SimulatorDtos.SweepResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.VehicleComparison;
import dev.swirlit.indezy.tax.KilometreScale;
import dev.swirlit.indezy.tax.TaxParametersRegistry;
import dev.swirlit.indezy.tax.TaxYearRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

/**
 * Exact differential analytics for the Simulators engine: IK vs. Company Vehicle comparator,
 * true marginal lever deltas (toggling each lever off against the full engine), and ranked
 * next-lever recommendations with 1-click apply targets.
 */
final class SimulatorAnalytics {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final List<BigDecimal> CROSSOVER_REVENUES = List.of(
        new BigDecimal("40000"), new BigDecimal("55000"), new BigDecimal("70000"), new BigDecimal("83600"),
        new BigDecimal("100000"), new BigDecimal("120000"), new BigDecimal("140000"), new BigDecimal("160000"),
        new BigDecimal("180000"), new BigDecimal("200000"), new BigDecimal("230000"), new BigDecimal("260000")
    );
    private static final List<LegalStatus> DEFAULT_CROSSOVER_STATUSES = List.of(
        LegalStatus.MICRO_BNC, LegalStatus.EI_IR, LegalStatus.EURL_IS, LegalStatus.SASU_IS, LegalStatus.PORTAGE
    );

    private SimulatorAnalytics() {
    }

    /** Builds candidate salary-share fractions combining the 5% grid with exact statutory breakpoints. */
    static List<BigDecimal> candidateSalaryShares(SimulationInput input, TaxYearRules rules) {
        TreeSet<BigDecimal> shares = new TreeSet<>();
        for (int pct = 0; pct <= 100; pct += 5) {
            shares.add(BigDecimal.valueOf(pct).divide(HUNDRED, 4, RoundingMode.HALF_UP));
        }
        LegalStatus status = input.status() == null ? LegalStatus.SASU_IS : input.status();
        BigDecimal avail = input.annualRevenueHt().subtract(input.safeExpenses().effectiveOperatingTotal(status)).max(ZERO);
        if (avail.signum() > 0) {
            BigDecimal employerMult = new BigDecimal("1.44");
            BigDecimal fourQuartersBudget = rules.smicHourlyGross().multiply(BigDecimal.valueOf(600)).multiply(employerMult);
            BigDecimal pumaFloorBudget = rules.pass().multiply(rules.puma().salaryExemptionPassShare()).multiply(employerMult);
            BigDecimal acreCapBudget = rules.pass().multiply(rules.acreAreArce().acreIncomeCapPassShare()).multiply(employerMult);
            BigDecimal passBudget = rules.pass().multiply(employerMult);
            BigDecimal isReducedBudget = avail.subtract(rules.corporateTax().reducedLimit()).max(ZERO);
            for (BigDecimal b : List.of(fourQuartersBudget, pumaFloorBudget, acreCapBudget, passBudget, isReducedBudget)) {
                BigDecimal share = b.divide(avail, 4, RoundingMode.HALF_UP).max(BigDecimal.ZERO).min(BigDecimal.ONE);
                shares.add(share);
                // Add slight +0.005 buffer so integer rounding clears >= threshold cleanly
                shares.add(share.add(new BigDecimal("0.0050")).min(BigDecimal.ONE));
            }
        }
        return List.copyOf(shares);
    }

    /** Sweeps salary/dividend ratios 0..100% + statutory breakpoints and returns chart points & markers. */
    static SweepResponse sweepSalaryDividend(SimulatorEngine engine, SimulationInput input) {
        TaxYearRules rules = TaxParametersRegistry.of(input.effectiveYear());
        LegalStatus status = input.status() == null ? LegalStatus.SASU_IS : input.status();
        List<BigDecimal> shares = candidateSalaryShares(input, rules);
        List<SweepPoint> points = new ArrayList<>(shares.size());
        SweepPoint bestWealth = null;
        SweepPoint bestSafe = null;
        BigDecimal first4qPct = null;
        BigDecimal firstNoPumaPct = null;

        for (BigDecimal share : shares) {
            SimulationResult r = engine.simulate(withSalaryShare(input, share));
            BigDecimal pct = share.multiply(HUNDRED).setScale(1, RoundingMode.HALF_UP);
            BigDecimal taxes = r.socialContributions().add(r.corporateTax()).add(r.incomeTax())
                .add(r.flatTaxAndPs()).add(r.pumaTax()).setScale(2, RoundingMode.HALF_UP);
            SweepPoint pt = new SweepPoint(pct, r.salaryGross(), r.dividendsGross(), r.netImmediateCashAnnual(),
                r.totalNetWealthAnnual(), taxes, r.pumaTax(), r.socialProtection().retirementQuarters());
            points.add(pt);
            if (bestWealth == null || pt.totalNetWealthAnnual().compareTo(bestWealth.totalNetWealthAnnual()) > 0) {
                bestWealth = pt;
            }
            if (pt.retirementQuarters() >= 4 && pt.pumaTax().signum() == 0 &&
                    (bestSafe == null || pt.netImmediateCashAnnual().compareTo(bestSafe.netImmediateCashAnnual()) > 0)) {
                bestSafe = pt;
            }
            if (first4qPct == null && pt.retirementQuarters() >= 4) {
                first4qPct = pct;
            }
            if (firstNoPumaPct == null && pt.pumaTax().signum() == 0 && pt.salaryGross().signum() > 0) {
                firstNoPumaPct = pct;
            }
        }

        List<SweepMarker> markers = new ArrayList<>();
        if (first4qPct != null) {
            markers.add(new SweepMarker("FOUR_QUARTERS", "4 trimestres retraite (600×SMIC)", first4qPct));
        }
        if (firstNoPumaPct != null) {
            markers.add(new SweepMarker("PUMA_FLOOR", "Seuil hors Taxe PUMa (20% PASS)", firstNoPumaPct));
        }
        BigDecimal optWealthPct = java.util.Objects.requireNonNull(bestWealth).salarySharePercent();
        BigDecimal optSafePct = bestSafe == null ? optWealthPct : bestSafe.salarySharePercent();
        markers.add(new SweepMarker("OPTIMAL_WEALTH", "Optimum patrimoine", optWealthPct));
        markers.add(new SweepMarker("OPTIMAL_SAFE", "Optimum protégé (4 trim. / 0 PUMa)", optSafePct));
        return new SweepResponse(status, points, markers, optWealthPct, optSafePct);
    }

    /** Computes net cash & total wealth across 40k..260k EUR CA HT to visualize status crossover points. */
    static CrossoverResponse computeCrossover(SimulatorEngine engine, SimulationInput input, List<LegalStatus> requested) {
        List<LegalStatus> statuses = requested == null || requested.isEmpty() ? DEFAULT_CROSSOVER_STATUSES : requested;
        List<CrossoverSeries> series = new ArrayList<>(statuses.size());
        for (LegalStatus st : statuses) {
            List<BigDecimal> cash = new ArrayList<>(CROSSOVER_REVENUES.size());
            List<BigDecimal> wealth = new ArrayList<>(CROSSOVER_REVENUES.size());
            for (BigDecimal rev : CROSSOVER_REVENUES) {
                SimulationInput revIn = new SimulationInput(input.taxYear(), BigDecimal.ZERO, 0, rev, input.vatOptIn(),
                    st, input.safeHousehold(), input.safeExpenses(), input.safeRemuneration(), input.safeOptimizations(),
                    input.activityYear(), input.taxZone());
                SimulationResult r = engine.simulate(revIn);
                cash.add(r.netImmediateCashAnnual());
                wealth.add(r.totalNetWealthAnnual());
            }
            series.add(new CrossoverSeries(st, cash, wealth));
        }
        List<LegalStatus> winners = new ArrayList<>(CROSSOVER_REVENUES.size());
        for (int i = 0; i < CROSSOVER_REVENUES.size(); i++) {
            LegalStatus best = statuses.getFirst();
            BigDecimal bestVal = BigDecimal.valueOf(-1);
            for (CrossoverSeries s : series) {
                if (s.totalWealthByRevenue().get(i).compareTo(bestVal) > 0) {
                    bestVal = s.totalWealthByRevenue().get(i);
                    best = s.status();
                }
            }
            winners.add(best);
        }
        return new CrossoverResponse(CROSSOVER_REVENUES, series, winners);
    }

    private static SimulationInput withSalaryShare(SimulationInput in, BigDecimal share) {
        RemunerationInput r = in.safeRemuneration();
        RemunerationInput next = new RemunerationInput(share, r.distributeDividends(), r.preferBaremeForDividends(),
            r.shareCapital(), r.ccaBalance(), r.ccaInterestRate(), r.accidentWorkRate(), r.portageFeeRate(),
            r.portageFeeMonthlyCap(), r.portageExpenseShare(), r.acreEligible(), r.acreRateOverride(),
            r.areDailyAmount(), r.areRemainingDays(), r.areMode(), r.hasEmployee(), r.employeeAnnualGross());
        return new SimulationInput(in.taxYear(), in.tjm(), in.billedDays(), in.forfaitRevenue(), in.vatOptIn(),
            in.status(), in.safeHousehold(), in.safeExpenses(), next, in.safeOptimizations(), in.activityYear(), in.taxZone());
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
