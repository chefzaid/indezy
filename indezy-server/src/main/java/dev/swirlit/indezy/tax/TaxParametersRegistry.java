package dev.swirlit.indezy.tax;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Registry of official French tax & social contribution parameters per year (2026 official LFSS/LFI figures,
 * 2027 provisional carry-forward until January 2027 URSSAF/DGFiP publication).
 */
public final class TaxParametersRegistry {

    private static final BigDecimal PASS_2026 = IndependentContributions.PASS_2026;
    private static final BigDecimal PMSS_2026 = new BigDecimal("4005");
    private static final BigDecimal SMIC_HOURLY_2026 = new BigDecimal("12.02");
    private static final BigDecimal SMIC_ANNUAL_2026 = new BigDecimal("21876.40");

    private static final TaxYearRules RULES_2026 = buildRules(2026, false);
    private static final TaxYearRules RULES_2027 = buildRules(2027, true);

    private static final TreeMap<Integer, TaxYearRules> BY_YEAR = new TreeMap<>(Map.of(
        2026, RULES_2026,
        2027, RULES_2027
    ));

    private TaxParametersRegistry() {
    }

    /** Returns the rules for the requested year, falling back to the closest known year when outside the table. */
    public static TaxYearRules of(int year) {
        Map.Entry<Integer, TaxYearRules> entry = BY_YEAR.floorEntry(year);
        return entry != null ? entry.getValue() : BY_YEAR.firstEntry().getValue();
    }

    public static List<Integer> supportedYears() {
        return List.copyOf(BY_YEAR.keySet());
    }

    private static TaxYearRules buildRules(int year, boolean provisional) {
        TaxYearRules.IrScale irScale = buildIrScale();
        TaxYearRules.CorporateTax corporateTax = new TaxYearRules.CorporateTax(
            new BigDecimal("42500"), new BigDecimal("15"), new BigDecimal("25"));
        // LFSS 2026: PFU = 31.4% (12.8% IR + 18.6% PS)
        TaxYearRules.FlatTaxRules flatTax = new TaxYearRules.FlatTaxRules(
            new BigDecimal("12.8"), new BigDecimal("18.6"), new BigDecimal("40"), new BigDecimal("6.8"), new BigDecimal("10"));
        // LFSS 2026 ACRE reform: 25% cap up to 75% PASS, linearly degressive 75%..100% PASS, 0 at >=100% PASS, 60-day filing
        TaxYearRules.AcreAreArceRules acreAreArce = new TaxYearRules.AcreAreArceRules(
            new BigDecimal("25"), new BigDecimal("0.75"), new BigDecimal("1.00"), 60,
            new BigDecimal("60"), new BigDecimal("3"), new BigDecimal("34"), new BigDecimal("0.70"));
        TaxYearRules.PumaRules puma = new TaxYearRules.PumaRules(
            new BigDecimal("0.20"), new BigDecimal("0.50"), new BigDecimal("6.5"), new BigDecimal("8"));
        TaxYearRules.PortageRules portage = new TaxYearRules.PortageRules(
            new BigDecimal("5.0"), new BigDecimal("10.0"), new BigDecimal("5.0"),
            new BigDecimal("10.0"), new BigDecimal("46.5"), new BigDecimal("23.5"));
        TaxYearRules.EmployeeBenefitsRules benefits = buildBenefits();
        TaxYearRules.GrandDeplacementScale grandDeplacement = new TaxYearRules.GrandDeplacementScale(
            new BigDecimal("21.40"), new BigDecimal("76.60"), new BigDecimal("56.80"), new BigDecimal("15"), new BigDecimal("30"));
        TaxYearRules.MealDeductionRules mealDeduction = new TaxYearRules.MealDeductionRules(
            new BigDecimal("5.45"), new BigDecimal("21.10"));
        // Arrêté du 25 fév. 2025 (2025-2027 eco-score EVs): 70% AEN abatement capped at €4,641.60/yr (forfait) / 50% €2,026.30 (réel)
        TaxYearRules.VehicleTaxRules vehicles = new TaxYearRules.VehicleTaxRules(
            new BigDecimal("30000"), new BigDecimal("20300"), new BigDecimal("18300"), new BigDecimal("9900"),
            new BigDecimal("70"), new BigDecimal("4641.60"), new BigDecimal("50"), new BigDecimal("2026.30"), new BigDecimal("25"));
        TaxYearRules.InnovationArtRules innovationArt = new TaxYearRules.InnovationArtRules(
            new BigDecimal("20000"), new BigDecimal("0.5"), 5, new BigDecimal("60"),
            new BigDecimal("20000"), new BigDecimal("0.5"), new BigDecimal("30"), new BigDecimal("20"), new BigDecimal("400000"));
        TaxYearRules.HoldingTaxRules holding = new TaxYearRules.HoldingTaxRules(
            new BigDecimal("5"), new BigDecimal("1"), new BigDecimal("4.55"), new BigDecimal("10"), new BigDecimal("34"));
        TaxYearRules.RealEstateRules realEstate = new TaxYearRules.RealEstateRules(
            new BigDecimal("85"), 25, new BigDecimal("23"), new BigDecimal("34"), new BigDecimal("46"),
            new BigDecimal("30"), new BigDecimal("15000"));
        TaxYearRules.PersonalNichesRules personalNiches = new TaxYearRules.PersonalNichesRules(
            new BigDecimal("10000"), new BigDecimal("18000"), new BigDecimal("115"),
            new BigDecimal("66"), new BigDecimal("75"), new BigDecimal("1000"));
        TaxYearRules.TaxZonesRules taxZones = new TaxYearRules.TaxZonesRules(
            5, new BigDecimal("75"), new BigDecimal("50"), new BigDecimal("25"), new BigDecimal("50000"));

        return new TaxYearRules(year, provisional, PASS_2026, PMSS_2026, SMIC_HOURLY_2026, SMIC_ANNUAL_2026,
            irScale, corporateTax, flatTax, acreAreArce, puma, portage, benefits, grandDeplacement, mealDeduction,
            vehicles, innovationArt, holding, realEstate, personalNiches, taxZones);
    }

    private static TaxYearRules.IrScale buildIrScale() {
        // Barème IR 2026 (LFI 2026, revenus 2025/2026, impots.gouv.fr)
        return new TaxYearRules.IrScale(
            List.of(
                new TaxYearRules.IrBracket(new BigDecimal("11600"), BigDecimal.ZERO),
                new TaxYearRules.IrBracket(new BigDecimal("29579"), new BigDecimal("11")),
                new TaxYearRules.IrBracket(new BigDecimal("84577"), new BigDecimal("30")),
                new TaxYearRules.IrBracket(new BigDecimal("181917"), new BigDecimal("41")),
                new TaxYearRules.IrBracket(null, new BigDecimal("45"))
            ),
            new BigDecimal("1807"), new BigDecimal("10"), new BigDecimal("479"), new BigDecimal("14555"),
            new BigDecimal("1982"), new BigDecimal("3277"), new BigDecimal("897"), new BigDecimal("1483"),
            new BigDecimal("45.25"), new BigDecimal("250000"), new BigDecimal("500000"),
            new BigDecimal("500000"), new BigDecimal("1000000"), new BigDecimal("20"),
            new BigDecimal("30"), new BigDecimal("29315")
        );
    }

    private static TaxYearRules.EmployeeBenefitsRules buildBenefits() {
        return new TaxYearRules.EmployeeBenefitsRules(
            new BigDecimal("200.25"), // 5% PMSS 2026
            new BigDecimal("7.32"), new BigDecimal("2591"), new BigDecimal("25"),
            new BigDecimal("560.10"), new BigDecimal("1867.02"), new BigDecimal("600"), new BigDecimal("900"),
            new BigDecimal("10.90"), new BigDecimal("59.40"), new BigDecimal("50"),
            new BigDecimal("0.08"), new BigDecimal("0.16"), new BigDecimal("20"), new BigDecimal("0.75"),
            new BigDecimal("3000"), new BigDecimal("6000"), new BigDecimal("0.10"), new BigDecimal("10"),
            new BigDecimal("88911"), new BigDecimal("37680")
        );
    }
}
