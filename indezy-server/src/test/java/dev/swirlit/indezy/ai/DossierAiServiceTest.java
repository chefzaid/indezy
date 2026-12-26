package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DossierAiServiceTest {

    private static DossierDto dossier(String summary, List<DossierDto.Mission> missions) {
        return new DossierDto("A. M.", "Développeuse Java", "Lyon", List.of(), summary,
            List.of(new DossierDto.Skill("Java", null, 8), new DossierDto.Skill("Kafka", null, 3), new DossierDto.Skill("Angular", null, null)),
            List.of("Anglais"), List.of("AWS"), missions, List.of(), List.of(), null, null);
    }

    private static DossierDto.Mission mission(String role, String description) {
        return new DossierDto.Mission(role, "Banque X", LocalDate.of(2025, 1, 1), null, "Java", description);
    }

    @Test
    void keepsOnlyWhatTheProfileSays() {
        DossierDto base = dossier("Dix ans de Java.", List.of(mission("Lead Java", "Paie."), mission("Dev Java", null)));
        DossierDto tailored = DossierAiService.apply(base, new DossierAiService.Tailoring(" Java et Kafka pour la paie. ",
            List.of("kafka", "Cobol", "Kafka", " Java "),
            List.of(new DossierAiService.MissionText(1, "Paie sur Kafka."), new DossierAiService.MissionText(2, "Inventée"),
                new DossierAiService.MissionText(7, "Hors liste"))));

        assertThat(tailored.summary()).isEqualTo("Java et Kafka pour la paie.");
        assertThat(tailored.skills()).extracting(DossierDto.Skill::name).containsExactly("Kafka", "Java", "Angular");
        assertThat(tailored.skills().getFirst().years()).isEqualTo(3);
        assertThat(tailored.missions()).extracting(DossierDto.Mission::description).containsExactly("Paie sur Kafka.", null);
        assertThat(tailored.missions().getFirst().client()).isEqualTo("Banque X");
        assertThat(tailored.name()).isEqualTo("A. M.");
        assertThat(tailored.certifications()).containsExactly("AWS");
    }

    @Test
    void keepsTheDossierWhenTheAnswerIsBlankOrTheProfileEmpty() {
        DossierDto base = dossier(null, List.of(mission("Lead Java", "Paie.")));
        DossierDto blank = DossierAiService.apply(base, new DossierAiService.Tailoring("  ", null, null));
        assertThat(blank.summary()).isNull();
        assertThat(blank.skills()).extracting(DossierDto.Skill::name).containsExactly("Java", "Kafka", "Angular");
        assertThat(blank.missions().getFirst().description()).isEqualTo("Paie.");

        DossierDto empty = new DossierDto("A. M.", null, null, List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, null);
        assertThat(DossierAiService.apply(empty, new DossierAiService.Tailoring("Experte reconnue.", List.of("Java"), List.of())).summary())
            .isNull();
        assertThat(DossierAiService.apply(empty, new DossierAiService.Tailoring("Titre", "Experte reconnue.", List.of("Java"), List.of(), List.of(), List.of())).position())
            .isNull();

        String longSummary = "mot ".repeat(400);
        assertThat(DossierAiService.apply(base, new DossierAiService.Tailoring(longSummary, null, null)).summary())
            .hasSizeLessThanOrEqualTo(DossierAiService.SUMMARY_MAX + 1).endsWith("…");
    }

    @Test
    void sendsNeitherTheNameNorTheClients() {
        Project project = new Project();
        project.setRole("Lead Kafka");
        project.setTechStack("Kafka");
        project.setDescription("Flux temps réel.");
        String context = DossierAiService.context(DossierAiService.Target.of(project), dossier("Dix ans de Java.", List.of(mission("Lead Java", "Paie."))), DocumentLanguage.EN);
        assertThat(context).contains("Answer in English", "Lead Kafka", "Flux temps réel.", "1. Lead Java (2025-01-01 to now), stack: Java",
            "Description: Paie.", "- Java, 8 years", "Certifications: AWS").doesNotContain("A. M.", "Banque X");
    }

    @Test
    void tailorsToAFeedOfferOrAPastedPostingLikeAnOpportunity() {
        JobOffer offer = new JobOffer();
        offer.setTitle("Tech lead Kafka");
        offer.setSkills(List.of("Kafka", "Java"));
        offer.setDescription("Plateforme de paiement.");
        DossierDto base = dossier("Dix ans de Java.", List.of(mission("Lead Java", "Paie.")));

        assertThat(DossierAiService.context(DossierAiService.Target.of(offer), base, DocumentLanguage.FR))
            .contains("Answer in French", "Role: Tech lead Kafka", "Stack: Kafka, Java", "Description: Plateforme de paiement.");
        String pasted = DossierAiService.context(DossierAiService.Target.posting("x".repeat(7_000)), base, DocumentLanguage.EN);
        assertThat(pasted).contains("Role: \nStack: \nDescription: " + "x".repeat(6_000) + "\n</mission>");
    }

    @Test
    void checksWhatTheTargetAsksForAgainstTheProfileAliasesFolded() {
        DossierDto base = new DossierDto("A. M.", null, null, List.of(), "Dix ans de Java.",
            List.of(new DossierDto.Skill("Java", null, 8), new DossierDto.Skill("Kubernetes", null, 2)), List.of(), List.of(),
            List.of(new DossierDto.Mission("Lead Java", null, LocalDate.of(2025, 1, 1), null, "Java, PostgreSQL", "Migration vers Kafka.")),
            List.of(), List.of(), null, null);

        CvRewriteAiService.Coverage coverage = DossierAiService.coverage(base, new DossierAiService.Target("Lead", "K8s, Postgres / Rust", null),
            List.of("kafka", "Java", " ", "Kubernetes"));

        // K8s is Kubernetes, listed; Postgres and Kafka are only named by a mission; Rust is held nowhere.
        assertThat(coverage.covered()).containsExactly("Kubernetes", "Java");
        assertThat(coverage.partial()).containsExactly("PostgreSQL", "kafka");
        assertThat(coverage.gaps()).containsExactly("Rust");
    }

    @Test
    void includesAndAppliesSalariedPositionsAndHeadline() {
        DossierDto base = new DossierDto("A. M.", "Développeuse Java", "Lyon", List.of(), "Dix ans de Java.",
            List.of(new DossierDto.Skill("Java", null, 8)), List.of(), List.of(),
            List.of(mission("Lead Java", "Paie.")),
            List.of(new DossierDto.Mission("Ingénieure", "Éditeur", LocalDate.of(2020, 1, 1), LocalDate.of(2022, 12, 31), "Java", "Backend.")),
            List.of(), null, null);
        String ctx = DossierAiService.context(DossierAiService.Target.posting("Lead Kafka"), base, DocumentLanguage.FR);
        assertThat(ctx).contains("Past positions:", "1. Ingénieure (2020-01-01 to 2022-12-31), stack: Java", "Description: Backend.");

        DossierDto tailored = DossierAiService.apply(base, new DossierAiService.Tailoring("Tech Lead Java / Kafka", "Résumé ciblé.",
            List.of("Java"), List.of(new DossierAiService.MissionText(1, "Paie Kafka.")),
            List.of(new DossierAiService.MissionText(1, "Architecture backend Java.")), List.of()));
        assertThat(tailored.position()).isEqualTo("Tech Lead Java / Kafka");
        assertThat(tailored.positions()).singleElement()
            .satisfies(pos -> assertThat(pos.description()).isEqualTo("Architecture backend Java."));
    }

    @Test
    void coversServiceMethodsFromFileOverlongHeadlineSpacelessSummaryCoverageAndMissionCap() {
        // 4-arg Tailoring constructor + overlong requirement (>60 chars) ignored in coverage
        DossierAiService.Tailoring fourArg = new DossierAiService.Tailoring("Sum", List.of("Java"), List.of(), List.of("Java", "x".repeat(65)));
        assertThat(fourArg.requirements()).hasSize(2);
        DossierDto base = new DossierDto("A. M.", "Dev", "Lyon", List.of(), "Sum",
            List.of(new DossierDto.Skill("Java", dev.swirlit.indezy.model.enums.SkillLevel.EXPERT, 8)),
            List.of(), List.of(),
            List.of(new DossierDto.Mission("Lead", null, LocalDate.of(2025, 1, 1), null, null, "Desc")),
            List.of(), List.of(), null, null);
        assertThat(DossierAiService.coverage(base, new DossierAiService.Target("Dev", "Java", null), List.of("x".repeat(65))).covered())
            .containsExactly("Java");
        assertThat(DossierAiService.context(DossierAiService.Target.posting("Hi"), base, DocumentLanguage.FR))
            .contains("- Java, expert, 8 years");

        // apply(): headline > 120 chars truncated, spaceless summary > SUMMARY_MAX cut at SUMMARY_MAX,
        // empty=false when only positions present, null dossier.position preserves null, >15 missions capped
        List<DossierDto.Mission> sixteen = java.util.stream.IntStream.rangeClosed(1, 16)
            .mapToObj(i -> mission("Role " + i, "Desc " + i)).toList();
        DossierDto many = new DossierDto("A. M.", null, "Lyon", List.of(), null, List.of(), List.of(), List.of(),
            List.of(), sixteen, List.of(), null, null);
        DossierDto applied = DossierAiService.apply(many, new DossierAiService.Tailoring(
            "H".repeat(130), "S".repeat(DossierAiService.SUMMARY_MAX + 30), List.of(), List.of(),
            List.of(new DossierAiService.MissionText(16, "Beyond cap")), List.of()));
        assertThat(applied.position()).isNull();
        assertThat(applied.summary()).hasSize(DossierAiService.SUMMARY_MAX + 1).endsWith("…");
        assertThat(applied.positions().get(15).description()).isEqualTo("Desc 16");
        assertThat(DossierAiService.apply(base, new DossierAiService.Tailoring("H".repeat(130), null, List.of(), List.of(), List.of(), List.of())).position())
            .hasSize(120);

        // Service wiring: reviewProject / reviewOffer / reviewPosting (with & without fromFile) + pdf / offerPdf / postingPdf
        AiService ai = org.mockito.Mockito.mock(AiService.class);
        dev.swirlit.indezy.repository.ProjectRepository projects = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        dev.swirlit.indezy.repository.JobOfferRepository offers = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.JobOfferRepository.class);
        dev.swirlit.indezy.service.DossierService dossiers = org.mockito.Mockito.mock(dev.swirlit.indezy.service.DossierService.class);
        dev.swirlit.indezy.service.CareerService career = org.mockito.Mockito.mock(dev.swirlit.indezy.service.CareerService.class);
        CvRewriteAiService cvRewrites = org.mockito.Mockito.mock(CvRewriteAiService.class);
        DossierAiService svc = new DossierAiService(ai, dev.swirlit.indezy.service.Transactions.inline(), projects, offers, dossiers, career, cvRewrites);

        Project proj = new Project();
        proj.setRole("Lead Java");
        JobOffer offer = new JobOffer();
        offer.setTitle("Staff Java");
        offer.setSkills(List.of("Java"));
        org.mockito.Mockito.when(projects.findById(1L)).thenReturn(java.util.Optional.of(proj));
        org.mockito.Mockito.when(offers.findById(2L)).thenReturn(java.util.Optional.of(offer));
        org.mockito.Mockito.when(dossiers.dossier(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(base);
        org.mockito.Mockito.when(career.experiences(9L)).thenReturn(List.of());
        org.mockito.Mockito.when(dossiers.missionIds(9L)).thenReturn(List.of(10L));
        org.mockito.Mockito.when(cvRewrites.fileText(1L, 9L)).thenReturn("Redacted CV");
        org.mockito.Mockito.when(ai.structured(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(DossierAiService.Tailoring.class), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any()))
            .thenReturn(new DossierAiService.Tailoring("Lead", "Sum", List.of("Java"),
                List.of(new DossierAiService.MissionText(1, "New")), List.of(), List.of("Java")));
        var pdfFile = new dev.swirlit.indezy.service.ActivityReportService.PdfFile("d.pdf", new byte[] {1});
        org.mockito.Mockito.when(dossiers.render(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(pdfFile);

        assertThat(svc.reviewProject(1L, 9L, 1L, DocumentLanguage.FR, true).fileText()).isEqualTo("Redacted CV");
        assertThat(svc.reviewProject(1L, 9L, 1L, DocumentLanguage.FR, false).fileText()).isNull();
        assertThat(svc.reviewOffer(1L, 9L, 2L, DocumentLanguage.EN, false).fileText()).isNull();
        assertThat(svc.reviewOffer(1L, 9L, 2L, DocumentLanguage.EN, true).fileText()).isEqualTo("Redacted CV");
        assertThat(svc.reviewPosting(1L, 9L, "Java role", DocumentLanguage.FR, true).fileText()).isEqualTo("Redacted CV");
        assertThat(svc.reviewPosting(1L, 9L, "Java role", DocumentLanguage.FR, false).fileText()).isNull();
        assertThat(svc.pdf(1L, 9L, 1L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.FR)).isEqualTo(pdfFile);
        assertThat(svc.offerPdf(1L, 9L, 2L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.FR)).isEqualTo(pdfFile);
        assertThat(svc.postingPdf(1L, 9L, "Java", dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.FR)).isEqualTo(pdfFile);
    }
}
