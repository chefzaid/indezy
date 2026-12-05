package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.PublicHoliday;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class ActivityReportLabelTest {

    @Test
    void namesEachPublicHolidayInBothLanguages() {
        for (DocumentLanguage language : DocumentLanguage.values()) {
            assertThat(Arrays.stream(PublicHoliday.values()).map(holiday -> ActivityReportLabel.holidayName(holiday, language)))
                .doesNotHaveDuplicates().allSatisfy(name -> assertThat(name).isNotBlank());
        }
        assertThat(ActivityReportLabel.holidayName(PublicHoliday.BASTILLE_DAY, DocumentLanguage.FR)).isEqualTo("Fête nationale");
        assertThat(ActivityReportLabel.holidayName(PublicHoliday.WHIT_MONDAY, DocumentLanguage.EN)).isEqualTo("Whit Monday");
        assertThat(ActivityReportLabel.HOLIDAY.format(DocumentLanguage.EN, ActivityReportLabel.holidayName(PublicHoliday.ARMISTICE, DocumentLanguage.EN)))
            .isEqualTo("Public holiday: Armistice Day");
    }

    @Test
    void namesEachStatus() {
        assertThat(Arrays.stream(ActivityReportStatus.values()).map(status -> ActivityReportLabel.of(status).in(DocumentLanguage.FR)))
            .containsExactlyInAnyOrder("Brouillon", "En attente de validation", "Validé", "Corrections demandées");
    }
}
