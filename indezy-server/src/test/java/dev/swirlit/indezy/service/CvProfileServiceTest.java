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
        org.mockito.Mockito.lenient().when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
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
        org.mockito.Mockito.when(dossierSvc.dossier(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(1L),
            org.mockito.ArgumentMatchers.any())).thenReturn(DOSSIER);

        assertThat(svc.closestToProject(1L, 1L, 51L)).isPresent().get()
            .extracting(CvProfileDtos.Profile::id).isEqualTo(10L);
    }

    @Test
    void coversArchiveMakeDefaultReorderDefaultLookDuplicateAndTwinLifecycleGuards() {
        var profileRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        org.mockito.Mockito.lenient().when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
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

    @Test
    void coversCreateUpdateDeleteArchiveTwinHistoryRestoreFilesAndPreview() {
        var profileRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        org.mockito.Mockito.lenient().when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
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

        org.mockito.Mockito.when(dossierSvc.dossier(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(1L),
            org.mockito.ArgumentMatchers.any())).thenReturn(DOSSIER);
        org.mockito.Mockito.when(dossierSvc.missionIds(1L)).thenReturn(List.of(10L, 11L));
        org.mockito.Mockito.when(careerSvc.experiences(1L)).thenReturn(List.of(
            new dev.swirlit.indezy.dto.CareerDtos.Experience(20L, "Développeuse", "Éditeur", LocalDate.of(2015, 9, 1),
                LocalDate.of(2022, 12, 31), "Java", "Paie en Java.", false, null)));
        org.mockito.Mockito.when(profileRepo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.CvProfile p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(5L);
            }
            return p;
        });
        org.mockito.Mockito.when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));

        // create, listChecked (empty & populated), review
        assertThat(svc.listChecked(1L, 1L)).isEmpty();
        CvProfileDtos.Details details = new CvProfileDtos.Details("Java Lead", DocumentLanguage.FR, "Lead", "Summary",
            List.of("Java"), List.of(new CvProfileDtos.Item(10L, "M10")), List.of(new CvProfileDtos.Item(20L, "P20")),
            dev.swirlit.indezy.model.enums.DossierStyle.MODERN, "#112233", true, "Immediate", 700, null, true, true, true, true);
        CvProfileDtos.Profile created = svc.create(1L, 1L, details);
        assertThat(created.isDefault()).isTrue();

        dev.swirlit.indezy.model.CvProfile stored = new dev.swirlit.indezy.model.CvProfile();
        stored.setId(5L);
        stored.setFreelanceId(1L);
        stored.setName("Java Lead");
        stored.setLanguage(DocumentLanguage.FR);
        stored.setDefaultProfile(true);
        stored.setStyle(dev.swirlit.indezy.model.enums.DossierStyle.MODERN);
        stored.setAccent("#112233");
        stored.setPhoto(true);
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(5L, 1L)).thenReturn(java.util.Optional.of(stored));
        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrdered(1L)).thenReturn(List.of(stored));
        assertThat(svc.listChecked(1L, 1L)).hasSize(1);
        assertThat(svc.review(1L, 1L, 5L).id()).isEqualTo(5L);

        // update saves revision; wording + saveTwin creates EN twin linked both ways
        org.mockito.Mockito.when(revRepo.findByProfileIdOrderByCreatedAtDescIdDesc(5L)).thenReturn(List.of());
        svc.update(1L, 1L, 5L, details);
        CvProfileDtos.Wording wording = svc.wording(1L, 1L, 5L);
        assertThat(wording.language()).isEqualTo(DocumentLanguage.EN);
        CvProfileDtos.Profile twin = svc.saveTwin(1L, 1L, 5L, java.util.Map.of("headline", "Java Lead EN", "summary", "Summary EN",
            "mission-10", "Translated M10"));
        assertThat(twin.language()).isEqualTo(DocumentLanguage.EN);
        assertThat(stored.getTwinId()).isEqualTo(twin.id());

        // publicFile, file, defaultFile (with default and without), preview, closestToOffer
        ActivityReportService.PdfFile fakePdf = new ActivityReportService.PdfFile("cv.pdf", new byte[] {1});
        org.mockito.Mockito.when(dossierSvc.render(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(fakePdf);
        org.mockito.Mockito.when(dossierSvc.file(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(fakePdf);
        org.mockito.Mockito.when(userRepo.findById(1L)).thenReturn(java.util.Optional.empty());
        assertThat(svc.publicFile(1L, 1L, 5L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.FR,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF)).isEqualTo(fakePdf);
        assertThat(svc.file(1L, 1L, 5L, dev.swirlit.indezy.model.enums.DossierLayout.ANONYMOUS, null,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF)).isEqualTo(fakePdf);
        org.mockito.Mockito.when(profileRepo.findFirstByFreelanceIdAndDefaultProfileTrue(1L))
            .thenReturn(java.util.Optional.of(stored), java.util.Optional.empty());
        assertThat(svc.defaultFile(1L, 1L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.FR,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF)).isEqualTo(fakePdf);
        assertThat(svc.defaultFile(1L, 1L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.FR,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF)).isEqualTo(fakePdf);

        dev.swirlit.indezy.model.JobOffer offer = new dev.swirlit.indezy.model.JobOffer();
        offer.setSkills(List.of("Java"));
        org.mockito.Mockito.when(offerRepo.findById(33L)).thenReturn(java.util.Optional.of(offer));
        assertThat(svc.closestToOffer(1L, 1L, 33L)).isPresent();

        // archive default promotes next; delete unlinks twin and cleans shares/revisions
        dev.swirlit.indezy.model.CvProfile other = new dev.swirlit.indezy.model.CvProfile();
        other.setId(6L);
        other.setFreelanceId(1L);
        other.setName("Other");
        other.setLanguage(DocumentLanguage.FR);
        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(stored, other));
        svc.archive(1L, 5L, true);
        assertThat(other.isDefaultProfile()).isTrue();
        stored.setTwinId(6L);
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(6L, 1L)).thenReturn(java.util.Optional.of(other));
        svc.delete(1L, 5L);
        assertThat(other.getTwinId()).isNull();
        org.mockito.Mockito.verify(shareRepo).deleteByProfileId(5L);
        org.mockito.Mockito.verify(revRepo).deleteByProfileId(5L);
    }

    @Test
    void coversDefaultFileNullLanguageBlankAccentTwinSwitchHistoryRestoreAndRevisionsCap() {
        var profileRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        org.mockito.Mockito.lenient().when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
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

        org.mockito.Mockito.when(dossierSvc.dossier(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(1L),
            org.mockito.ArgumentMatchers.any())).thenReturn(DOSSIER);
        org.mockito.Mockito.when(dossierSvc.missionIds(1L)).thenReturn(List.of(10L, 11L));
        org.mockito.Mockito.when(careerSvc.experiences(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(profileRepo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
        org.mockito.Mockito.when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));

        // Blank accent normalized to null on create
        CvProfileDtos.Details blankAccent = new CvProfileDtos.Details("EN Lead", DocumentLanguage.EN, null, null,
            null, null, null, null, "   ", false, null, null, null, true, true, true, true);
        CvProfileDtos.Profile created = svc.create(1L, 1L, blankAccent);
        assertThat(created.accent()).isNull();

        // defaultFile with language == null resolves to default profile's language (EN)
        dev.swirlit.indezy.model.CvProfile enDefault = new dev.swirlit.indezy.model.CvProfile();
        enDefault.setId(7L);
        enDefault.setFreelanceId(1L);
        enDefault.setName("EN Lead");
        enDefault.setLanguage(DocumentLanguage.EN);
        enDefault.setDefaultProfile(true);
        org.mockito.Mockito.when(profileRepo.findFirstByFreelanceIdAndDefaultProfileTrue(1L))
            .thenReturn(java.util.Optional.of(enDefault));
        org.mockito.Mockito.when(revRepo.findByProfileIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(List.of());
        ActivityReportService.PdfFile fakePdf = new ActivityReportService.PdfFile("en.pdf", new byte[] {2});
        org.mockito.ArgumentCaptor<DocumentLanguage> langCap = org.mockito.ArgumentCaptor.forClass(DocumentLanguage.class);
        org.mockito.Mockito.when(dossierSvc.render(org.mockito.ArgumentMatchers.any(), langCap.capture(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(fakePdf);
        svc.defaultFile(1L, 1L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, null,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF);
        assertThat(langCap.getValue()).isEqualTo(DocumentLanguage.EN);

        // inLanguage switches to active FR twin when FR is requested; fileWithin + shapedDossier + preview + exists
        dev.swirlit.indezy.model.CvProfile frTwin = new dev.swirlit.indezy.model.CvProfile();
        frTwin.setId(8L);
        frTwin.setFreelanceId(1L);
        frTwin.setName("EN Lead (FR)");
        frTwin.setLanguage(DocumentLanguage.FR);
        enDefault.setTwinId(8L);
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(7L, 1L)).thenReturn(java.util.Optional.of(enDefault));
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(8L, 1L)).thenReturn(java.util.Optional.of(frTwin));
        org.mockito.Mockito.when(revRepo.findByProfileIdOrderByCreatedAtDescIdDesc(8L)).thenReturn(List.of());
        assertThat(svc.fileWithin(1L, 1L, 7L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.FR,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF)).isEqualTo(fakePdf);
        assertThat(svc.shapedDossier(1L, 1L, 7L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED)).isNotNull();
        assertThat(svc.exists(1L, 7L)).isTrue();
        org.mockito.Mockito.when(dossierSvc.preview(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(1)))
            .thenReturn(new dev.swirlit.indezy.pdf.PagePreview(new byte[] {9}, 1));
        assertThat(svc.preview(1L, 1L, blankAccent, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, 1).pages()).isEqualTo(1);

        // history, exportHistory, restore (and 404), plus changes() CERTIFICATION_REMOVED & title diff
        dev.swirlit.indezy.model.CvProfileRevision rev = new dev.swirlit.indezy.model.CvProfileRevision();
        rev.setId(90L);
        rev.setProfileId(7L);
        rev.setKind(dev.swirlit.indezy.model.CvProfileRevision.Kind.EDIT);
        rev.setDetails("{\"name\":\"Restored Name\",\"language\":\"FR\"}");
        org.mockito.Mockito.when(revRepo.findByProfileIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(List.of(rev));
        org.mockito.Mockito.when(revRepo.findByFreelanceIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(rev));
        org.mockito.Mockito.when(revRepo.findByIdAndProfileId(90L, 7L)).thenReturn(java.util.Optional.of(rev));
        assertThat(svc.history(1L, 7L)).hasSize(1);
        assertThat(svc.exportHistory(1L)).hasSize(1);
        assertThat(svc.restore(1L, 1L, 7L, 90L).name()).isEqualTo("Restored Name");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.restore(1L, 1L, 7L, 999L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        CvProfileDtos.Facts was = new CvProfileDtos.Facts(List.of("Java"), List.of("CKA"), java.util.Map.of(
            "mission-10", new CvProfileDtos.ItemFacts("Old Role", "2025-01-01", null, "Java")));
        CvProfileDtos.Facts now = new CvProfileDtos.Facts(List.of("Java"), List.of(), java.util.Map.of(
            "mission-10", new CvProfileDtos.ItemFacts("New Role", "2025-01-01", null, "Java")));
        assertThat(CvProfileService.changes(was, now, List.of("Java"), List.of(new CvProfileDtos.Item(10L, "Worded")), null))
            .extracting(CvProfileDtos.Change::kind)
            .containsExactly(CvProfileDtos.ChangeKind.CERTIFICATION_REMOVED, CvProfileDtos.ChangeKind.ITEM_CHANGED);
    }

    @Test
    void coversArchivedTwinRestoreDuplicateShortNameUnarchiveDefaultPromoteExportDedupAndRevisionPruning() {
        var profileRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        org.mockito.Mockito.lenient().when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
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

        org.mockito.Mockito.when(dossierSvc.dossier(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(1L),
            org.mockito.ArgumentMatchers.any())).thenReturn(DOSSIER);
        org.mockito.Mockito.when(dossierSvc.missionIds(1L)).thenReturn(List.of(10L));
        org.mockito.Mockito.when(careerSvc.experiences(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(profileRepo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.CvProfile p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(50L);
            }
            return p;
        });
        org.mockito.Mockito.when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.CvProfile p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(50L);
            }
            return p;
        });

        // saveTwin: new twin refused at limit; archived twin refused at limit; archived twin restored below limit
        dev.swirlit.indezy.model.CvProfile src = new dev.swirlit.indezy.model.CvProfile();
        src.setId(1L);
        src.setFreelanceId(1L);
        src.setName("Backend");
        src.setLanguage(DocumentLanguage.EN);
        dev.swirlit.indezy.model.CvProfile archivedTwin = new dev.swirlit.indezy.model.CvProfile();
        archivedTwin.setId(2L);
        archivedTwin.setFreelanceId(1L);
        archivedTwin.setName("Backend (FR)");
        archivedTwin.setLanguage(DocumentLanguage.FR);
        archivedTwin.setArchived(true);
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(1L, 1L)).thenReturn(java.util.Optional.of(src));
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(2L, 1L)).thenReturn(java.util.Optional.of(archivedTwin));

        org.mockito.Mockito.when(profileRepo.countByFreelanceIdAndArchivedFalse(1L)).thenReturn((long) CvProfileService.PROFILES_MAX);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.saveTwin(1L, 1L, 1L, java.util.Map.of()))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        src.setTwinId(2L);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.saveTwin(1L, 1L, 1L, java.util.Map.of()))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        org.mockito.Mockito.when(profileRepo.countByFreelanceIdAndArchivedFalse(1L)).thenReturn(1L);
        // Pruning when revisions exceed REVISIONS_MAX
        java.util.List<dev.swirlit.indezy.model.CvProfileRevision> tooMany = new java.util.ArrayList<>();
        for (int i = 0; i <= CvProfileService.REVISIONS_MAX; i++) {
            tooMany.add(new dev.swirlit.indezy.model.CvProfileRevision());
        }
        org.mockito.Mockito.when(revRepo.findByProfileIdOrderByCreatedAtDescIdDesc(2L)).thenReturn(tooMany);
        CvProfileDtos.Profile restoredTwin = svc.saveTwin(1L, 1L, 1L, java.util.Map.of("headline", "Back FR"));
        assertThat(restoredTwin.archived()).isFalse();
        assertThat(restoredTwin.language()).isEqualTo(DocumentLanguage.FR);
        org.mockito.Mockito.verify(revRepo).deleteAll(org.mockito.ArgumentMatchers.anyList());

        // wording allowed at limit when twin is already active
        org.mockito.Mockito.when(profileRepo.countByFreelanceIdAndArchivedFalse(1L)).thenReturn((long) CvProfileService.PROFILES_MAX);
        assertThat(svc.wording(1L, 1L, 1L).language()).isEqualTo(DocumentLanguage.FR);

        // duplicate short name adds " (copy)" and unarchive promotes to default when no default exists
        org.mockito.Mockito.when(profileRepo.countByFreelanceIdAndArchivedFalse(1L)).thenReturn(1L);
        org.mockito.Mockito.when(profileRepo.findFirstByFreelanceIdAndDefaultProfileTrue(1L)).thenReturn(java.util.Optional.empty());
        assertThat(svc.duplicate(1L, 1L, 1L).name()).isEqualTo("Backend (copy)");
        archivedTwin.setArchived(true);
        assertThat(svc.archive(1L, 2L, false).isDefault()).isTrue();

        // delete refused when referenced by attachment; closest with empty active list and empty asked skills
        org.mockito.Mockito.when(attRepo.existsByCvProfileId(1L)).thenReturn(true);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.delete(1L, 1L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceInUseException.class);

        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrdered(1L)).thenReturn(List.of());
        assertThat(svc.closest(1L, 1L, java.util.Set.of("java"))).isEmpty();
        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrdered(1L)).thenReturn(List.of(src));
        assertThat(svc.closest(1L, 1L, java.util.Set.of())).isPresent();
    }

    @Test
    void coversChangesMatrixClosestToProjectVisibilityTogglesAndTwinEdgeBranches() {
        var profileRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        org.mockito.Mockito.lenient().when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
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

        org.mockito.Mockito.when(dossierSvc.dossier(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(1L),
            org.mockito.ArgumentMatchers.any())).thenReturn(DOSSIER);
        org.mockito.Mockito.when(dossierSvc.missionIds(1L)).thenReturn(List.of(10L, 11L));
        org.mockito.Mockito.when(careerSvc.experiences(1L)).thenReturn(List.of());

        // 1. changes(): null skills, certs disabled, ITEM_REMOVED, unworded item skipped, dates & stack diff, ITEM_ADDED, missing-before skipped
        CvProfileDtos.Facts was = new CvProfileDtos.Facts(List.of("Java", "OldSkill"), List.of("CKA"), java.util.Map.of(
            "mission-10", new CvProfileDtos.ItemFacts("Lead", "2024-01-01", "2025-01-01", "Java"),
            "mission-11", new CvProfileDtos.ItemFacts("Gone", "2023-01-01", "2024-01-01", "Go"),
            "mission-12", new CvProfileDtos.ItemFacts("Same", "2022-01-01", "2023-01-01", "SQL")));
        CvProfileDtos.Facts now = new CvProfileDtos.Facts(List.of("Java", "Rust"), List.of("CKAD"), java.util.Map.of(
            "mission-10", new CvProfileDtos.ItemFacts("Lead", "2024-01-01", "2025-06-01", "Java, Kafka"),
            "mission-12", new CvProfileDtos.ItemFacts("Same", "2022-01-01", "2023-01-01", "SQL"),
            "mission-13", new CvProfileDtos.ItemFacts("Added", "2026-01-01", null, "Rust")));
        List<CvProfileDtos.Change> diff = CvProfileService.changes(was, now, List.of("Java", "OldSkill"),
            List.of(new CvProfileDtos.Item(10L, "Custom"), new CvProfileDtos.Item(11L, null),
                new CvProfileDtos.Item(12L, "  "), new CvProfileDtos.Item(99L, null)), null, false);
        assertThat(diff).extracting(CvProfileDtos.Change::kind).containsExactlyInAnyOrder(
            CvProfileDtos.ChangeKind.SKILL_REMOVED, CvProfileDtos.ChangeKind.SKILL_ADDED,
            CvProfileDtos.ChangeKind.ITEM_CHANGED, CvProfileDtos.ChangeKind.ITEM_REMOVED,
            CvProfileDtos.ChangeKind.ITEM_ADDED);
        assertThat(CvProfileService.changes(was, now, null, null, null, true))
            .extracting(CvProfileDtos.Change::kind)
            .containsExactlyInAnyOrder(CvProfileDtos.ChangeKind.CERTIFICATION_ADDED, CvProfileDtos.ChangeKind.CERTIFICATION_REMOVED);

        // 2. shape() with all show* toggles false & unknown mission id & blank text
        CvProfileDtos.Profile hidden = new CvProfileDtos.Profile(1L, "Minimal", false, DocumentLanguage.FR, null, "Sum",
            null, List.of(new CvProfileDtos.Item(10L, "  "), new CvProfileDtos.Item(999L, "X")), null,
            null, null, false, dev.swirlit.indezy.model.enums.DossierStyle.CLASSIC, null, false, null, null, null, 0L,
            false, false, false, false, 0);
        DossierDto shaped = CvProfileService.shape(DOSSIER, List.of(10L, 11L), List.of(), hidden);
        assertThat(shaped.summary()).isNull();
        assertThat(shaped.languages()).isEmpty();
        assertThat(shaped.certifications()).isEmpty();
        assertThat(shaped.education()).isEmpty();
        assertThat(shaped.missions()).hasSize(1);

        // 3. closestToProject: null repo, foreign project, matching project with multi-separator stack
        assertThat(svc.closestToProject(1L, 1L, 7L)).isEmpty();
        svc.setProjectRepository(projRepo);
        dev.swirlit.indezy.model.Freelance otherFl = new dev.swirlit.indezy.model.Freelance();
        otherFl.setId(99L);
        dev.swirlit.indezy.model.Project foreignProj = new dev.swirlit.indezy.model.Project();
        foreignProj.setFreelance(otherFl);
        org.mockito.Mockito.when(projRepo.findById(7L)).thenReturn(java.util.Optional.of(foreignProj));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.closestToProject(1L, 1L, 7L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        dev.swirlit.indezy.model.Project ownProj = new dev.swirlit.indezy.model.Project();
        ownProj.setTechStack("Java / , | Spring");
        org.mockito.Mockito.when(projRepo.findById(8L)).thenReturn(java.util.Optional.of(ownProj));
        dev.swirlit.indezy.model.CvProfile activeProf = new dev.swirlit.indezy.model.CvProfile();
        activeProf.setId(3L);
        activeProf.setFreelanceId(1L);
        activeProf.setName("All");
        activeProf.setLanguage(DocumentLanguage.FR);
        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrdered(1L)).thenReturn(List.of(activeProf));
        assertThat(svc.closestToProject(1L, 1L, 8L)).isPresent();

        // 4. create limit, no-op update skips revision, duplicate long name, reorder ignores unknown id, exported dedup, makeDefault
        org.mockito.Mockito.when(profileRepo.countByFreelanceIdAndArchivedFalse(1L)).thenReturn((long) CvProfileService.PROFILES_MAX);
        CvProfileDtos.Details details = new CvProfileDtos.Details("All", DocumentLanguage.FR, null, null, null, null, null,
            dev.swirlit.indezy.model.enums.DossierStyle.CLASSIC, null, false, null, null, null, true, true, true, true);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.create(1L, 1L, details))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(3L, 1L)).thenReturn(java.util.Optional.of(activeProf));
        org.mockito.Mockito.when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
        svc.update(1L, 1L, 3L, details);
        org.mockito.Mockito.verify(revRepo, org.mockito.Mockito.never()).save(org.mockito.ArgumentMatchers.any());

        org.mockito.Mockito.when(profileRepo.countByFreelanceIdAndArchivedFalse(1L)).thenReturn(1L);
        org.mockito.Mockito.when(profileRepo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
        org.mockito.Mockito.when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
        activeProf.setName("N".repeat(dev.swirlit.indezy.model.CvProfile.NAME_MAX));
        assertThat(svc.duplicate(1L, 1L, 3L).name()).hasSize(dev.swirlit.indezy.model.CvProfile.NAME_MAX);
        assertThat(svc.reorder(1L, List.of(999L, 3L))).hasSize(1);
        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(activeProf));
        assertThat(svc.makeDefault(1L, 3L).isDefault()).isTrue();

        // listChecked with non-null facts JSON + exported dedup when latest EXPORT matches current details
        activeProf.setName("All");
        svc.review(1L, 1L, 3L);
        assertThat(svc.listChecked(1L, 1L)).singleElement().satisfies(p -> assertThat(p.changes()).isEmpty());
        dev.swirlit.indezy.model.CvProfileRevision exportRev = new dev.swirlit.indezy.model.CvProfileRevision();
        exportRev.setKind(dev.swirlit.indezy.model.CvProfileRevision.Kind.EXPORT);
        exportRev.setDetails("{\"name\":\"All\",\"language\":\"FR\",\"style\":\"CLASSIC\",\"photo\":false,\"showEducation\":true," +
            "\"showCertifications\":true,\"showLanguages\":true,\"showSummary\":true}");
        org.mockito.Mockito.when(revRepo.findByProfileIdOrderByCreatedAtDescIdDesc(3L)).thenReturn(List.of(exportRev));
        org.mockito.Mockito.when(dossierSvc.render(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new ActivityReportService.PdfFile("a.pdf", new byte[] {1}));
        svc.file(1L, 1L, 3L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.FR,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF);
        org.mockito.Mockito.verify(revRepo, org.mockito.Mockito.never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void coversDefaultFileLanguageTwinFallbackWriteNullsAndClosestToProjectEdges() {
        var profileRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        org.mockito.Mockito.lenient().when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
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
        svc.setProjectRepository(projRepo);

        org.mockito.Mockito.when(dossierSvc.dossier(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(1L),
            org.mockito.ArgumentMatchers.any())).thenReturn(DOSSIER);
        org.mockito.Mockito.when(dossierSvc.missionIds(1L)).thenReturn(List.of(10L));
        org.mockito.Mockito.when(careerSvc.experiences(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(dossierSvc.render(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new ActivityReportService.PdfFile("cv.pdf", new byte[] {1}));
        org.mockito.Mockito.when(dossierSvc.file(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new ActivityReportService.PdfFile("fallback.pdf", new byte[] {2}));

        // 1. defaultFile: archived default falls back to dossiers.file(); active default with null language & archived/same-lang twin
        dev.swirlit.indezy.model.CvProfile defProf = new dev.swirlit.indezy.model.CvProfile();
        defProf.setId(10L);
        defProf.setFreelanceId(1L);
        defProf.setName("Default");
        defProf.setDefaultProfile(true);
        defProf.setLanguage(DocumentLanguage.FR);
        defProf.setArchived(true);
        org.mockito.Mockito.when(profileRepo.findFirstByFreelanceIdAndDefaultProfileTrue(1L))
            .thenReturn(java.util.Optional.of(defProf));
        assertThat(svc.defaultFile(1L, 1L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, null,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF).fileName()).isEqualTo("fallback.pdf");

        defProf.setArchived(false);
        defProf.setTwinId(11L);
        dev.swirlit.indezy.model.CvProfile wrongLangTwin = new dev.swirlit.indezy.model.CvProfile();
        wrongLangTwin.setId(11L);
        wrongLangTwin.setFreelanceId(1L);
        wrongLangTwin.setName("Twin");
        wrongLangTwin.setLanguage(DocumentLanguage.FR);
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(11L, 1L)).thenReturn(java.util.Optional.of(wrongLangTwin));
        assertThat(svc.defaultFile(1L, 1L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, null,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF).fileName()).isEqualTo("cv.pdf");
        assertThat(svc.defaultFile(1L, 1L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.EN,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF).fileName()).isEqualTo("cv.pdf");
        wrongLangTwin.setArchived(true);
        assertThat(svc.defaultFile(1L, 1L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.EN,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF).fileName()).isEqualTo("cv.pdf");

        // 2. closestToProject with owned freelance & punctuation-only skill token + closest with explicit skills list
        dev.swirlit.indezy.model.Freelance fl = new dev.swirlit.indezy.model.Freelance();
        fl.setId(1L);
        dev.swirlit.indezy.model.Project ownedProj = new dev.swirlit.indezy.model.Project();
        ownedProj.setFreelance(fl);
        ownedProj.setTechStack("Java, --- , Spring");
        org.mockito.Mockito.when(projRepo.findById(20L)).thenReturn(java.util.Optional.of(ownedProj));
        defProf.setSkills("[\"Java\"]");
        defProf.setStyle(null);
        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrdered(1L)).thenReturn(List.of(defProf));
        assertThat(svc.closestToProject(1L, 1L, 20L)).isPresent();
        assertThat(CvProfileService.dto(defProf).style()).isEqualTo(dev.swirlit.indezy.model.enums.DossierStyle.CLASSIC);

        // 3. write() with null language, null style, null/blank skill entries, non-blank accent, photo=true, show*=false
        org.mockito.Mockito.when(profileRepo.countByFreelanceIdAndArchivedFalse(1L)).thenReturn(0L);
        org.mockito.Mockito.when(profileRepo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.CvProfile p = inv.getArgument(0);
            p.setId(30L);
            return p;
        });
        org.mockito.Mockito.when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.CvProfile p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(30L);
            }
            return p;
        });
        CvProfileDtos.Details custom = new CvProfileDtos.Details("Custom", null, " ", " ",
            java.util.Arrays.asList(null, "  ", "Java", "Java"), List.of(), List.of(),
            null, " #1a2b3c ", true, "  ", 700, null, false, false, false, false);
        CvProfileDtos.Profile created = svc.create(1L, 1L, custom);
        assertThat(created.language()).isEqualTo(DocumentLanguage.FR);
        assertThat(created.accent()).isEqualTo("#1A2B3C");
        assertThat(created.photo()).isTrue();
        assertThat(created.skills()).containsExactly("Java");

        // 4. saveTwin with max-length source name skips suffix; wording with archived twin under limit & blank availability
        dev.swirlit.indezy.model.CvProfile longSrc = new dev.swirlit.indezy.model.CvProfile();
        longSrc.setId(40L);
        longSrc.setFreelanceId(1L);
        longSrc.setName("X".repeat(dev.swirlit.indezy.model.CvProfile.NAME_MAX));
        longSrc.setLanguage(DocumentLanguage.FR);
        longSrc.setAvailability("   ");
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(40L, 1L)).thenReturn(java.util.Optional.of(longSrc));
        assertThat(svc.saveTwin(1L, 1L, 40L, java.util.Map.of()).name())
            .hasSize(dev.swirlit.indezy.model.CvProfile.NAME_MAX);
        longSrc.setTwinId(11L);
        assertThat(svc.wording(1L, 1L, 40L).language()).isEqualTo(DocumentLanguage.EN);
    }

    @Test
    void coversRemainingChangesArchiveDeleteMakeDefaultExportAndAvatarPhotoBranches() {
        var profileRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        org.mockito.Mockito.lenient().when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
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

        // 1. changes(): chosen item absent in `was` but present in `now`, plus startsOn change
        CvProfileDtos.Facts was = new CvProfileDtos.Facts(List.of("Java"), List.of(), java.util.Map.of(
            "mission-10", new CvProfileDtos.ItemFacts("Lead", "2024-01-01", "2025-01-01", "Java")));
        CvProfileDtos.Facts now = new CvProfileDtos.Facts(List.of("Java"), List.of(), java.util.Map.of(
            "mission-10", new CvProfileDtos.ItemFacts("Lead", "2024-02-01", "2025-01-01", "Java"),
            "mission-11", new CvProfileDtos.ItemFacts("New", "2025-02-01", null, "Go")));
        List<CvProfileDtos.Change> changes = CvProfileService.changes(was, now, List.of("Java"),
            List.of(new CvProfileDtos.Item(10L, "Custom"), new CvProfileDtos.Item(11L, "New text")), null, false);
        assertThat(changes).singleElement().satisfies(c -> assertThat(c.fields()).containsExactly("dates"));

        // 2. archive non-default & unarchive when a default already exists; makeDefault flips non-chosen to false
        dev.swirlit.indezy.model.CvProfile def = new dev.swirlit.indezy.model.CvProfile();
        def.setId(1L);
        def.setFreelanceId(1L);
        def.setName("Def");
        def.setLanguage(DocumentLanguage.FR);
        def.setDefaultProfile(true);
        dev.swirlit.indezy.model.CvProfile other = new dev.swirlit.indezy.model.CvProfile();
        other.setId(2L);
        other.setFreelanceId(1L);
        other.setName("Other");
        other.setLanguage(DocumentLanguage.FR);
        other.setDefaultProfile(false);
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(2L, 1L)).thenReturn(java.util.Optional.of(other));
        org.mockito.Mockito.when(profileRepo.findFirstByFreelanceIdAndDefaultProfileTrue(1L))
            .thenReturn(java.util.Optional.of(def));
        org.mockito.Mockito.when(profileRepo.countByFreelanceIdAndArchivedFalse(1L)).thenReturn(1L);
        assertThat(svc.archive(1L, 2L, true).archived()).isTrue();
        assertThat(svc.archive(1L, 2L, false).isDefault()).isFalse();

        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(def, other));
        svc.makeDefault(1L, 2L);
        assertThat(def.isDefaultProfile()).isFalse();
        assertThat(other.isDefaultProfile()).isTrue();

        // 3. delete default profile promotes next; exported saves new EXPORT when latest EXPORT differs or is EDIT
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(1L, 1L)).thenReturn(java.util.Optional.of(def));
        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(other));
        def.setDefaultProfile(true);
        other.setDefaultProfile(false);
        svc.delete(1L, 1L);
        assertThat(other.isDefaultProfile()).isTrue();

        org.mockito.Mockito.when(dossierSvc.dossier(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(1L),
            org.mockito.ArgumentMatchers.any())).thenReturn(DOSSIER);
        org.mockito.Mockito.when(dossierSvc.missionIds(1L)).thenReturn(List.of(10L));
        org.mockito.Mockito.when(careerSvc.experiences(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(dossierSvc.render(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new ActivityReportService.PdfFile("cv.pdf", new byte[] {1}));

        dev.swirlit.indezy.model.CvProfileRevision editRev = new dev.swirlit.indezy.model.CvProfileRevision();
        editRev.setKind(dev.swirlit.indezy.model.CvProfileRevision.Kind.EDIT);
        dev.swirlit.indezy.model.CvProfileRevision staleExport = new dev.swirlit.indezy.model.CvProfileRevision();
        staleExport.setKind(dev.swirlit.indezy.model.CvProfileRevision.Kind.EXPORT);
        staleExport.setDetails("{\"name\":\"Different\",\"language\":\"FR\"}");
        org.mockito.Mockito.when(revRepo.findByProfileIdOrderByCreatedAtDescIdDesc(2L))
            .thenReturn(List.of(editRev), List.of(editRev), List.of(staleExport), List.of(staleExport));
        other.setPhoto(true);
        dev.swirlit.indezy.model.User user = new dev.swirlit.indezy.model.User();
        user.setAvatarImage("data:image/png;base64,iVBORw0KGgo=");
        org.mockito.Mockito.when(userRepo.findById(1L)).thenReturn(java.util.Optional.of(user));
        svc.file(1L, 1L, 2L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.FR,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF);
        svc.file(1L, 1L, 2L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.FR,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF);
        org.mockito.Mockito.verify(revRepo, org.mockito.Mockito.times(2)).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void coversArchivedFilterNullTwinDifferentLanguageAndTruncatedFields() {
        var profileRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        org.mockito.Mockito.lenient().when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> inv.getArgument(0));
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

        dev.swirlit.indezy.model.CvProfile def = new dev.swirlit.indezy.model.CvProfile();
        def.setId(1L);
        def.setFreelanceId(1L);
        def.setName("Def");
        def.setLanguage(DocumentLanguage.FR);
        def.setDefaultProfile(true);
        dev.swirlit.indezy.model.CvProfile other = new dev.swirlit.indezy.model.CvProfile();
        other.setId(2L);
        other.setFreelanceId(1L);
        other.setName("Other");
        other.setLanguage(DocumentLanguage.FR);
        other.setDefaultProfile(false);
        dev.swirlit.indezy.model.CvProfile archived = new dev.swirlit.indezy.model.CvProfile();
        archived.setId(3L);
        archived.setFreelanceId(1L);
        archived.setName("Archived");
        archived.setLanguage(DocumentLanguage.FR);
        archived.setArchived(true);

        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(1L, 1L)).thenReturn(java.util.Optional.of(def));
        org.mockito.Mockito.when(profileRepo.findByIdAndFreelanceId(2L, 1L)).thenReturn(java.util.Optional.of(other));
        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(archived, other));
        svc.delete(1L, 1L);
        assertThat(archived.isDefaultProfile()).isFalse();
        assertThat(other.isDefaultProfile()).isTrue();

        org.mockito.Mockito.when(profileRepo.findByFreelanceIdOrdered(1L)).thenReturn(List.of(archived, other));
        org.mockito.Mockito.when(dossierSvc.dossier(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(1L),
            org.mockito.ArgumentMatchers.any())).thenReturn(DOSSIER);
        org.mockito.Mockito.when(dossierSvc.missionIds(1L)).thenReturn(List.of(10L));
        org.mockito.Mockito.when(careerSvc.experiences(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(dossierSvc.render(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new ActivityReportService.PdfFile("cv.pdf", new byte[] {1}));
        dev.swirlit.indezy.model.JobOffer offer = new dev.swirlit.indezy.model.JobOffer();
        offer.setSkills(List.of("Java"));
        org.mockito.Mockito.when(offerRepo.findById(55L)).thenReturn(java.util.Optional.of(offer));
        assertThat(svc.closestToOffer(1L, 1L, 55L)).isPresent();

        other.setTwinId(null);
        other.setLanguage(DocumentLanguage.FR);
        org.mockito.Mockito.when(revRepo.findByProfileIdOrderByCreatedAtDescIdDesc(2L)).thenReturn(List.of());
        svc.file(1L, 1L, 2L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED, DocumentLanguage.EN,
            dev.swirlit.indezy.model.enums.DossierFormat.PDF);

        org.mockito.Mockito.when(profileRepo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.CvProfile p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(4L);
            }
            return p;
        });
        org.mockito.Mockito.when(profileRepo.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.CvProfile p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(4L);
            }
            return p;
        });
        CvProfileDtos.Profile twin = svc.saveTwin(1L, 1L, 2L, java.util.Map.of("availability", "A".repeat(200)));
        assertThat(twin.availability().length()).isLessThan(200);
    }
}
