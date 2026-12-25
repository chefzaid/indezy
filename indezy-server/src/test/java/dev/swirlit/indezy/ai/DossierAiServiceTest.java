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
}
