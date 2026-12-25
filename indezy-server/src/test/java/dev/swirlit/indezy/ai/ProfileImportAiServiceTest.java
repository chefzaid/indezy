package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.model.enums.SkillLevel;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProfileImportAiServiceTest {

    private final AiService ai = mock(AiService.class);
    private final ProfileImportAiService service = new ProfileImportAiService(ai);

    private static byte[] pdfWithText(String text) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            if (text != null) {
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    cs.newLineAtOffset(50, 700);
                    cs.showText(text);
                    cs.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void readsPdfTextAndCleansAllSectionsDatesYearsLengthsAndDuplicates() throws Exception {
        byte[] pdf = pdfWithText("Ada Lovelace Senior Java Architect Paris");
        ProfileImportAiService.Reading raw = new ProfileImportAiService.Reading(
            " Ada ", "   ", null, "Paris", "Architect", "Swirl", "Summary",
            "https://swirlit.dev", "https://linkedin.com/in/ada", "https://github.com/ada",
            List.of(" Français ", "  ", "Français", "Anglais"),
            List.of(
                new ProfileImportAiService.Skill(null, 5),
                new ProfileImportAiService.Skill("  ", 3),
                new ProfileImportAiService.Skill(" Java ", 99, SkillLevel.EXPERT),
                new ProfileImportAiService.Skill("java", -2, null)
            ),
            List.of(
                new ProfileImportAiService.Certification(null, "A", "2024-01", null),
                new ProfileImportAiService.Certification("  ", "A", "2024-01", null),
                new ProfileImportAiService.Certification("AWS " + "x".repeat(220), "Amazon", "2024-05", "2027-05-15"),
                new ProfileImportAiService.Certification("AWS " + "x".repeat(220), "Dup", "bad-date", "2026-02-31")
            ),
            List.of(
                new ProfileImportAiService.PastPosition(null, "Dev", "2022-01", null, "d"),
                new ProfileImportAiService.PastPosition("Acme", "  ", "2022-01", null, "d"),
                new ProfileImportAiService.PastPosition("Acme", "Lead", "2022-03", null, "d".repeat(2100), "s".repeat(450)),
                new ProfileImportAiService.PastPosition("acme", "lead", "2022-03", "", "dup", null)
            ),
            List.of(
                new ProfileImportAiService.School("  ", "MSc", 2010, 2015),
                new ProfileImportAiService.School("EPITA", "MSc", 2010, 2015),
                new ProfileImportAiService.School("EPITA", "MSc", 1900, 2200),
                new ProfileImportAiService.School("MIT", null, 1800, 2300)
            ),
            "1 rue ".repeat(60),
            "1990-05-12",
            List.of(
                new ProfileImportAiService.Recommendation(" ", "CTO", "Too blank author name here indeed"),
                new ProfileImportAiService.Recommendation("Bob", "CTO", "Short"),
                new ProfileImportAiService.Recommendation("Bob", "CTO", "Great architect who delivered everything on schedule."),
                new ProfileImportAiService.Recommendation("bob", "CTO", "Great architect who delivered everything on schedule.")
            )
        );
        when(ai.structured(eq(1L), eq(AiFeature.POSTING), any(), any(), eq(ProfileImportAiService.Reading.class),
            anyLong(), eq(OutputConfig.Effort.LOW))).thenReturn(raw);

        ProfileImportAiService.Reading cleaned = service.read(1L, "cv.pdf", pdf);
        assertThat(cleaned.firstName()).isEqualTo("Ada");
        assertThat(cleaned.lastName()).isNull();
        assertThat(cleaned.languages()).containsExactly("Français", "Anglais");
        assertThat(cleaned.skills()).hasSize(1);
        assertThat(cleaned.skills().getFirst().years()).isEqualTo(50);
        assertThat(cleaned.certifications()).hasSize(1);
        assertThat(cleaned.certifications().getFirst().name()).hasSize(200);
        assertThat(cleaned.certifications().getFirst().obtainedOn()).isEqualTo("2024-05-01");
        assertThat(cleaned.certifications().getFirst().expiresOn()).isEqualTo("2027-05-15");
        assertThat(cleaned.positions()).hasSize(1);
        assertThat(cleaned.positions().getFirst().description()).hasSize(2000);
        assertThat(cleaned.positions().getFirst().stack()).hasSize(400);
        assertThat(cleaned.education()).hasSize(2);
        assertThat(cleaned.education().get(1).startYear()).isZero();
        assertThat(cleaned.education().get(1).endYear()).isZero();
        assertThat(cleaned.address()).hasSizeLessThanOrEqualTo(255);
        assertThat(cleaned.birthDate()).isEqualTo("1990-05-12");
        assertThat(cleaned.recommendations()).hasSize(1);

        // Null lists in Reading constructor & date parser edge cases
        ProfileImportAiService.Reading empty = new ProfileImportAiService.Reading(
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        assertThat(empty.skills()).isEmpty();
        assertThat(ProfileImportAiService.date(null)).isNull();
        assertThat(ProfileImportAiService.date("not-a-date")).isNull();
        assertThat(ProfileImportAiService.date("2026-02-31")).isNull();
        assertThat(ProfileImportAiService.date("2026-06")).isEqualTo("2026-06-01");
    }

    @Test
    void rejectsEmptyOversizedUnsupportedAndBlankTextFiles() throws Exception {
        assertThatThrownBy(() -> ProfileImportAiService.text("cv.pdf", new byte[0]))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> ProfileImportAiService.text("cv.pdf", new byte[ProfileImportAiService.FILE_MAX_BYTES + 1]))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> ProfileImportAiService.text("notes.txt", "hello".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(FieldRejectedException.class);
        byte[] emptyPdf = pdfWithText(null);
        assertThatThrownBy(() -> ProfileImportAiService.text("scan.pdf", emptyPdf))
            .isInstanceOf(FieldRejectedException.class)
            .hasMessageContaining("no text");
    }
}
