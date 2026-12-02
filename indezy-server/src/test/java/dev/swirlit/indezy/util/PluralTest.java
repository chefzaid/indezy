package dev.swirlit.indezy.util;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PluralTest {

    @Test
    void takesTheSingularForOneAndInFrenchForNoneToo() {
        assertThat(Plural.days(DocumentLanguage.EN, 1)).isEqualTo("1 day");
        assertThat(Plural.days(DocumentLanguage.EN, 0)).isEqualTo("0 days");
        assertThat(Plural.days(DocumentLanguage.EN, 12)).isEqualTo("12 days");
        assertThat(Plural.days(DocumentLanguage.FR, 1)).isEqualTo("1 jour");
        assertThat(Plural.days(DocumentLanguage.FR, 0)).isEqualTo("0 jour");
        assertThat(Plural.days(DocumentLanguage.FR, 2)).isEqualTo("2 jours");
        assertThat(Plural.count(DocumentLanguage.EN, 3, "entretien", "entretiens", "", "")).isEqualTo("3");
        assertThat(Plural.count(DocumentLanguage.FR, 1, "mois", "mois", "month", "months")).isEqualTo("1 mois");
        assertThat(Plural.count(DocumentLanguage.EN, 1, "mois", "mois", "month", "months")).isEqualTo("1 month");
    }
}
