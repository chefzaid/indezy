package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.util.CsvText;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Builds an accountant-friendly CSV summary of a freelance's projects, optionally limited to a
 * single year (by project start date). Kept separate from project CRUD so the reporting/export
 * concern stays cohesive, mirroring {@link DashboardStatsService}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectExportService {

    private final ProjectRepository projectRepository;

    private static final String[] ENGLISH_HEADERS = {
        "Role", "Status", "Client", "Source", "Work mode", "Start date",
        "Duration (months)", "Daily rate (EUR)", "Days per year", "Estimated revenue (EUR)"
    };
    private static final String[] FRENCH_HEADERS = {
        "Poste", "Statut", "Client", "Source", "Mode de travail", "Date de début",
        "Durée (mois)", "TJM (EUR)", "Jours par an", "Chiffre d'affaires estimé (EUR)"
    };
    /** The statuses and work modes as the app names them. */
    private static final Map<ProjectStatus, String[]> STATUSES = Map.of(ProjectStatus.CONTACT, new String[] {"Contact", "Contact"},
        ProjectStatus.INTERVIEW, new String[] {"Tests & Interviews", "Tests & Entretiens"}, ProjectStatus.OFFER, new String[] {"Offer", "Offre"},
        ProjectStatus.WON, new String[] {"Accepted", "Accepté"}, ProjectStatus.LOST, new String[] {"Abandoned", "Abandonné"},
        ProjectStatus.WITHDRAWN, new String[] {"Withdrawn", "Désisté"});
    private static final Map<WorkMode, String[]> WORK_MODES = Map.of(WorkMode.ONSITE, new String[] {"On-site", "Sur site"},
        WorkMode.REMOTE, new String[] {"Remote", "Télétravail"}, WorkMode.HYBRID, new String[] {"Hybrid", "Hybride"});
    private static final String LINE_SEPARATOR = "\r\n";

    /**
     * Builds a CSV summary of the freelance's projects. When {@code year} is non-null only projects
     * starting in that year are included. Rows are ordered by start date then role, and a final
     * Total row sums the estimated revenue. In French, its headers and names are French and its fields are separated by
     * semicolons, as a French spreadsheet opens them; in English, by commas.
     */
    @Transactional(readOnly = true)
    public String buildYearlySummaryCsv(Long freelanceId, Integer year, DocumentLanguage language) {
        boolean english = language == DocumentLanguage.EN;
        String separator = english ? "," : ";";
        log.debug("Building CSV summary for freelance {} and year {}", freelanceId, year);
        List<Project> projects = projectRepository.findByFreelanceId(freelanceId).stream()
            .filter(project -> year == null ||
                (project.getStartDate() != null && project.getStartDate().getYear() == year))
            .sorted(Comparator
                .comparing(Project::getStartDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(project -> project.getRole() == null ? "" : project.getRole()))
            .toList();

        StringBuilder csv = new StringBuilder();
        csv.append(CsvText.row(separator, english ? ENGLISH_HEADERS : FRENCH_HEADERS)).append(LINE_SEPARATOR);

        long totalRevenue = 0;
        for (Project project : projects) {
            Integer revenue = project.getTotalRevenue();
            if (revenue != null) {
                totalRevenue += revenue;
            }
            csv.append(projectRow(project, revenue, english, separator)).append(LINE_SEPARATOR);
        }

        csv.append(CsvText.row(separator, "Total", "", "", "", "", "", "", "", "", String.valueOf(totalRevenue)))
            .append(LINE_SEPARATOR);
        return csv.toString();
    }

    private String projectRow(Project project, Integer revenue, boolean english, String separator) {
        return CsvText.row(separator,
            CsvText.text(project.getRole()),
            project.getStatus() != null ? STATUSES.get(project.getStatus())[english ? 0 : 1] : "",
            project.getClient() != null ? CsvText.text(project.getClient().getCompanyName()) : "",
            project.getSource() != null ? CsvText.text(project.getSource().getName()) : "",
            project.getWorkMode() != null ? WORK_MODES.get(project.getWorkMode())[english ? 0 : 1] : "",
            project.getStartDate() != null ? project.getStartDate().toString() : "",
            asText(project.getDurationInMonths()),
            asText(project.getDailyRate()),
            asText(project.getDaysPerYear()),
            asText(revenue)
        );
    }

    private String asText(Integer value) {
        return value != null ? value.toString() : "";
    }
}
