package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.dto.SkillDetailDto;
import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.SkillLevel;
import dev.swirlit.indezy.pdf.DossierPdfRenderer;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DossierServiceTest {

    private final UserService users = mock(UserService.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final TrainingService trainings = mock(TrainingService.class);
    private final DossierPdfRenderer renderer = mock(DossierPdfRenderer.class);
    private final CareerService career = mock(CareerService.class);
    private final DossierService service = new DossierService(users, projects, trainings, career, renderer,
        Clock.fixed(Instant.parse("2026-11-14T10:00:00Z"), ZoneOffset.UTC), Transactions.inline());
    private final UserDto profile = new UserDto();

    private static Project project(String role, ProjectStatus status, LocalDate start, String client) {
        Project project = new Project();
        project.setRole(role);
        project.setStatus(status);
        project.setStartDate(start);
        project.setTechStack(" ");
        if (client != null) {
            Client company = new Client();
            company.setCompanyName(client);
            project.setClient(company);
        }
        return project;
    }

    @BeforeEach
    void setUp() {
        profile.setFirstName("Élodie");
        profile.setLastName("Martin");
        profile.setEmail("elodie@example.com");
        profile.setPhone(" ");
        profile.setPosition("Lead Java");
        profile.setBio("Quinze ans de Java.");
        profile.setSkills(List.of("Java", "Kafka"));
        profile.setSkillDetails(Map.of("Java", new SkillDetailDto(SkillLevel.EXPERT, 15)));
        profile.setLanguages(List.of("Français"));
        when(users.getUserProfile(1L)).thenReturn(profile);
        when(trainings.validCertifications(5L)).thenReturn(List.of("CKA"));
        when(career.experiences(5L)).thenReturn(List.of(new CareerDtos.Experience(1L, "Banque Exemple", "Développeuse Java",
            LocalDate.of(2015, 9, 1), LocalDate.of(2019, 6, 30), "Paie.", "Java 8", false, null)));
        when(career.educations(5L)).thenReturn(List.of(new CareerDtos.Education(2L, "INSA Lyon", "Ingénieure", 2010, 2015, false)));
        when(projects.findByFreelanceIdAndStatus(5L, ProjectStatus.WON)).thenReturn(List.of(
            project("Audit", ProjectStatus.WON, LocalDate.of(2024, 1, 8), "Banque"),
            project("Contact", ProjectStatus.CONTACT, LocalDate.of(2026, 1, 1), "Autre"),
            project("Lead", ProjectStatus.WON, LocalDate.of(2025, 3, 1), "Assurances"),
            project("Sans date", ProjectStatus.WON, null, null)));
    }

    @Test
    void namesTheAuthorAndTheClientsOfTheWonMissionsLatestFirst() {
        DossierDto dossier = service.dossier(1L, 5L, DossierLayout.NAMED);

        assertThat(dossier.name()).isEqualTo("Élodie Martin");
        assertThat(dossier.contact()).containsExactly("elodie@example.com");
        assertThat(dossier.skills()).containsExactly(new DossierDto.Skill("Java", SkillLevel.EXPERT, 15), new DossierDto.Skill("Kafka", null, null));
        assertThat(dossier.certifications()).containsExactly("CKA");
        assertThat(dossier.missions()).extracting(DossierDto.Mission::role).containsExactly("Lead", "Audit", "Sans date");
        assertThat(dossier.missions().get(0).client()).isEqualTo("Assurances");
        assertThat(dossier.missions().get(0).stack()).isNull();
        assertThat(dossier.positions()).containsExactly(new DossierDto.Mission("Développeuse Java", "Banque Exemple", LocalDate.of(2015, 9, 1),
            LocalDate.of(2019, 6, 30), "Java 8", "Paie."));
        assertThat(dossier.education()).containsExactly(new DossierDto.Education("INSA Lyon", "Ingénieure", 2010, 2015));
    }

    @Test
    void anonymizesWithInitialsNoContactAndNoClient() {
        DossierDto dossier = service.dossier(1L, 5L, DossierLayout.ANONYMOUS);

        assertThat(dossier.name()).isEqualTo("É. M.");
        assertThat(dossier.contact()).isEmpty();
        assertThat(dossier.missions()).allSatisfy(mission -> assertThat(mission.client()).isNull());
        assertThat(dossier.positions()).allSatisfy(position -> assertThat(position.client()).isNull());
    }

    @Test
    void namesTheFileAfterTheDossierInItsLanguage() {
        when(renderer.render(any(), eq(DocumentLanguage.EN), eq(LocalDate.of(2026, 11, 14)), any())).thenReturn(new byte[] {1});
        when(renderer.render(any(), eq(DocumentLanguage.FR), any(), any())).thenReturn(new byte[] {2});
        assertThat(service.pdf(1L, 5L, DossierLayout.NAMED, DocumentLanguage.EN).fileName()).isEqualTo("skills-profile-elodie-martin.pdf");
        assertThat(service.pdf(1L, 5L, DossierLayout.ANONYMOUS, DocumentLanguage.FR).fileName()).isEqualTo("dossier-competences-e-m.pdf");
    }

    @Test
    void cutsALongDescriptionAtAWordAndNamesAFileWithoutAName() {
        assertThat(DossierService.excerpt(null)).isNull();
        assertThat(DossierService.excerpt("Court.")).isEqualTo("Court.");
        String cut = DossierService.excerpt("mot ".repeat(200));
        assertThat(cut).endsWith("mot…").hasSizeLessThanOrEqualTo(DossierService.DESCRIPTION_LENGTH + 1);
        assertThat(DossierService.excerpt("x".repeat(700))).hasSize(DossierService.DESCRIPTION_LENGTH + 1);
        assertThat(DossierService.fileWord("")).isEqualTo("profile");
        UserDto nameless = new UserDto();
        assertThat(DossierService.initials(nameless)).isEmpty();
    }

    @Test
    void focusesTheDossierOnTheSkillsACompanyAskedFor() {
        DossierDto.Mission php = new DossierDto.Mission("Dev PHP", null, null, null, "PHP, Symfony", null);
        DossierDto.Mission kafka = new DossierDto.Mission("Lead Java", null, null, null, "Java; Kafka / Spring-Boot", null);
        DossierDto.Mission plain = new DossierDto.Mission("Dev Java", null, null, null, "Java", null);
        DossierDto dossier = new DossierDto("A. M.", null, null, List.of(), null, List.of(new DossierDto.Skill("PHP", null, null),
            new DossierDto.Skill("Spring Boot", null, null), new DossierDto.Skill("Java", null, null)), List.of(), List.of(),
            List.of(php, kafka, plain), List.of(php, plain), List.of(), null, null);

        DossierDto focused = DossierService.focused(dossier, java.util.Set.of("java", "springboot", "kafka"));

        assertThat(focused.skills()).extracting(DossierDto.Skill::name).containsExactly("Spring Boot", "Java", "PHP");
        assertThat(focused.missions()).containsExactly(kafka, plain, php);
        assertThat(focused.positions()).containsExactly(plain, php);
        assertThat(DossierService.focused(dossier, java.util.Set.of())).isSameAs(dossier);
    }

    @Test
    void coversDocxFilePreviewMissionIdsNullProfileFieldsAndNullMissionStackFocus() {
        when(renderer.docx(any(), eq(DocumentLanguage.FR), eq(LocalDate.of(2026, 11, 14)), any())).thenReturn(new byte[] {3, 4});
        when(renderer.preview(any(), eq(DocumentLanguage.EN), eq(LocalDate.of(2026, 11, 14)), any(), eq(1), eq(DossierService.PREVIEW_DPI)))
            .thenReturn(new dev.swirlit.indezy.pdf.PagePreview(new byte[] {9}, 2));

        ActivityReportService.PdfFile docx = service.file(1L, 5L, DossierLayout.NAMED, DocumentLanguage.FR,
            dev.swirlit.indezy.model.enums.DossierFormat.DOCX);
        assertThat(docx.fileName()).isEqualTo("dossier-competences-elodie-martin.docx");
        assertThat(docx.content()).containsExactly(3, 4);
        assertThat(service.missionIds(5L)).hasSize(3);

        profile.setFirstName("  ");
        profile.setLastName(null);
        profile.setSkills(null);
        profile.setSkillDetails(null);
        profile.setLanguages(null);
        profile.setAvailabilityDate(LocalDate.of(2027, 1, 1));
        DossierDto sparse = service.dossier(1L, 5L, DossierLayout.NAMED);
        assertThat(sparse.name()).isEmpty();
        assertThat(sparse.skills()).isEmpty();
        assertThat(sparse.languages()).isEmpty();
        assertThat(sparse.availability()).isEqualTo("2027-01-01");
        assertThat(service.preview(sparse, DocumentLanguage.EN, dev.swirlit.indezy.pdf.DossierLook.CLASSIC, 1).pages()).isEqualTo(2);

        DossierDto.Mission noStack = new DossierDto.Mission("PM", null, null, null, null, null);
        DossierDto.Mission emptyParts = new DossierDto.Mission("Dev", null, null, null, "Java, , ", null);
        DossierDto withNullStack = new DossierDto("A", null, null, List.of(), null, List.of(), List.of(), List.of(),
            List.of(noStack, emptyParts), List.of(), List.of(), null, null);
        assertThat(DossierService.focused(withNullStack, java.util.Set.of("java")).missions()).containsExactly(emptyParts, noStack);
    }
}
