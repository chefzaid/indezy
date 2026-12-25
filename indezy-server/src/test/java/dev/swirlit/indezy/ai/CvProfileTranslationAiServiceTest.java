package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CvProfileTranslationAiServiceTest {

    private static final CvProfileDtos.Wording WORDING = new CvProfileDtos.Wording(3L, DocumentLanguage.EN, List.of(
        new CvProfileDtos.Block("headline", "Lead Kafka"), new CvProfileDtos.Block("summary", "Dix ans de Java."),
        new CvProfileDtos.Block("mission-10", "Flux de paie.")));

    @Test
    void sendsEachBlockByItsKeyAndKeepsOnlyTheTranslationsOfTheBlocksGiven() {
        assertThat(CvProfileTranslationAiService.context(WORDING)).startsWith("Translate into English.\n")
            .contains("<block key=\"mission-10\">\nFlux de paie.\n</block>");

        assertThat(CvProfileTranslationAiService.translated(WORDING, new CvProfileTranslationAiService.Translation(List.of(
            new CvProfileTranslationAiService.Block(" summary ", " Ten years of Java. "), new CvProfileTranslationAiService.Block("mission-10", " "),
            new CvProfileTranslationAiService.Block("mission-99", "Made up"))))).containsExactly(java.util.Map.entry("headline", "Lead Kafka"),
            java.util.Map.entry("summary", "Ten years of Java."), java.util.Map.entry("mission-10", "Flux de paie."));

        // French context, null block list, null key, and null text
        CvProfileDtos.Wording frWording = new CvProfileDtos.Wording(3L, DocumentLanguage.FR, List.of(
            new CvProfileDtos.Block("headline", "Lead Kafka")));
        assertThat(CvProfileTranslationAiService.context(frWording)).startsWith("Translate into French.\n");
        assertThat(new CvProfileTranslationAiService.Translation(null).blocks()).isEmpty();
        java.util.List<CvProfileTranslationAiService.Block> dirty = new java.util.ArrayList<>();
        dirty.add(new CvProfileTranslationAiService.Block(null, "x"));
        dirty.add(new CvProfileTranslationAiService.Block("headline", null));
        assertThat(CvProfileTranslationAiService.translated(frWording, new CvProfileTranslationAiService.Translation(dirty)))
            .containsEntry("headline", "Lead Kafka");

        // translate() skips AI on empty wording and invokes AI when non-empty
        AiService ai = org.mockito.Mockito.mock(AiService.class);
        dev.swirlit.indezy.service.CvProfileService profiles = org.mockito.Mockito.mock(dev.swirlit.indezy.service.CvProfileService.class);
        CvProfileTranslationAiService service = new CvProfileTranslationAiService(ai, profiles);

        org.mockito.Mockito.when(profiles.wording(1L, 2L, 3L)).thenReturn(new CvProfileDtos.Wording(3L, DocumentLanguage.EN, List.of()));
        service.translate(1L, 2L, 3L);
        org.mockito.Mockito.verifyNoInteractions(ai);
        org.mockito.Mockito.verify(profiles).saveTwin(1L, 2L, 3L, java.util.Map.of());

        org.mockito.Mockito.when(profiles.wording(1L, 2L, 4L)).thenReturn(WORDING);
        org.mockito.Mockito.when(ai.structured(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(AiFeature.DOSSIER),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.eq(CvProfileTranslationAiService.Translation.class),
            org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new CvProfileTranslationAiService.Translation(List.of(new CvProfileTranslationAiService.Block("headline", "Kafka Lead"))));
        service.translate(1L, 2L, 4L);
        org.mockito.Mockito.verify(profiles).saveTwin(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(2L),
            org.mockito.ArgumentMatchers.eq(4L), org.mockito.ArgumentMatchers.argThat(m -> "Kafka Lead".equals(m.get("headline"))));
    }
}
