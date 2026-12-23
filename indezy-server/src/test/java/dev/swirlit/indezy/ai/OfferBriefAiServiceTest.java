package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.model.enums.WorkMode;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What a member says they look for, read by the AI and turned into the offer feed's filters, within bounds. */
class OfferBriefAiServiceTest {

    @Test
    void turnsWhatIsSaidIntoFiltersWithinBounds() {
        OfferBriefAiService.Reading reading = new OfferBriefAiService.Reading(
            List.of(" Java ", "Kafka", "Java", "", "Spring", "AWS", "Docker", "K8s", "Go", "Rust", "Scala"), 9_000, 0, 7,
            Arrays.asList(WorkMode.REMOTE, null, WorkMode.REMOTE, WorkMode.HYBRID), List.of("Île-de-France", "ile de france", "Atlantide"),
            " 2027-01-15 ", 200, "  \"banque\"  ", Arrays.asList("défense", null, " "), null, 0, 0, false, false);

        OfferBriefAiService.Brief brief = OfferBriefAiService.brief(reading);

        // Eight skills at most, each once, trimmed.
        assertThat(brief.skills()).containsExactly("Java", "Kafka", "Spring", "AWS", "Docker", "K8s", "Go", "Rust");
        assertThat(brief.rateMin()).isEqualTo(3_000);
        assertThat(brief.minRemoteDays()).isEqualTo(5);
        assertThat(brief.workModes()).containsExactly(WorkMode.REMOTE, WorkMode.HYBRID);
        // Named regions as their codes, an unknown one dropped.
        assertThat(brief.regions()).containsExactly("11");
        assertThat(brief.startBefore()).isEqualTo(LocalDate.of(2027, 1, 15));
        assertThat(brief.durationMin()).isEqualTo(60);
        assertThat(brief.q()).isEqualTo("banque");
        assertThat(brief.avoid()).containsExactly("défense");
    }

    @Test
    void leavesWhatWasNotSaidEmpty() {
        OfferBriefAiService.Brief brief = OfferBriefAiService.brief(new OfferBriefAiService.Reading(null, 0, 0, 0, null, null, "bientôt", 0, " ",
            null, null, 0, 0, false, false));

        assertThat(brief.skills()).isEmpty();
        assertThat(brief.rateMin()).isNull();
        assertThat(brief.minRemoteDays()).isNull();
        assertThat(brief.workModes()).isEmpty();
        assertThat(brief.regions()).isEmpty();
        // A date the AI wrote wrong is left out rather than refused.
        assertThat(brief.startBefore()).isNull();
        assertThat(brief.durationMin()).isNull();
        assertThat(brief.q()).isNull();
        assertThat(brief.avoid()).isEmpty();
        assertThat(OfferBriefAiService.brief(new OfferBriefAiService.Reading(List.of(), 650, 0, 2, List.of(), List.of(), null, 6, null,
            List.of(), null, 0, 0, false, false))).satisfies(read -> {
                assertThat(read.rateMin()).isEqualTo(650);
                assertThat(read.minRemoteDays()).isEqualTo(2);
                assertThat(read.durationMin()).isEqualTo(6);
                assertThat(read.startBefore()).isNull();
            });
    }

    @Test
    void asksTheAiWithWhatTheMemberWroteBetweenTags() {
        AiService ai = mock(AiService.class);
        when(ai.structured(anyLong(), eq(AiFeature.POSTING), any(), contains("<brief>\nJava à Lyon, 600 € mini\n</brief>"),
            eq(OfferBriefAiService.Reading.class), anyLong(), any()))
            .thenReturn(new OfferBriefAiService.Reading(List.of("Java"), 600, 0, 0, List.of(), List.of("Auvergne-Rhône-Alpes"), null, 0, null,
                List.of(), null, 0, 0, false, false));

        OfferBriefAiService.Brief brief = new OfferBriefAiService(ai).read(5L, "  Java à Lyon, 600 € mini  ");

        assertThat(brief.skills()).containsExactly("Java");
        assertThat(brief.rateMin()).isEqualTo(600);
        assertThat(brief.regions()).containsExactly("84");
    }
}
