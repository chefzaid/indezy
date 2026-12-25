package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CvProfileServiceTest {

    private static final DossierDto DOSSIER = new DossierDto("Alice Martin", "Développeuse Java", "Lyon", List.of(), "Dix ans de Java.",
        List.of(new DossierDto.Skill("Java", null, 10), new DossierDto.Skill("Kafka", null, 3), new DossierDto.Skill("Angular", null, 2)),
        List.of(), List.of(), List.of(new DossierDto.Mission("Lead Java", "Banque X", LocalDate.of(2025, 1, 6), null, "Java, Kafka", "Paie."),
            new DossierDto.Mission("Dev Angular", "Assureur", LocalDate.of(2023, 3, 1), LocalDate.of(2024, 12, 20), "Angular", "Front.")),
        List.of(new DossierDto.Mission("Développeuse", "Éditeur", LocalDate.of(2015, 9, 1), LocalDate.of(2022, 12, 31), "Java", "Paie en Java.")),
        List.of(), null, null);

    private static CvProfileDtos.Profile profile(String headline, List<String> skills, List<CvProfileDtos.Item> missions,
                                                 List<CvProfileDtos.Item> positions) {
        return new CvProfileDtos.Profile(1L, "Backend", true, DocumentLanguage.FR, headline, null, skills, missions,
            positions, null, null, false, null, null, false, List.of(), null, null, null, true, true, true, true, null);
    }

    @Test
    void drawsTheDossierWithTheProfilesChoicesAndTheProfilesFacts() {
        DossierDto shaped = CvProfileService.shape(DOSSIER, List.of(10L, 11L), List.of(20L), profile(" Lead backend Java ",
            List.of("kafka", "Java", "Rust"), List.of(new CvProfileDtos.Item(10L, " Paie migrée vers Kafka. "), new CvProfileDtos.Item(99L, "Partie")),
            List.of()));

        assertThat(shaped.position()).isEqualTo("Lead backend Java");
        assertThat(shaped.summary()).isEqualTo("Dix ans de Java.");
        // Rust is no longer in the profile, Angular is not chosen; the Angular mission and the position are left out.
        assertThat(shaped.skills()).extracting(DossierDto.Skill::name).containsExactly("Kafka", "Java");
        assertThat(shaped.missions()).singleElement().satisfies(mission -> {
            assertThat(mission.description()).isEqualTo("Paie migrée vers Kafka.");
            assertThat(mission.client()).isEqualTo("Banque X");
            assertThat(mission.startsOn()).isEqualTo(LocalDate.of(2025, 1, 6));
        });
        assertThat(shaped.positions()).isEmpty();
    }

    @Test
    void keepsWhatAProfileLeavesUnchosenAsTheProfileSays() {
        assertThat(CvProfileService.shape(DOSSIER, List.of(10L, 11L), List.of(20L), profile(" ", null, null, null))).isEqualTo(DOSSIER);
        // In the profile's order, a mission without its own wording as it is.
        assertThat(CvProfileService.shape(DOSSIER, List.of(10L, 11L), List.of(20L), profile(null, null,
            List.of(new CvProfileDtos.Item(11L, null), new CvProfileDtos.Item(10L, " ")), null)).missions())
            .extracting(DossierDto.Mission::role).containsExactly("Dev Angular", "Lead Java");
    }

    @Test
    void writesATwinsItemsInTheSourcesOrderWithTheirTranslatedWording() {
        java.util.Map<String, String> translated = java.util.Map.of("mission-10", "Payroll flows.", "position-20", "Payroll in Java.");
        assertThat(CvProfileService.twinItems("mission", null, List.of(10L, 11L), translated))
            .containsExactly(new CvProfileDtos.Item(10L, "Payroll flows."), new CvProfileDtos.Item(11L, null));
        assertThat(CvProfileService.twinItems("mission", List.of(new CvProfileDtos.Item(11L, "Front."), new CvProfileDtos.Item(10L, null)),
            List.of(10L, 11L), translated)).containsExactly(new CvProfileDtos.Item(11L, null), new CvProfileDtos.Item(10L, "Payroll flows."));
    }

    @Test
    void flagsTheChangesInTheFactsAProfileReliesOn() {
        CvProfileDtos.Facts was = new CvProfileDtos.Facts(List.of("Java", "Kafka"), List.of("CKA"), java.util.Map.of(
            "mission-10", new CvProfileDtos.ItemFacts("Lead Kafka", "2025-03-01", null, "Kafka"),
            "mission-11", new CvProfileDtos.ItemFacts("Dev Angular", "2023-03-01", "2024-12-20", "Angular"),
            "position-20", new CvProfileDtos.ItemFacts("Développeuse", "2015-09-01", "2022-12-31", "Java")));
        CvProfileDtos.Facts now = new CvProfileDtos.Facts(List.of("Java", "Rust"), List.of("CKA", "AWS SA"), java.util.Map.of(
            "mission-10", new CvProfileDtos.ItemFacts("Lead Kafka", "2025-03-01", "2026-10-31", "Kafka, Flink"),
            "mission-11", new CvProfileDtos.ItemFacts("Dev Angular", "2023-03-01", "2024-12-20", "Angular"),
            "mission-12", new CvProfileDtos.ItemFacts("Architecte", "2026-11-02", null, "AWS")));
        CvProfileDtos.Profile profile = profile(null, List.of("Kafka", "Java"), List.of(new CvProfileDtos.Item(10L, "Flux de paie."),
            new CvProfileDtos.Item(11L, null)), List.of(new CvProfileDtos.Item(20L, "Paie.")));

        assertThat(CvProfileService.changes(was, now, profile)).containsExactly(
            new CvProfileDtos.Change(CvProfileDtos.ChangeKind.SKILL_REMOVED, "Kafka", null),
            new CvProfileDtos.Change(CvProfileDtos.ChangeKind.SKILL_ADDED, "Rust", null),
            new CvProfileDtos.Change(CvProfileDtos.ChangeKind.CERTIFICATION_ADDED, "AWS SA", null),
            new CvProfileDtos.Change(CvProfileDtos.ChangeKind.ITEM_CHANGED, "Lead Kafka", List.of("dates", "stack")),
            new CvProfileDtos.Change(CvProfileDtos.ChangeKind.ITEM_ADDED, "Architecte", null),
            new CvProfileDtos.Change(CvProfileDtos.ChangeKind.ITEM_REMOVED, "Développeuse", null));
        // A profile showing all as the profile says relies on nothing but the certifications.
        assertThat(CvProfileService.changes(was, now, profile(null, null, null, null)))
            .containsExactly(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.CERTIFICATION_ADDED, "AWS SA", null));
        // A profile hiding certifications does not flag certification drift.
        CvProfileDtos.Profile noCerts = new CvProfileDtos.Profile(1L, "Backend", true, DocumentLanguage.FR, null, null, null, null,
            null, null, null, false, null, null, false, List.of(), null, null, null, true, false, true, true, null);
        assertThat(CvProfileService.changes(was, now, noCerts)).isEmpty();
        assertThat(CvProfileService.changes(was, was, profile)).isEmpty();
    }

    @Test
    void preservesCustomWordingLongerThanDefaultExcerptLimit() {
        String longWording = "Architecture distribuée Kafka. ".repeat(40).strip();
        assertThat(longWording.length()).isGreaterThan(DossierService.DESCRIPTION_LENGTH);
        DossierDto shaped = CvProfileService.shape(DOSSIER, List.of(10L, 11L), List.of(20L),
            profile(null, null, List.of(new CvProfileDtos.Item(10L, longWording)), null));
        assertThat(shaped.missions()).singleElement()
            .satisfies(mission -> assertThat(mission.description()).isEqualTo(longWording));
    }

    @Test
    void hidesSummaryWhenShowSummaryIsFalse() {
        CvProfileDtos.Profile hidden = new CvProfileDtos.Profile(1L, "Compact", true, DocumentLanguage.FR, null, "Custom summary", null, null,
            null, null, null, false, null, null, false, List.of(), null, null, null, true, true, true, false, null);
        assertThat(CvProfileService.shape(DOSSIER, List.of(10L, 11L), List.of(20L), hidden).summary()).isNull();
    }

    @Test
    void hidesOptionalSectionsWhenSectionTogglesAreFalse() {
        DossierDto full = new DossierDto("Alice", "Dev", "Paris", List.of(), "Bio", List.of(),
            List.of("FR"), List.of("CKA"), List.of(), List.of(), List.of(new DossierDto.Education("EPITA", "MSc", 2012, 2017)), null, null);
        CvProfileDtos.Profile minimal = new CvProfileDtos.Profile(1L, "Min", true, DocumentLanguage.FR, null, null, null, null,
            null, null, null, false, null, null, false, List.of(), "Immediate", 700, null, false, false, false, false, null);
        DossierDto shaped = CvProfileService.shape(full, List.of(), List.of(), minimal);
        assertThat(shaped.summary()).isNull();
        assertThat(shaped.languages()).isEmpty();
        assertThat(shaped.certifications()).isEmpty();
        assertThat(shaped.education()).isEmpty();
        assertThat(shaped.availability()).isEqualTo("Immediate");
        assertThat(shaped.dailyRate()).isEqualTo(700);
    }

    @Test
    void closestToProjectParsesPipeStacksAndEnforcesWorkspaceOwnership() {
        var profileRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        var revRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRevisionRepository.class);
        var intRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var attRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectAttachmentRepository.class);
        var dossierSvc = org.mockito.Mockito.mock(DossierService.class);
        var careerSvc = org.mockito.Mockito.mock(CareerService.class);
        var shareRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvShareRepository.class);
        var offerRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.JobOfferRepository.class);
        var userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        var projRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        CvProfileService svc = new CvProfileService(profileRepo, revRepo, intRepo, attRepo, dossierSvc, careerSvc,
            shareRepo, offerRepo, userRepo, Transactions.inline());

        assertThat(svc.closestToProject(1L, 1L, 99L)).isEmpty();
        svc.setProjectRepository(projRepo);

        dev.swirlit.indezy.model.Freelance other = new dev.swirlit.indezy.model.Freelance();
        other.setId(99L);
        dev.swirlit.indezy.model.Project foreign = new dev.swirlit.indezy.model.Project();
        foreign.setFreelance(other);
        org.mockito.Mockito.when(projRepo.findById(50L)).thenReturn(java.util.Optional.of(foreign));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.closestToProject(1L, 1L, 50L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        dev.swirlit.indezy.model.Freelance mine = new dev.swirlit.indezy.model.Freelance();
        mine.setId(1L);
        dev.swirlit.indezy.model.Project proj = new dev.swirlit.indezy.model.Project();
        proj.setFreelance(mine);
        proj.setTechStack("Java | Kafka ;  ");
        org.mockito.Mockito.when(projRepo.findById(51L)).thenReturn(java.util.Optional.of(proj));

        dev.swirlit.indezy.model.CvProfile javaCv = new dev.swirlit.indezy.model.CvProfile();
        javaCv.setId(10L);
        javaCv.setName("Java");
        javaCv.setLanguage(DocumentLanguage.FR);
        javaCv.setSkills("[\"Java\",\"Kafka\"]");
        dev.swirlit.indezy.model.CvProfile frontCv = new dev.swirlit.indezy.model.CvProfile();
        frontCv.setId(11L);
        frontCv.setName("Front");
        frontCv.setLanguage(DocumentLanguage.FR);
        frontCv.setSkills("[\"Angular\"]");
        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrdered(1L)).thenReturn(List.of(frontCv, javaCv));
        org.mockito.Mockito.when(dossierSvc.dossier(1L, 1L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED)).thenReturn(DOSSIER);

        assertThat(svc.closestToProject(1L, 1L, 51L)).isPresent().get()
            .extracting(CvProfileDtos.Profile::id).isEqualTo(10L);
    }

    @Test
    void coversArchiveMakeDefaultReorderDefaultLookDuplicateAndTwinLifecycleGuards() {
        var profileRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        var revRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRevisionRepository.class);
        var intRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var attRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectAttachmentRepository.class);
        var dossierSvc = org.mockito.Mockito.mock(DossierService.class);
        var careerSvc = org.mockito.Mockito.mock(CareerService.class);
        var shareRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvShareRepository.class);
        var offerRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.JobOfferRepository.class);
        var userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        CvProfileService svc = new CvProfileService(profileRepo, revRepo, intRepo, attRepo, dossierSvc, careerSvc,
            shareRepo, offerRepo, userRepo, Transactions.inline());

        dev.swirlit.indezy.model.CvProfile p1 = new dev.swirlit.indezy.model.CvProfile();
        p1.setId(1L);
        p1.setName("A".repeat(dev.swirlit.indezy.model.CvProfile.NAME_MAX));
        p1.setLanguage(DocumentLanguage.FR);
        p1.setDefaultProfile(true);
        dev.swirlit.indezy.model.CvProfile p2 = new dev.swirlit.indezy.model.CvProfile();
        p2.setId(2L);
        p2.setName("Archived");
        p2.setLanguage(DocumentLanguage.EN);
        p2.setArchived(true);

        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(1L, 1L)).thenReturn(java.util.Optional.of(p1));
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(2L, 1L)).thenReturn(java.util.Optional.of(p2));
        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrdered(1L)).thenReturn(List.of(p1, p2));
        org.mockito.Mockito.when(profileRepo.findFirstByFreelanceIdAndDefaultProfileTrue(1L)).thenReturn(java.util.Optional.of(p1));
        org.mockito.Mockito.when(profileRepo.countByFreelanceIdAndArchivedFalse(1L)).thenReturn((long) CvProfileService.PROFILES_MAX);

        // Limit guards on duplicate, unarchive, wording, and makeDefault on archived
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.duplicate(1L, 1L, 1L))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.archive(1L, 2L, false))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.wording(1L, 1L, 1L))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.makeDefault(1L, 2L))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        // Idempotent archive, reorder with subset, existsActive, defaultLook, and delete in-use guard
        assertThat(svc.archive(1L, 2L, true).archived()).isTrue();
        assertThat(svc.existsActive(1L, 2L)).isFalse();
        assertThat(svc.existsActive(1L, 1L)).isTrue();
        assertThat(svc.defaultLook(1L, 1L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED)).isNotNull();
        assertThat(svc.reorder(1L, List.of(2L))).hasSize(2);
        assertThat(p2.getDisplayOrder()).isZero();
        assertThat(p1.getDisplayOrder()).isEqualTo(1);

        org.mockito.Mockito.when(intRepo.existsByCvProfileId(1L)).thenReturn(true);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.delete(1L, 1L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceInUseException.class);
    }
}
