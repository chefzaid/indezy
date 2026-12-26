package dev.swirlit.indezy.scraping.reader;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ForfaitBudgetTest {

    @Test
    void parsesRangesCapsFloorsSinglesDecimalsAndRejectsInvalidOrZero() {
        assertThat(ForfaitBudget.parse(null)).isEqualTo(ForfaitBudget.Range.NONE);
        assertThat(ForfaitBudget.parse("   ")).isEqualTo(ForfaitBudget.Range.NONE);
        assertThat(ForfaitBudget.parse("1 000 € à 10 000 €")).isEqualTo(new ForfaitBudget.Range(1000, 10000));
        assertThat(ForfaitBudget.parse("500,50 - 1200.75 EUR")).isEqualTo(new ForfaitBudget.Range(500, 1200));
        assertThat(ForfaitBudget.parse("0 à 0")).isEqualTo(ForfaitBudget.Range.NONE);
        assertThat(ForfaitBudget.parse("Moins de 2 500 €")).isEqualTo(new ForfaitBudget.Range(null, 2500));
        assertThat(ForfaitBudget.parse("Moins de 0 €")).isEqualTo(ForfaitBudget.Range.NONE);
        assertThat(ForfaitBudget.parse("Plus de 5 000 €")).isEqualTo(new ForfaitBudget.Range(5000, null));
        assertThat(ForfaitBudget.parse("Plus de 0 €")).isEqualTo(ForfaitBudget.Range.NONE);
        assertThat(ForfaitBudget.parse("Budget 3 200")).isEqualTo(new ForfaitBudget.Range(3200, 3200));
        assertThat(ForfaitBudget.parse("4500 EUR")).isEqualTo(new ForfaitBudget.Range(4500, 4500));
        assertThat(ForfaitBudget.parse("Budget: à discuter")).isEqualTo(ForfaitBudget.Range.NONE);
        assertThat(ForfaitBudget.parse("Budget 999999999 €")).isEqualTo(ForfaitBudget.Range.NONE);
        assertThat(ForfaitBudget.parse("No currency 5000")).isEqualTo(ForfaitBudget.Range.NONE);

        // Range with low == null and high != null ("0 à 5000"), >2 decimal digits, >8 digits, and BoampItTendersReader pagination
        assertThat(ForfaitBudget.parse("0 à 5000 €")).isEqualTo(new ForfaitBudget.Range(null, 5000));
        assertThat(ForfaitBudget.parse("10.1234 EUR")).isEqualTo(new ForfaitBudget.Range(101234, 101234));
        assertThat(ForfaitBudget.parse("123456789 EUR")).isEqualTo(ForfaitBudget.Range.NONE);

        BoampItTendersReader boamp = new BoampItTendersReader();
        dev.swirlit.indezy.scraping.FakeFetcher nonArr = new dev.swirlit.indezy.scraping.FakeFetcher()
            .page(BoampItTendersReader.API + 0, "{\"results\":{}}");
        java.util.List<dev.swirlit.indezy.scraping.ScrapedOffer> out = new java.util.ArrayList<>();
        try {
            boamp.read(nonArr, out::addAll);
            assertThat(out).isEmpty();
            StringBuilder fifty = new StringBuilder("{\"results\":[");
            for (int i = 0; i < 50; i++) {
                if (i > 0) {
                    fifty.append(',');
                }
                fifty.append("{\"idweb\":\"id-").append(i).append("\",\"objet\":\"Mission ").append(i).append("\"}");
            }
            fifty.append("]}");
            dev.swirlit.indezy.scraping.FakeFetcher paged = new dev.swirlit.indezy.scraping.FakeFetcher()
                .page(BoampItTendersReader.API + 0, fifty.toString())
                .page(BoampItTendersReader.API + 50, "{\"results\":[]}");
            boamp.read(paged, out::addAll);
            assertThat(out).hasSize(50);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
