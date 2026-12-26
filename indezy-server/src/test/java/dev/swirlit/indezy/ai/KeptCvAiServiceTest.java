package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.ProfileCv;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.pdf.DocxParagraphs;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.DossierService;
import dev.swirlit.indezy.service.ProfileCvService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.List;

import static dev.swirlit.indezy.pdf.DocxParagraphsTest.docx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The kept Word CV reworded in place: no name reaches the AI, only faithful rewordings come back, written into the same file. */
class KeptCvAiServiceTest {

    private static final String SUMMARY = "Jean Dupont, développeur Java depuis 12 ans, a mené la refonte de la paie chez Banque Azur.";
    private static final String MISSION = "Conception de microservices Spring Boot et Kafka pour le traitement des paiements en temps réel.";
    private static final String CONTACT = "Écrivez-moi à jean.dupont@example.org pour toute mission freelance à Lyon ou à distance.";

    private final AiService ai = mock(AiService.class);
    private final DossierAiService dossierAi = mock(DossierAiService.class);
    private final DossierService dossiers = mock(DossierService.class);
    private final ProfileCvService cvFiles = mock(ProfileCvService.class);
    private final KeptCvAiService service = new KeptCvAiService(ai, dossierAi, dossiers, cvFiles);

    private static String paragraph(String text) {
        return "<w:p><w:r><w:t>" + text + "</w:t></w:r></w:p>";
    }

    private void keep(String fileName, byte[] content) {
        ProfileCv cv = new ProfileCv();
        cv.setFileName(fileName);
        cv.setContent(content);
        when(cvFiles.file(5L)).thenReturn(cv);
        when(dossiers.dossier(1L, 5L, DossierLayout.NAMED)).thenReturn(new DossierDto("Jean Dupont", "Développeur Java", "Lyon",
            List.of("jean.dupont@example.org"), null, List.of(), List.of(), List.of(),
            List.of(new DossierDto.Mission("Lead Java", "Banque Azur", LocalDate.of(2024, 1, 1), null, "Java", null)), List.of(), List.of(), null, null));
        when(dossierAi.projectTarget(9L)).thenReturn(new DossierAiService.Target("Lead Kafka", "Kafka", "Paiements temps réel."));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rewordsTheLongParagraphsWithoutNamesAndKeepsOnlyFaithfulOnes() {
        keep("Mon CV.docx", docx(paragraph("Jean Dupont") + paragraph(SUMMARY) + paragraph(MISSION) + paragraph(CONTACT)));
        when(ai.structured(eq(1L), eq(AiFeature.DOSSIER), anyString(), anyString(), eq(KeptCvAiService.Rewriting.class), anyLong(),
            any(OutputConfig.Effort.class))).thenReturn(new KeptCvAiService.Rewriting(List.of(
                new KeptCvAiService.Rewritten(1, "⟦1⟧, 12 ans de Java, a mené chez ⟦2⟧ la refonte temps réel de la paie."),
                new KeptCvAiService.Rewritten(2, "Microservices Kafka traitant 40 000 paiements par seconde."),
                new KeptCvAiService.Rewritten(3, "Invented"), new KeptCvAiService.Rewritten(0, "Title"))));

        KeptCvAiService.Review review = service.reviewProject(1L, 5L, 9L);

        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        verify(ai).structured(eq(1L), eq(AiFeature.DOSSIER), anyString(), context.capture(), eq(KeptCvAiService.Rewriting.class), anyLong(),
            any(OutputConfig.Effort.class));
        assertThat(context.getValue()).contains("Lead Kafka", "Paiements temps réel.", "[1] ⟦1⟧, développeur Java depuis 12 ans",
            "chez ⟦2⟧.", "[2] Conception de microservices").doesNotContain("Dupont", "Banque Azur", "example.org", "[0]", "[3]");
        // The names come back; a rewording stating a number its paragraph lacks is not offered, nor one for a paragraph not sent.
        assertThat(review.fileName()).isEqualTo("Mon CV.docx");
        assertThat(review.changes()).containsExactly(new KeptCvAiService.Change(1, SUMMARY,
            "Jean Dupont, 12 ans de Java, a mené chez Banque Azur la refonte temps réel de la paie."));
    }

    @Test
    void rewordsForAPastedPostingToo() {
        keep("cv.docx", docx(paragraph(MISSION)));
        when(ai.structured(eq(1L), eq(AiFeature.DOSSIER), anyString(), anyString(), eq(KeptCvAiService.Rewriting.class), anyLong(),
            any(OutputConfig.Effort.class))).thenReturn(new KeptCvAiService.Rewriting(null));

        assertThat(service.reviewPosting(1L, 5L, "Mission Kafka, paiements.").changes()).isEmpty();

        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        verify(ai).structured(eq(1L), eq(AiFeature.DOSSIER), anyString(), context.capture(), eq(KeptCvAiService.Rewriting.class), anyLong(),
            any(OutputConfig.Effort.class));
        assertThat(context.getValue()).contains("Description: Mission Kafka, paiements.", "[0] Conception de microservices");
    }

    @Test
    void translatesEveryParagraphNamesAndContactLinesLeftAsTheyAre() {
        keep("Mon CV.docx", docx(paragraph("Jean Dupont") + paragraph("Compétences") + paragraph(MISSION) + paragraph(CONTACT)));
        when(ai.structured(eq(1L), eq(AiFeature.DOSSIER), anyString(), anyString(), eq(KeptCvAiService.Rewriting.class), anyLong(),
            any(OutputConfig.Effort.class))).thenReturn(new KeptCvAiService.Rewriting(List.of(new KeptCvAiService.Rewritten(0, "⟦1⟧"),
                new KeptCvAiService.Rewritten(1, "Skills"),
                new KeptCvAiService.Rewritten(2, "Design of Spring Boot and Kafka microservices processing payments in real time."))));

        KeptCvAiService.Review review = service.translate(1L, 5L, DocumentLanguage.EN);

        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        verify(ai).structured(eq(1L), eq(AiFeature.DOSSIER), anyString(), context.capture(), eq(KeptCvAiService.Rewriting.class), anyLong(),
            any(OutputConfig.Effort.class));
        assertThat(context.getValue()).startsWith("Translate into English.").contains("[0] ⟦1⟧", "[1] Compétences").doesNotContain("Dupont", "example.org");
        assertThat(review.changes()).extracting(KeptCvAiService.Change::after)
            .containsExactly("Skills", "Design of Spring Boot and Kafka microservices processing payments in real time.");
        assertThat(review.cut()).isFalse();
        keep("vide.docx", docx(paragraph("2024") + paragraph(CONTACT)));
        assertThatThrownBy(() -> service.translate(1L, 5L, DocumentLanguage.FR))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("no text to translate");
    }

    @Test
    void rewordsForAPositioningTiedToNoOpportunity() {
        keep("cv.docx", docx(paragraph(MISSION)));
        when(ai.structured(eq(1L), eq(AiFeature.DOSSIER), anyString(), anyString(), eq(KeptCvAiService.Rewriting.class), anyLong(),
            any(OutputConfig.Effort.class))).thenReturn(new KeptCvAiService.Rewriting(List.of()));

        service.reviewPositioning(1L, 5L, " Tech lead Kafka ");
        service.reviewPositioning(1L, 5L, null);

        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        verify(ai, org.mockito.Mockito.times(2)).structured(eq(1L), eq(AiFeature.DOSSIER), anyString(), context.capture(),
            eq(KeptCvAiService.Rewriting.class), anyLong(), any(OutputConfig.Effort.class));
        assertThat(context.getAllValues().getFirst()).startsWith("<positioning>Tech lead Kafka</positioning>");
        assertThat(context.getAllValues().getLast()).startsWith("<positioning>as the CV stands, clearer</positioning>");
    }

    @Test
    void writesTheParagraphsKeptIntoTheSameFile() {
        keep("Mon CV.docx", docx(paragraph("Jean Dupont") + paragraph(SUMMARY)));

        ActivityReportService.PdfFile file = service.docx(5L, List.of(new KeptCvAiService.Kept(1, SUMMARY, " Jean Dupont, lead Java. ")));

        assertThat(file.fileName()).isEqualTo("Mon CV-tailored.docx");
        assertThat(DocxParagraphs.read(file.content())).containsExactly("Jean Dupont", "Jean Dupont, lead Java.");
        assertThatThrownBy(() -> service.docx(5L, List.of(new KeptCvAiService.Kept(1, "Another text", "x"))))
            .isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.docx(5L, List.of(new KeptCvAiService.Kept(7, SUMMARY, "x")))).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void refusesAKeptPdfOrAWordCvWithoutProse() {
        keep("cv.pdf", new byte[]{1});
        assertThatThrownBy(() -> service.reviewProject(1L, 5L, 9L)).isInstanceOf(InvalidStateException.class).hasMessageContaining(".docx");
        keep("cv.DOCX", docx(paragraph("Jean Dupont") + paragraph("Java, Kafka")));
        assertThatThrownBy(() -> service.reviewProject(1L, 5L, 9L)).isInstanceOf(InvalidStateException.class).hasMessageContaining("long enough");
    }

    @Test
    void masksEachNameOnceAndTellsFaithfulRewordings() {
        KeptCvAiService.Masks masks = new KeptCvAiService.Masks(List.of("Azur", "Banque Azur", " "));
        assertThat(masks.mask("Chez Banque Azur puis chez Azur, Banque Azur encore.")).isEqualTo("Chez ⟦1⟧ puis chez ⟦2⟧, ⟦1⟧ encore.");
        assertThat(masks.unmask("⟦2⟧ et ⟦1⟧, ⟦9⟧")).isEqualTo("Azur et Banque Azur, ⟦9⟧");
        assertThat(new KeptCvAiService.Masks(List.of()).mask("Rien")).isEqualTo("Rien");

        assertThat(KeptCvAiService.faithful("Chez ⟦1⟧ en 2024.", "En 2024 chez ⟦1⟧.")).isTrue();
        assertThat(KeptCvAiService.faithful("Chez ⟦1⟧ en 2024.", "En 2024.")).isFalse();
        assertThat(KeptCvAiService.faithful("Chez ⟦1⟧ en 2024.", "Chez ⟦1⟧ et ⟦2⟧ en 2024.")).isFalse();
        // A mark's digit is no number the paragraph states.
        assertThat(KeptCvAiService.faithful("Chez ⟦1⟧.", "Chez ⟦1⟧ depuis 1 an.")).isFalse();
        assertThat(KeptCvAiService.faithful("Court.", "Court, écrivez à a@b.fr.")).isFalse();
        assertThat(KeptCvAiService.faithful("Court.", "x".repeat(200))).isFalse();
    }

    @Test
    void sendsTheFirstParagraphsUpToTheLimit() {
        String prose = "Une phrase assez longue pour être un paragraphe de description d'une mission. ";
        String block = prose.repeat(25);
        List<String> paragraphs = List.of("Titre", prose, prose.repeat(20), "x".repeat(KeptCvAiService.PARAGRAPH_MAX + 1), block, block, block,
            block, block, block, prose);
        KeptCvAiService.Candidates candidates = KeptCvAiService.candidates(paragraphs, new KeptCvAiService.Masks(List.of()),
            KeptCvAiService.Selection.REWORDING);
        // Past 12,000 characters in all, nothing more is sent, not even a short paragraph after.
        assertThat(candidates.masked()).containsOnlyKeys(1, 2, 4, 5, 6, 7, 8);
        assertThat(candidates.cut()).isTrue();
        // A translation takes titles too, but neither a paragraph without a letter nor one past the length of a block.
        KeptCvAiService.Candidates translated = KeptCvAiService.candidates(List.of("Titre", "2024", " ", prose, "x".repeat(KeptCvAiService.PARAGRAPH_MAX + 1)),
            new KeptCvAiService.Masks(List.of()), KeptCvAiService.Selection.TRANSLATION);
        assertThat(translated.masked()).containsOnlyKeys(0, 3);
        assertThat(translated.cut()).isFalse();

        // Count limit cuts off once masked.size() >= selection.count()
        KeptCvAiService.Candidates countCut = KeptCvAiService.candidates(
            List.of("Alpha text", "Beta text", "Gamma text"),
            new KeptCvAiService.Masks(List.of()),
            new KeptCvAiService.Selection(1, 2, 10_000));
        assertThat(countCut.masked()).hasSize(2);
        assertThat(countCut.cut()).isTrue();

        // Unmask leaves index < 0 (e.g. ⟦0⟧) untouched
        KeptCvAiService.Masks masks = new KeptCvAiService.Masks(List.of("Azur"));
        masks.mask("Azur");
        assertThat(masks.unmask("⟦0⟧ et ⟦1⟧")).isEqualTo("⟦0⟧ et Azur");

        // Null fileName rejected as non-docx; AI response with null text or unknown paragraph number skipped
        keep(null, docx(paragraph(prose)));
        assertThatThrownBy(() -> service.reviewProject(1L, 5L, 9L)).isInstanceOf(InvalidStateException.class);

        keep("cv.docx", docx(paragraph(prose)));
        when(ai.structured(eq(1L), eq(AiFeature.DOSSIER), anyString(), anyString(), eq(KeptCvAiService.Rewriting.class), anyLong(),
            any(OutputConfig.Effort.class)))
            .thenReturn(new KeptCvAiService.Rewriting(List.of(
                new KeptCvAiService.Rewritten(0, null),
                new KeptCvAiService.Rewritten(999, "Orphan paragraph"))));
        assertThat(service.reviewProject(1L, 5L, 9L).changes()).isEmpty();
    }
}
