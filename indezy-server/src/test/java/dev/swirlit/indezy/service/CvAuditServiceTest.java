package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CvAuditServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

    private static DossierDto dossier(String summary, String city, List<DossierDto.Mission> missions) {
        return new DossierDto("A. M.", "Lead Java", city, List.of(), summary, List.of(new DossierDto.Skill("Java", null, 8)), List.of(), List.of(),
            missions, List.of(), List.of(), null, null);
    }

    private static DossierDto.Mission mission(String role, LocalDate start, LocalDate end, String description) {
        return new DossierDto.Mission(role, null, start, end, "Java", description);
    }

    @Test
    void findsTheNamesAnAnonymizedDossierStillGivesWhateverTheirCase() {
        DossierDto dossier = dossier("Dix ans chez la SNCF et chez Banque Éxemple.", "Lyon", List.of(
            mission("Lead Java", LocalDate.of(2025, 1, 1), null, "Migration de 40 services avec Julie Durand.")));

        CvAuditService.Audit audit = CvAuditService.audit(dossier, DocumentLanguage.FR, List.of("SNCF", "banque exemple", "Julie Durand", "Alice Corp"),
            TODAY, TODAY);

        assertThat(audit.leaks()).isTrue();
        assertThat(audit.findings()).filteredOn(finding -> finding.check() == CvAuditService.Check.LEAK)
            .extracting(CvAuditService.Finding::detail).containsExactly("SNCF", "banque exemple", "Julie Durand");
        // A name inside another word is not one: "SNCFR" does not leak "SNCF".
        assertThat(CvAuditService.audit(dossier("Chez SNCFR.", "Lyon", List.of()), DocumentLanguage.FR, List.of("SNCF"), TODAY, TODAY).leaks()).isFalse();
    }

    @Test
    void pointsOutWeakPhrasingMissingFiguresGapsAndTheOtherLanguage() {
        DossierDto dossier = dossier("Ten years of Java and Kafka for the banks and the insurers.", null, List.of(
            mission("Lead Java", LocalDate.of(2025, 6, 1), null, "J'ai participé à la migration du SI de paie."),
            mission("Dev Java", LocalDate.of(2023, 1, 1), LocalDate.of(2024, 12, 31), "Migration de 40 services vers Kafka."),
            mission("Dev", LocalDate.of(2022, 1, 1), LocalDate.of(2022, 6, 30), null)));

        CvAuditService.Audit audit = CvAuditService.audit(dossier, DocumentLanguage.FR, List.of(), null, TODAY);

        assertThat(audit.findings()).extracting(CvAuditService.Finding::check).contains(CvAuditService.Check.WEAK_PHRASING,
            CvAuditService.Check.OTHER_LANGUAGE, CvAuditService.Check.NO_FIGURE, CvAuditService.Check.NO_DESCRIPTION,
            CvAuditService.Check.DATE_GAP, CvAuditService.Check.MISSING_CITY, CvAuditService.Check.MISSING_AVAILABILITY)
            .doesNotContain(CvAuditService.Check.LEAK, CvAuditService.Check.MISSING_SUMMARY, CvAuditService.Check.LONG);
        assertThat(audit.findings()).filteredOn(finding -> finding.check() == CvAuditService.Check.DATE_GAP)
            .extracting(CvAuditService.Finding::detail).containsExactly("2022-06-30 – 2023-01-01", "2024-12-31 – 2025-06-01");
        assertThat(audit.findings()).filteredOn(finding -> finding.check() == CvAuditService.Check.WEAK_PHRASING).singleElement()
            .satisfies(finding -> assertThat(finding.block()).isEqualTo("Lead Java"));
        // The most serious first.
        assertThat(audit.findings().getFirst().severity()).isEqualTo(CvAuditService.Severity.WARNING);
        assertThat(audit.pages()).isEqualTo(1);
    }

    @Test
    void tellsAnEnglishDossierWrittenInFrenchButNotAShortOrMixedText() {
        DossierDto dossier = dossier("Dix ans de Java et de Kafka pour les banques et les assureurs.", "Lyon", List.of(
            mission("Lead Java", LocalDate.of(2025, 1, 1), null, "Migration of 40 services to Kafka for the payroll."),
            mission("Dev Java", LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31), "Kafka et Java pour 12 équipes."),
            mission("Dev", LocalDate.of(2023, 1, 1), LocalDate.of(2023, 12, 31), "Le service of the bank and des 3 assureurs with la paie.")));

        CvAuditService.Audit audit = CvAuditService.audit(dossier, DocumentLanguage.EN, List.of(), TODAY, TODAY);

        // Only the summary reads as French: the second mission has too few French words to tell, the third mixes both.
        assertThat(audit.findings()).filteredOn(finding -> finding.check() == CvAuditService.Check.OTHER_LANGUAGE).singleElement()
            .satisfies(finding -> assertThat(finding.detail()).isEqualTo("FR"));
    }

    @Test
    void saysWhenTheDossierRunsLongOrMissesItsSummary() {
        String longText = "Migration de services vers Kafka avec 40 équipes. ".repeat(220);
        CvAuditService.Audit audit = CvAuditService.audit(dossier(null, "Lyon", List.of(mission("Lead", LocalDate.of(2025, 1, 1), null, longText))),
            DocumentLanguage.FR, List.of(), TODAY, TODAY);
        assertThat(audit.pages()).isGreaterThan(CvAuditService.PAGES_MAX);
        assertThat(audit.findings()).extracting(CvAuditService.Finding::check).contains(CvAuditService.Check.LONG, CvAuditService.Check.MISSING_SUMMARY);
    }

    @Test
    void acceptsAvailabilityWrittenDirectlyOnTheCvProfile() {
        DossierDto withProfileAvailability = dossier("Dix ans de Java.", "Lyon", List.of()).withTerms("Disponible dès janvier", 650);
        CvAuditService.Audit audit = CvAuditService.audit(withProfileAvailability, DocumentLanguage.FR, List.of(), null, TODAY);
        assertThat(audit.findings()).extracting(CvAuditService.Finding::check).doesNotContain(CvAuditService.Check.MISSING_AVAILABILITY);
    }

    @Test
    void coversNonLeakFindingsBlankAvailabilityNullRoleMixedFrEnOverlappingPeriodsAndInstanceAudit() {
        // Non-empty findings without any LEAK -> audit.leaks() false; blank availability triggers MISSING_AVAILABILITY;
        // null mission role -> empty block label; mixed FR/EN text in FR dossier; null startsOn & nested overlapping mission
        DossierDto complex = dossier("Le service of the bank and des 3 assureurs with la paie.", "Lyon", List.of(
            mission(null, LocalDate.of(2024, 1, 1), LocalDate.of(2025, 12, 31), "Migration complète sans chiffres."),
            mission("Side Mission", LocalDate.of(2024, 6, 1), LocalDate.of(2024, 12, 31), "Refonte de 5 API."),
            mission("Undated", null, null, "Audit 10 services."))).withTerms("   ", 650);
        CvAuditService.Audit res = CvAuditService.audit(complex, DocumentLanguage.FR, List.of(), null, TODAY);
        assertThat(res.leaks()).isFalse();
        assertThat(res.findings()).extracting(CvAuditService.Finding::check).contains(CvAuditService.Check.MISSING_AVAILABILITY);

        // Instance service.leaks() exercises sensitive() with null & short (<3 chars) terms filtered out
        CvProfileService profiles = org.mockito.Mockito.mock(CvProfileService.class);
        DossierService dossiers = org.mockito.Mockito.mock(DossierService.class);
        dev.swirlit.indezy.repository.ClientRepository clients = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ClientRepository.class);
        dev.swirlit.indezy.repository.ContactRepository contacts = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        dev.swirlit.indezy.repository.FreelanceRepository freelances =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        java.time.Clock clock = java.time.Clock.fixed(java.time.Instant.parse("2026-11-28T10:00:00Z"), java.time.ZoneOffset.UTC);
        CvAuditService service = new CvAuditService(profiles, dossiers, clients, contacts, freelances, clock);

        dev.swirlit.indezy.model.Client shortClient = new dev.swirlit.indezy.model.Client();
        shortClient.setCompanyName("AB");
        dev.swirlit.indezy.model.Client realClient = new dev.swirlit.indezy.model.Client();
        realClient.setCompanyName("AcmeCorp");
        dev.swirlit.indezy.model.Contact cNullLast = new dev.swirlit.indezy.model.Contact();
        cNullLast.setFirstName("Bo");
        cNullLast.setLastName(null);
        org.mockito.Mockito.when(clients.findByFreelanceId(10L)).thenReturn(List.of(shortClient, realClient));
        org.mockito.Mockito.when(contacts.findByFreelanceId(10L)).thenReturn(List.of(cNullLast));
        org.mockito.Mockito.when(dossiers.dossier(1L, 10L, dev.swirlit.indezy.model.enums.DossierLayout.NAMED))
            .thenReturn(dossier("Bio", "Lyon", List.of()));

        assertThat(service.leaks(1L, 10L, dossier("Worked at AcmeCorp and AB.", "Lyon", List.of()))).containsExactly("AcmeCorp");
    }
}
