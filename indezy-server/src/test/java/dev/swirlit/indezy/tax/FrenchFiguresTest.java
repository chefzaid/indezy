package dev.swirlit.indezy.tax;

import dev.swirlit.indezy.model.enums.MicroActivity;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class FrenchFiguresTest {

    @Test
    void coversDischargeRatesMealDeductibleAndEarlierYearFallback() {
        FrenchFigures.Year y2026 = FrenchFigures.of(2026);
        assertThat(y2026.rate(MicroActivity.BIC_SERVICES, true)).isEqualByComparingTo("22.9");
        assertThat(y2026.rate(MicroActivity.BNC_SSI, true)).isEqualByComparingTo("27.8");
        assertThat(y2026.rate(MicroActivity.BNC_CIPAV, false)).isEqualByComparingTo("23.2");

        // Year prior to 2025 falls back to earliest known year (2025)
        FrenchFigures.Year earliest = FrenchFigures.of(2020);
        assertThat(earliest.year()).isEqualTo(2025);
        assertThat(earliest.rate(MicroActivity.BNC_SSI, true)).isNull();

        assertThat(FrenchFigures.mealDeductible(null)).isEqualByComparingTo("0.00");
        assertThat(FrenchFigures.mealDeductible(new BigDecimal("4.00"))).isEqualByComparingTo("0.00");
        assertThat(FrenchFigures.mealDeductible(new BigDecimal("15.00"))).isEqualByComparingTo("9.55");
        assertThat(FrenchFigures.mealDeductible(new BigDecimal("30.00"))).isEqualByComparingTo("15.65");
    }
}
