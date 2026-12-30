package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProjectExportServiceTest {

    @Mock
    private ProjectRepository projectRepository;

    @InjectMocks
    private ProjectExportService projectExportService;

    @Test
    void buildYearlySummaryCsv_ShouldFilterByYearAndSumRevenue() {
        // Given a 2025 project (revenue 600*220*6/12 = 66,000) and a 2024 project that must be excluded.
        Project in2025 = project("Backend Dev", ProjectStatus.WON, "Acme", "Malt",
            WorkMode.REMOTE, new MissionTerms(LocalDate.of(2025, 3, 1), 6, 600, 220));
        Project in2024 = project("Old Mission", ProjectStatus.WON, "Globex", "LinkedIn",
            WorkMode.ONSITE, new MissionTerms(LocalDate.of(2024, 1, 1), 12, 500, 240));
        when(projectRepository.findWithDetailsByFreelanceId(1L)).thenReturn(List.of(in2025, in2024));

        // When
        String csv = projectExportService.buildYearlySummaryCsv(1L, 2025, DocumentLanguage.EN);

        // Then only the 2025 row plus header and totals are present.
        String[] lines = csv.split("\r\n");
        assertThat(lines).hasSize(3);
        assertThat(lines[0]).isEqualTo(
            "Role,Status,Client,Middleman,Source,Pricing,Work mode,Start date,Ended on,Duration (months)," +
            "Daily rate (EUR),Fixed budget (EUR),Client daily rate (EUR),Margin (EUR),Days per year," +
            "Estimated revenue (EUR),Season,Lost reason");
        assertThat(lines[1]).isEqualTo("Backend Dev,Accepted,Acme,,Malt,Daily rate,Remote,2025-03-01,,6,600,,,,220,66000,,");
        assertThat(lines[2]).isEqualTo("Total,,,,,,,,,,,,,,,66000,,");
    }

    @Test
    void buildYearlySummaryCsv_WithoutYear_ShouldIncludeAllAndQuoteSpecialCharacters() {
        // Given a project whose role contains a comma, requiring CSV quoting.
        Project project = project("Lead, Platform", ProjectStatus.CONTACT, "Acme", null,
            null, new MissionTerms(LocalDate.of(2025, 5, 1), null, 700, null));
        when(projectRepository.findWithDetailsByFreelanceId(1L)).thenReturn(List.of(project));

        // When no year is given, all projects are exported.
        String csv = projectExportService.buildYearlySummaryCsv(1L, null, DocumentLanguage.EN);

        // Then the comma-containing field is wrapped in quotes and empty fields stay blank.
        String[] lines = csv.split("\r\n");
        assertThat(lines).hasSize(3);
        assertThat(lines[1]).isEqualTo("\"Lead, Platform\",Contact,Acme,,,Daily rate,,2025-05-01,,,700,,,,,,,");
        assertThat(lines[2]).isEqualTo("Total,,,,,,,,,,,,,,,0,,");
    }

    @Test
    void buildYearlySummaryCsv_ShouldKeepFormulaLikeTextAsText() {
        // Given typed names a spreadsheet would run as formulas.
        Project project = project("@SUM(A1)", ProjectStatus.WON, "=HYPERLINK(\"https://evil.example\",\"Open\")", "+33 Malt",
            null, new MissionTerms(LocalDate.of(2025, 5, 1), null, 700, null));
        when(projectRepository.findWithDetailsByFreelanceId(1L)).thenReturn(List.of(project));

        String[] lines = projectExportService.buildYearlySummaryCsv(1L, null, DocumentLanguage.EN).split("\r\n");

        // Then each starts with an apostrophe, so the cell stays text, quoted where it holds a comma or quotes.
        assertThat(lines[1]).isEqualTo("'@SUM(A1),Accepted,\"'=HYPERLINK(\"\"https://evil.example\"\",\"\"Open\"\")\",,'+33 Malt,Daily rate,,2025-05-01,,,700,,,,,,,");
    }

    @Test
    void buildYearlySummaryCsv_InFrench_ShouldUseFrenchNamesAndSemicolons() {
        Project project = project("Lead Java; Kafka", ProjectStatus.WITHDRAWN, "Acme", "Malt",
            WorkMode.HYBRID, new MissionTerms(LocalDate.of(2025, 3, 1), 6, 600, 220));
        when(projectRepository.findWithDetailsByFreelanceId(1L)).thenReturn(List.of(project));

        String[] lines = projectExportService.buildYearlySummaryCsv(1L, null, DocumentLanguage.FR).split("\r\n");

        // As a French spreadsheet opens it: semicolons, French headers and names, a semicolon in a field quoted.
        assertThat(lines[0]).isEqualTo("Poste;Statut;Client;ESN;Source;Facturation;Mode de travail;Date de début;Fin réelle;Durée (mois);" +
            "TJM (EUR);Forfait (EUR);TJM client (EUR);Marge (EUR);Jours par an;Chiffre d'affaires estimé (EUR);Saison;Motif de perte");
        assertThat(lines[1]).isEqualTo("\"Lead Java; Kafka\";Désisté;Acme;;Malt;Régie;Hybride;2025-03-01;;6;600;;;;220;66000;;");
        assertThat(lines[2]).isEqualTo("Total;;;;;;;;;;;;;;;66000;;");
    }

    @Test
    void buildYearlySummaryCsv_CoversForfaitNullFieldsMiddlemanSeasonLostReasonAndNullStartDateFilter() {
        Project forfait = new Project();
        forfait.setRole(null);
        forfait.setStatus(null);
        forfait.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        forfait.setFixedBudget(45000);
        forfait.setStartDate(LocalDate.of(2026, 2, 1));
        forfait.setEndedOn(LocalDate.of(2026, 8, 31));
        forfait.setClientDailyRate(850);
        Client esn = new Client();
        esn.setCompanyName("ESN Partner");
        forfait.setMiddleman(esn);
        dev.swirlit.indezy.model.Season season = new dev.swirlit.indezy.model.Season();
        season.setName("2026 H1");
        forfait.setSeason(season);
        forfait.setLostReason(dev.swirlit.indezy.model.enums.LostReason.RATE_TOO_LOW);

        Project sameDayNamed = new Project();
        sameDayNamed.setRole("Lead");
        sameDayNamed.setStatus(ProjectStatus.WON);
        sameDayNamed.setStartDate(LocalDate.of(2026, 2, 1));

        Project undated = new Project();
        undated.setRole(null);
        undated.setStatus(ProjectStatus.LOST);
        when(projectRepository.findWithDetailsByFreelanceId(1L)).thenReturn(List.of(forfait, sameDayNamed, undated));

        String enFiltered = projectExportService.buildYearlySummaryCsv(1L, 2026, DocumentLanguage.EN);
        assertThat(enFiltered).contains("Fixed-price", "45000", "ESN Partner", "2026-08-31", "2026 H1", "RATE_TOO_LOW");
        assertThat(enFiltered.split("\r\n")).hasSize(4);

        String frAll = projectExportService.buildYearlySummaryCsv(1L, null, DocumentLanguage.FR);
        assertThat(frAll).contains("Forfait", "45000", "Abandonné");
        assertThat(frAll.split("\r\n")).hasSize(5);
    }

    /** Schedule and pricing of a test mission, the inputs of its estimated revenue. */
    private record MissionTerms(LocalDate startDate, Integer durationInMonths, Integer dailyRate, Integer daysPerYear) {
    }

    private Project project(String role, ProjectStatus status, String clientName, String sourceName,
                            WorkMode workMode, MissionTerms terms) {
        Project project = new Project();
        project.setRole(role);
        project.setStatus(status);
        if (clientName != null) {
            Client client = new Client();
            client.setCompanyName(clientName);
            project.setClient(client);
        }
        if (sourceName != null) {
            Source source = new Source();
            source.setName(sourceName);
            project.setSource(source);
        }
        project.setWorkMode(workMode);
        project.setStartDate(terms.startDate());
        project.setDurationInMonths(terms.durationInMonths());
        project.setDailyRate(terms.dailyRate());
        project.setDaysPerYear(terms.daysPerYear());
        return project;
    }
}
