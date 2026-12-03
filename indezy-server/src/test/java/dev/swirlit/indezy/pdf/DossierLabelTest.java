package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.SkillLevel;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** The skills dossier's words, in French or in English. */
class DossierLabelTest {

    @Test
    void namesEachSkillLevelInBothLanguages() {
        for (DocumentLanguage language : DocumentLanguage.values()) {
            assertThat(Arrays.stream(SkillLevel.values()).map(level -> DossierLabel.level(level, language)))
                .doesNotHaveDuplicates().allSatisfy(name -> assertThat(name).isNotBlank());
        }
        assertThat(DossierLabel.level(SkillLevel.ADVANCED, DocumentLanguage.FR)).isEqualTo("confirmé");
        assertThat(DossierLabel.level(SkillLevel.ADVANCED, DocumentLanguage.EN)).isEqualTo("advanced");
        assertThat(DossierLabel.level(SkillLevel.BEGINNER, DocumentLanguage.FR)).isEqualTo("débutant");
        assertThat(DossierLabel.level(SkillLevel.INTERMEDIATE, DocumentLanguage.EN)).isEqualTo("intermediate");
    }

    @Test
    void writesEachLabelInTheDossiersLanguage() {
        for (DossierLabel label : DossierLabel.values()) {
            assertThat(label.in(DocumentLanguage.FR)).isNotBlank();
            assertThat(label.in(DocumentLanguage.EN)).isNotBlank();
        }
        assertThat(DossierLabel.TITLE.in(DocumentLanguage.EN)).isEqualTo("Skills profile");
        assertThat(DossierLabel.YEARS.format(DocumentLanguage.FR, "3 ans")).isEqualTo("3 ans");
        assertThat(DossierLabel.STACK.format(DocumentLanguage.EN, "Java, Kafka")).isEqualTo("Environment: Java, Kafka");
        assertThat(DossierLabel.RATE.format(DocumentLanguage.FR, "650")).isEqualTo("TJM : 650 € HT");
    }
}
