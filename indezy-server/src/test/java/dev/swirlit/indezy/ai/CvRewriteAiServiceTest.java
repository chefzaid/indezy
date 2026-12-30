package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.CareerDtos;
import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.CareerService;
import dev.swirlit.indezy.service.DossierService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CvRewriteAiServiceTest {

    private static DossierDto dossier() {
        return new DossierDto("A. M.", "Développeuse Java", "Lyon", List.of(), "Dix ans de Java.",
            List.of(new DossierDto.Skill("Java", null, 10), new DossierDto.Skill("Kafka", null, 3), new DossierDto.Skill("Angular", null, 2)),
            List.of("Anglais"), List.of("AWS Solutions Architect"),
            List.of(new DossierDto.Mission("Lead Java", null, LocalDate.of(2025, 1, 6), null, "Java, Kafka", "Migration vers Kafka."),
                new DossierDto.Mission("Dev Java", null, LocalDate.of(2023, 3, 1), LocalDate.of(2024, 12, 20), "Java", null)),
            List.of(new DossierDto.Mission("Développeuse", null, LocalDate.of(2015, 9, 1), LocalDate.of(2022, 12, 31), "Java", "Paie en Java.")),
            List.of(), null, null);
    }

    private static final List<CareerDtos.Experience> EXPERIENCES = List.of(new CareerDtos.Experience(70L, "Banque X", "Développeuse",
        LocalDate.of(2015, 9, 1), LocalDate.of(2022, 12, 31), "Paie en Java.", "Java", false, null));

    @Test
    void tellsTheAiThePositioningAndStyleButNoNameNorClient() {
        String context = CvRewriteAiService.context(dossier(), " Staff Java / Kafka ", CvRewriteAiService.Style.TECHNICAL, DocumentLanguage.EN);

        assertThat(context).startsWith("Answer in English.").contains("<positioning>Staff Java / Kafka</positioning>", "technical depth",
            "Past missions:\n1. Lead Java (2025-01-06 to now), stack: Java, Kafka", "Past positions:\n1. Développeuse (2015-09-01 to 2022-12-31)",
            "Description: none").doesNotContain("Banque X", "A. M.");
        assertThat(CvRewriteAiService.context(dossier(), "", null, DocumentLanguage.FR)).contains("<positioning>as the CV stands</positioning>",
            "impact");
    }

    @Test
    void keepsOnlyWhatTheAiMayChangeEachBlockBeforeAndAfter() {
        CvRewriteAiService.Rewriting rewriting = new CvRewriteAiService.Rewriting(" Lead Java / Kafka ", "Experte Java et Kafka.",
            List.of("kafka", "Rust", "java"), List.of(new CvRewriteAiService.Text(1, "Migration du SI vers Kafka."),
                new CvRewriteAiService.Text(2, "Inventée"), new CvRewriteAiService.Text(1, "Doublon")),
            List.of(new CvRewriteAiService.Text(1, "Logiciel de paie en Java.")));

        CvRewriteAiService.CvRewrite rewrite = CvRewriteAiService.review(dossier(), EXPERIENCES, rewriting);

        assertThat(rewrite.headline()).isEqualTo(new CvRewriteAiService.Block("Développeuse Java", "Lead Java / Kafka"));
        assertThat(rewrite.summary()).isEqualTo(new CvRewriteAiService.Block("Dix ans de Java.", "Experte Java et Kafka."));
        // Rust is not in the profile: dropped; Angular, not named, follows.
        assertThat(rewrite.skillsBefore()).containsExactly("Java", "Kafka", "Angular");
        assertThat(rewrite.skills()).containsExactly("Kafka", "Java", "Angular");
        // A mission without a description gets none; the first text for a number wins.
        assertThat(rewrite.missions()).extracting(CvRewriteAiService.Item::after).containsExactly("Migration du SI vers Kafka.", null);
        assertThat(rewrite.positions()).singleElement().isEqualTo(new CvRewriteAiService.Item(1, 70L, "Développeuse", "Paie en Java.",
            "Logiciel de paie en Java.", "Java"));
    }

    @Test
    void makesNothingUpForAnEmptyProfileAndKeepsAnUnwrittenSummaryEmpty() {
        DossierDto empty = new DossierDto("A. M.", null, null, List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, null);
        CvRewriteAiService.CvRewrite rewrite = CvRewriteAiService.review(empty, List.of(),
            new CvRewriteAiService.Rewriting("Expert", "Un résumé inventé", List.of(), List.of(), List.of()));

        assertThat(rewrite.headline().after()).isNull();
        assertThat(rewrite.summary().after()).isNull();
    }

    @Test
    void rendersTheReviewedWordingKeepingTheFacts() {
        DossierDto applied = CvRewriteAiService.apply(dossier(), new CvRewriteAiService.Reviewed("Lead Java", "x".repeat(950),
            List.of("Angular"), List.of(new CvRewriteAiService.Text(2, "Nouveau texte.")), List.of(new CvRewriteAiService.Text(1, "Paie."))));

        assertThat(applied.position()).isEqualTo("Lead Java");
        assertThat(applied.summary()).hasSizeLessThanOrEqualTo(DossierAiService.SUMMARY_MAX).endsWith("…");
        assertThat(applied.skills()).extracting(DossierDto.Skill::name).containsExactly("Angular", "Java", "Kafka");
        assertThat(applied.missions().get(0).description()).isEqualTo("Migration vers Kafka.");
        assertThat(applied.missions().get(1)).satisfies(mission -> {
            assertThat(mission.description()).isEqualTo("Nouveau texte.");
            assertThat(mission.startsOn()).isEqualTo(LocalDate.of(2023, 3, 1));
        });
        assertThat(applied.positions().getFirst().description()).isEqualTo("Paie.");
        // Nothing reviewed: the dossier as it is.
        assertThat(CvRewriteAiService.apply(dossier(), new CvRewriteAiService.Reviewed(" ", null, null, null, null))).isEqualTo(dossier());
    }

    @Test
    void writesTheApprovedWordingToTheProfileOnlyForItsOwnPositions() {
        UserRepository users = mock(UserRepository.class);
        CareerService career = mock(CareerService.class);
        User user = new User();
        user.setPosition("Développeuse Java");
        user.setBio("Dix ans de Java.");
        when(users.findById(3L)).thenReturn(Optional.of(user));
        when(career.experiences(9L)).thenReturn(EXPERIENCES);
        CvRewriteAiService service = new CvRewriteAiService(mock(AiService.class), mock(DossierService.class), career, users,
            mock(dev.swirlit.indezy.service.ProfileCvService.class));

        service.approve(3L, 9L, new CvRewriteAiService.Approved(" Lead Java ", null, List.of(new CvRewriteAiService.PositionText(70L, " Paie. "),
            new CvRewriteAiService.PositionText(99L, "Pas à elle"), new CvRewriteAiService.PositionText(70L, " "))));

        assertThat(user.getPosition()).isEqualTo("Lead Java");
        assertThat(user.getBio()).isEqualTo("Dix ans de Java.");
        verify(career).updateExperience(eq(9L), eq(70L), eq(new CareerDtos.ExperienceDetails("Banque X", "Développeuse",
            LocalDate.of(2015, 9, 1), LocalDate.of(2022, 12, 31), "Paie.", "Java", false)));
        verify(career, never()).updateExperience(eq(9L), eq(99L), any());
    }

    @Test
    void asksForOneRefinementKeepingTheLockedPhrasesThatAreInTheBlock() {
        String context = CvRewriteAiService.refineContext("Migration vers Kafka.", CvRewriteAiService.Refinement.HIGHLIGHT, " Kubernetes ",
            List.of("Kafka"), DocumentLanguage.EN);
        assertThat(context).startsWith("Answer in English.\nBring out Kubernetes, only where the block states it.")
            .contains("<block>\nMigration vers Kafka.\n</block>", "<locked>\n- Kafka\n</locked>");
        assertThat(CvRewriteAiService.refineContext("Texte.", CvRewriteAiService.Refinement.TRANSLATE, null, List.of(), DocumentLanguage.FR))
            .contains("Translate it into French").doesNotContain("<locked>");
    }

    @Test
    void refusesARefinementThatChangedALockedPhrase() {
        AiService ai = mock(AiService.class);
        CvRewriteAiService service = new CvRewriteAiService(ai, mock(DossierService.class), mock(CareerService.class), mock(UserRepository.class),
            mock(dev.swirlit.indezy.service.ProfileCvService.class));
        when(ai.structured(eq(3L), eq(AiFeature.DOSSIER), anyString(), anyString(), eq(CvRewriteAiService.Refined.class), anyLong(),
            any(OutputConfig.Effort.class))).thenReturn(new CvRewriteAiService.Refined(" Migration du SI vers Kafka. "));

        // A phrase the block does not hold is not asked for.
        assertThat(service.refine(3L, "Migration vers Kafka.", CvRewriteAiService.Refinement.SHORTER, null, List.of("Kafka", "Rust", " "),
            DocumentLanguage.FR)).isEqualTo("Migration du SI vers Kafka.");
        assertThatThrownBy(() -> service.refine(3L, "Migration vers Kafka.", CvRewriteAiService.Refinement.SHORTER, null,
            List.of("Migration vers"), DocumentLanguage.FR)).isInstanceOf(InvalidStateException.class).hasMessageContaining("locked phrase");
    }

    @Test
    void asksAtMostOneQuestionPerVagueBlockGivenAndWeavesTheAnswerIn() {
        AiService ai = mock(AiService.class);
        CvRewriteAiService service = new CvRewriteAiService(ai, mock(DossierService.class), mock(CareerService.class), mock(UserRepository.class),
            mock(dev.swirlit.indezy.service.ProfileCvService.class));
        when(ai.structured(eq(3L), eq(AiFeature.DOSSIER), anyString(), anyString(), eq(CvRewriteAiService.Questions.class), anyLong(),
            any(OutputConfig.Effort.class))).thenReturn(new CvRewriteAiService.Questions(List.of(
                new CvRewriteAiService.Question(" mission-1 ", " Combien de services migrés ? "),
                new CvRewriteAiService.Question("mission-1", "Doublon ?"), new CvRewriteAiService.Question("inventé", "Hors liste ?"),
                new CvRewriteAiService.Question("summary", " "))));

        assertThat(service.questions(3L, List.of(new CvRewriteAiService.BlockText("mission-1", "Migration vers Kafka."),
            new CvRewriteAiService.BlockText("summary", "Dix ans de Java."), new CvRewriteAiService.BlockText("vide", " ")), DocumentLanguage.FR))
            .containsExactly(new CvRewriteAiService.Question("mission-1", "Combien de services migrés ?"));
        assertThat(service.questions(3L, List.of(), DocumentLanguage.FR)).isEmpty();

        when(ai.structured(eq(3L), eq(AiFeature.DOSSIER), anyString(), anyString(), eq(CvRewriteAiService.Refined.class), anyLong(),
            any(OutputConfig.Effort.class))).thenReturn(new CvRewriteAiService.Refined("Migration de 40 services vers Kafka."));
        assertThat(service.refine(3L, "Migration vers Kafka.", CvRewriteAiService.Refinement.WEAVE, null, " 40 services ", List.of("Kafka"),
            DocumentLanguage.FR)).isEqualTo("Migration de 40 services vers Kafka.");
        verify(ai).structured(eq(3L), eq(AiFeature.DOSSIER), anyString(),
            org.mockito.ArgumentMatchers.contains("<answer>\n40 services\n</answer>"), eq(CvRewriteAiService.Refined.class), anyLong(),
            any(OutputConfig.Effort.class));
    }

    @Test
    void takesWhatNamesTheAuthorOutOfTheirOwnCvFile() {
        DossierDto named = new DossierDto("Alice Martin", null, null, List.of("alice@example.com", "06 12 34 56 78"), null, List.of(), List.of(),
            List.of(), List.of(new DossierDto.Mission("Lead Java", "Banque X", null, null, null, null)),
            List.of(new DossierDto.Mission("Développeuse", "Éditeur Paie", null, null, null, null)), List.of(), null, null);

        String redacted = CvRewriteAiService.redact("""
            ALICE MARTIN – alice@example.com – +33 6 12 34 56 78 – linkedin.com/in/alice-martin
            Banque X : migration de 40 services vers Kafka (Martinique exclue).
            Éditeur paie : refonte de la paie, 3 000 bulletins par mois. Voir https://exemple.fr/cv""", CvRewriteAiService.terms(named));

        assertThat(redacted).contains("migration de 40 services vers Kafka", "Martinique", "3 000 bulletins par mois")
            .doesNotContain("Alice", "ALICE", "Martin ", "MARTIN", "alice@example.com", "12 34 56 78", "Banque X", "Éditeur", "linkedin", "https");
        assertThat(CvRewriteAiService.fileContext(null)).isEmpty();
        assertThat(CvRewriteAiService.fileContext("Texte.")).contains("<cv_file>\nTexte.\n</cv_file>", "nothing it does not state");

        // Null name in DossierDto does not throw NPE during redaction term extraction
        DossierDto nameless = new DossierDto(null, null, null, List.of("a@b.fr"), null, List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of(), null, null);
        assertThat(CvRewriteAiService.terms(nameless)).containsExactly("a@b.fr");
    }

    @Test
    void coversRewriteRestoredFileRenderingStylesRefinementsCutAndApproveErrors() {
        AiService ai = mock(AiService.class);
        DossierService dossiers = mock(DossierService.class);
        CareerService career = mock(CareerService.class);
        UserRepository users = mock(UserRepository.class);
        dev.swirlit.indezy.service.ProfileCvService cvFiles = mock(dev.swirlit.indezy.service.ProfileCvService.class);
        CvRewriteAiService service = new CvRewriteAiService(ai, dossiers, career, users, cvFiles);

        when(dossiers.dossier(3L, 9L, dev.swirlit.indezy.model.enums.DossierLayout.ANONYMOUS)).thenReturn(dossier());
        when(dossiers.missionIds(9L)).thenReturn(List.of(101L));
        when(career.experiences(9L)).thenReturn(EXPERIENCES);
        when(ai.structured(eq(3L), eq(AiFeature.DOSSIER), anyString(), anyString(), eq(CvRewriteAiService.Rewriting.class), anyLong(),
            any(OutputConfig.Effort.class))).thenReturn(new CvRewriteAiService.Rewriting(
            "Staff Java", "Résumé concis.", List.of("Java"), List.of(), List.of()));

        CvRewriteAiService.CvRewrite rw = service.rewrite(3L, 9L, "Staff Java", CvRewriteAiService.Style.CONCISE, DocumentLanguage.FR, false);
        assertThat(rw.missions().get(0).id()).isEqualTo(101L);
        assertThat(rw.missions().get(1).id()).isNull();
        CvRewriteAiService.Coverage cov = new CvRewriteAiService.Coverage(List.of("Java"), List.of(), List.of("Go"));
        assertThat(rw.with(cov).coverage()).isEqualTo(cov);

        // restored() and file() rendering
        CvRewriteAiService.Reviewed reviewed = new CvRewriteAiService.Reviewed("Lead", "Bio", List.of("Kafka"), List.of(), List.of());
        assertThat(service.restored(3L, 9L, reviewed).headline().after()).isEqualTo("Lead");
        when(dossiers.dossier(3L, 9L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED)).thenReturn(dossier());
        var expectedPdf = new dev.swirlit.indezy.service.ActivityReportService.PdfFile("cv.pdf", new byte[]{1});
        when(dossiers.render(any(), eq(DocumentLanguage.EN), eq(dev.swirlit.indezy.model.enums.DossierFormat.DOCX)))
            .thenReturn(expectedPdf);
        assertThat(service.file(3L, 9L, new CvRewriteAiService.Rendering(dev.swirlit.indezy.model.enums.DossierLayout.NAMED,
            DocumentLanguage.EN, dev.swirlit.indezy.model.enums.DossierFormat.DOCX), reviewed)).isEqualTo(expectedPdf);

        // Styles & refinements context variants
        assertThat(CvRewriteAiService.context(dossier(), "Lead", CvRewriteAiService.Style.EXECUTIVE, DocumentLanguage.FR))
            .contains("business at stake");
        assertThat(CvRewriteAiService.refineContext("Texte", CvRewriteAiService.Refinement.TECHNICAL, null, List.of(), DocumentLanguage.FR))
            .contains("more technical");
        assertThat(CvRewriteAiService.refineContext("Texte", CvRewriteAiService.Refinement.PLAIN, null, List.of(), DocumentLanguage.FR))
            .contains("less jargon");
        assertThat(CvRewriteAiService.refineContext("Texte", CvRewriteAiService.Refinement.HIGHLIGHT, " ", List.of(), DocumentLanguage.FR))
            .contains("what matters most");
        assertThat(CvRewriteAiService.refineContext("Texte", null, null, List.of(), DocumentLanguage.FR))
            .contains("Make it shorter");

        // cut() strictly enforces <= max even with spaces right at the boundary
        String withSpaces = "word ".repeat(30);
        assertThat(CvRewriteAiService.apply(dossier(), new CvRewriteAiService.Reviewed(withSpaces, null, null, null, null)).position())
            .hasSizeLessThanOrEqualTo(CvRewriteAiService.HEADLINE_MAX).endsWith("…");

        // approve() throws 404 when user missing, and updates bio when summary provided
        when(users.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.approve(99L, 9L, new CvRewriteAiService.Approved(null, "Bio", null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        User user = new User();
        when(users.findById(3L)).thenReturn(Optional.of(user));
        service.approve(3L, 9L, new CvRewriteAiService.Approved(null, "Updated summary", List.of()));
        assertThat(user.getBio()).isEqualTo("Updated summary");
    }

    @Test
    void coversRecordNullGuardsQuestionsRefineWeaveEmptyReviewAndApproveEdges() {
        AiService ai = mock(AiService.class);
        DossierService dossiers = mock(DossierService.class);
        CareerService career = mock(CareerService.class);
        UserRepository users = mock(UserRepository.class);
        dev.swirlit.indezy.service.ProfileCvService cvFiles = mock(dev.swirlit.indezy.service.ProfileCvService.class);
        CvRewriteAiService service = new CvRewriteAiService(ai, dossiers, career, users, cvFiles);

        // Record compact constructor null defaults
        CvRewriteAiService.Rewriting emptyRew = new CvRewriteAiService.Rewriting(null, null, null, null, null);
        assertThat(emptyRew.skills()).isEmpty();
        assertThat(emptyRew.missions()).isEmpty();
        assertThat(emptyRew.positions()).isEmpty();
        assertThat(new CvRewriteAiService.Questions(null).questions()).isEmpty();

        // questions(): all invalid/null/blank filtered -> returns empty without AI call; valid blocks in EN with null/unknown/duplicate AI answers
        assertThat(service.questions(3L, java.util.Arrays.asList(
            null, new CvRewriteAiService.BlockText(null, "x"),
            new CvRewriteAiService.BlockText("k", null), new CvRewriteAiService.BlockText("k", "  ")),
            DocumentLanguage.FR)).isEmpty();
        when(ai.structured(eq(3L), eq(AiFeature.DOSSIER), any(), any(), eq(CvRewriteAiService.Questions.class), anyLong(), any()))
            .thenReturn(new CvRewriteAiService.Questions(List.of(
                new CvRewriteAiService.Question(null, "ignored"),
                new CvRewriteAiService.Question("unknown", "ignored"),
                new CvRewriteAiService.Question("b1", "   "),
                new CvRewriteAiService.Question("b1", "What latency drop?"),
                new CvRewriteAiService.Question("b1", "Duplicate ignored"))));
        List<CvRewriteAiService.Question> qs = service.questions(3L,
            List.of(new CvRewriteAiService.BlockText(" b1 ", " Built API ")), DocumentLanguage.EN);
        assertThat(qs).singleElement().satisfies(q -> assertThat(q.question()).isEqualTo("What latency drop?"));

        // refine(): WEAVE with blank & overlong answer, locked phrases with null/blank/overlong/absent, null refined result throws
        when(ai.structured(eq(3L), eq(AiFeature.DOSSIER), any(), any(), eq(CvRewriteAiService.Refined.class), anyLong(), any()))
            .thenReturn(new CvRewriteAiService.Refined("Kept phrase and woven impact"));
        String ok = service.refine(3L, "Kept phrase original", CvRewriteAiService.Refinement.WEAVE, "focus",
            "x".repeat(600), java.util.Arrays.asList(null, " ", "x".repeat(150), "NotPresent", "Kept phrase"), DocumentLanguage.EN);
        assertThat(ok).contains("Kept phrase");
        assertThat(service.refine(3L, "Kept phrase original", CvRewriteAiService.Refinement.WEAVE, null, "  ", null, DocumentLanguage.FR))
            .isNotBlank();
        when(ai.structured(eq(3L), eq(AiFeature.DOSSIER), any(), any(), eq(CvRewriteAiService.Refined.class), anyLong(), any()))
            .thenReturn(new CvRewriteAiService.Refined("  "));
        assertThatThrownBy(() -> service.refine(3L, "Text", CvRewriteAiService.Refinement.SHORTER, null, null, DocumentLanguage.FR))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        // review(): completely empty dossier & experiences shorter than positions & null/short terms
        DossierDto emptyDossier = new DossierDto(null, "Dev", null, List.of(), null, List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), null, null);
        CvRewriteAiService.CvRewrite revEmpty = CvRewriteAiService.review(emptyDossier, List.of(),
            new CvRewriteAiService.Rewriting("New Headline", "New Summary", List.of(), List.of(), List.of()));
        assertThat(revEmpty.headline().after()).isEqualTo("Dev");
        assertThat(revEmpty.summary().after()).isNull();
        assertThat(CvRewriteAiService.terms(emptyDossier)).isEmpty();
        assertThat(CvRewriteAiService.fileContext(null)).isEmpty();

        // review() with position having null description and shorter experiences list
        DossierDto withPos = new DossierDto("Ada", "Dev", null, List.of(), "Sum", List.of(), List.of(), List.of(), List.of(),
            List.of(new DossierDto.Mission("Eng", "Co", null, null, null, null)), List.of(), null, null);
        CvRewriteAiService.CvRewrite posRev = CvRewriteAiService.review(withPos, List.of(),
            new CvRewriteAiService.Rewriting("H", "S", List.of(), List.of(), List.of(new CvRewriteAiService.Text(1, "New"))));
        assertThat(posRev.positions().getFirst().id()).isNull();
        assertThat(posRev.positions().getFirst().after()).isNull();

        // approve() ignores unknown id and blank description, and handles null positions list
        User user = new User();
        when(users.findById(3L)).thenReturn(Optional.of(user));
        when(career.experiences(9L)).thenReturn(List.of(new dev.swirlit.indezy.dto.CareerDtos.Experience(
            10L, "Acme", "Dev", null, null, "Old", "Java", true, null)));
        service.approve(3L, 9L, new CvRewriteAiService.Approved(null, null, null));
        service.approve(3L, 9L, new CvRewriteAiService.Approved(null, null, List.of(
            new CvRewriteAiService.PositionText(999L, "Valid"),
            new CvRewriteAiService.PositionText(10L, "   "))));
        org.mockito.Mockito.verify(career, org.mockito.Mockito.never()).updateExperience(any(), any(), any());
    }

    @Test
    void coversNullElementsOverlongLockedRedactedFileTruncationSkillLevelAndItemsCap() throws java.io.IOException {
        AiService ai = mock(AiService.class);
        DossierService dossiers = mock(DossierService.class);
        CareerService career = mock(CareerService.class);
        UserRepository users = mock(UserRepository.class);
        dev.swirlit.indezy.service.ProfileCvService cvFiles = mock(dev.swirlit.indezy.service.ProfileCvService.class);
        CvRewriteAiService service = new CvRewriteAiService(ai, dossiers, career, users, cvFiles);

        // Valid question returned in questions()
        when(ai.structured(eq(3L), eq(AiFeature.DOSSIER), any(), any(), eq(CvRewriteAiService.Questions.class), anyLong(), any()))
            .thenReturn(new CvRewriteAiService.Questions(List.of(new CvRewriteAiService.Question("b1", "Scale?"))));
        assertThat(service.questions(3L, List.of(new CvRewriteAiService.BlockText("b1", "Built API")), DocumentLanguage.FR)).hasSize(1);

        // Locked phrase > LOCKED_LENGTH (200 chars) filtered out in refine()
        when(ai.structured(eq(3L), eq(AiFeature.DOSSIER), any(), any(), eq(CvRewriteAiService.Refined.class), anyLong(), any()))
            .thenReturn(new CvRewriteAiService.Refined("Shortened"));
        String bigBlock = "Z".repeat(250);
        assertThat(service.refine(3L, bigBlock, CvRewriteAiService.Refinement.SHORTER, null, List.of("Z".repeat(210)), DocumentLanguage.FR))
            .isEqualTo("Shortened");

        // fileText() / rewrite(fromFile=true) with short and >FILE_TEXT_MAX text + 1-char name token filtered in terms()
        DossierDto named = new DossierDto("A Martin", "Dev", "Lyon", List.of(), "Sum",
            List.of(new DossierDto.Skill("Java", dev.swirlit.indezy.model.enums.SkillLevel.EXPERT, 10)),
            List.of(), List.of(), List.of(), List.of(), List.of(), null, null);
        assertThat(CvRewriteAiService.terms(named)).containsExactly("A Martin", "Martin");
        assertThat(CvRewriteAiService.context(named, "Lead", CvRewriteAiService.Style.IMPACT, DocumentLanguage.FR))
            .contains("- Java, expert, 10 years");

        dev.swirlit.indezy.model.ProfileCv shortCv = new dev.swirlit.indezy.model.ProfileCv();
        shortCv.setFileName("cv.docx");
        shortCv.setContent(docx("Martin built API"));
        dev.swirlit.indezy.model.ProfileCv longCv = new dev.swirlit.indezy.model.ProfileCv();
        longCv.setFileName("cv.docx");
        longCv.setContent(docx("X".repeat(CvRewriteAiService.FILE_TEXT_MAX + 50)));
        when(cvFiles.file(9L)).thenReturn(shortCv, longCv);
        when(dossiers.dossier(3L, 9L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED)).thenReturn(named);
        assertThat(service.fileText(3L, 9L)).doesNotContain("Martin");
        assertThat(service.fileText(3L, 9L)).hasSize(CvRewriteAiService.FILE_TEXT_MAX);

        // review(): empty=false via skills only & via positions only; >15 items capped by ITEMS_MAX
        DossierDto skillsOnly = new DossierDto(null, "Dev", null, List.of(), null,
            List.of(new DossierDto.Skill("Java", null, 5)), List.of(), List.of(), List.of(), List.of(), List.of(), null, null);
        assertThat(CvRewriteAiService.review(skillsOnly, List.of(),
            new CvRewriteAiService.Rewriting("Lead", "Sum", List.of("Java"), List.of(), List.of())).headline().after()).isEqualTo("Lead");
        List<DossierDto.Mission> sixteen = java.util.stream.IntStream.rangeClosed(1, 16)
            .mapToObj(i -> new DossierDto.Mission("R" + i, null, null, null, null, "D" + i)).toList();
        DossierDto posOnly = new DossierDto(null, "Dev", null, List.of(), null, List.of(), List.of(), List.of(),
            List.of(), sixteen, List.of(), null, null);
        CvRewriteAiService.CvRewrite capped = CvRewriteAiService.review(posOnly, List.of(),
            new CvRewriteAiService.Rewriting("Lead", null, List.of(), List.of(), List.of(new CvRewriteAiService.Text(16, "Changed"))));
        assertThat(capped.positions().get(15).after()).isEqualTo("D16");

        // approve() with empty positions list makes no experience updates
        User user = new User();
        when(users.findById(3L)).thenReturn(Optional.of(user));
        when(career.experiences(9L)).thenReturn(List.of());
        service.approve(3L, 9L, new CvRewriteAiService.Approved(null, null, List.of()));
        verify(career, never()).updateExperience(any(), any(), any());
    }

    private static byte[] docx(String text) throws java.io.IOException {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(baos)) {
            zos.putNextEntry(new java.util.zip.ZipEntry("[Content_Types].xml"));
            zos.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new java.util.zip.ZipEntry("word/document.xml"));
            zos.write(("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>" +
                text + "</w:t></w:r></w:p></w:body></w:document>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }
}
