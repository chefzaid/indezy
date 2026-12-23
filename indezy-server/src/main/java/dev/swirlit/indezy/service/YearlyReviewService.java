package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.YearlyReviewDto;
import dev.swirlit.indezy.dto.YearlyReviewDto.Mission;
import dev.swirlit.indezy.dto.YearlyReviewDto.Totals;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.BaseEntity;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.pdf.YearlyReviewPdfRenderer;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Builds a workspace's yearly review, shown in the app and exported as a PDF. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class YearlyReviewService {

    /** Working days a year assumed for a mission that states none, as the projects list does. */
    static final int DEFAULT_DAYS_PER_YEAR = Project.DEFAULT_DAYS_PER_YEAR;
    static final int TOP_SKILLS = 5;
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final ProjectRepository projects;
    private final ActivityReportRepository reports;
    private final ClientRepository clients;
    private final ContactRepository contacts;
    private final ContactInteractionRepository interactions;
    private final FreelanceRepository freelances;
    private final YearlyReviewPdfRenderer pdfRenderer;
    private final Clock clock;
    private final Transactions transactions;

    public YearlyReviewDto review(Long freelanceId, int year) {
        return read(freelanceId, year);
    }

    private YearlyReviewDto read(Long freelanceId, int year) {
        List<Project> all = projects.findByFreelanceId(freelanceId);
        List<ActivityReport> workspaceReports = reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(freelanceId);
        List<Mission> missions = missions(all, workspaceReports, year);
        List<Project> opened = all.stream().filter(project -> inYear(project, year)).toList();
        List<Client> newClients = clients.findByFreelanceId(freelanceId).stream().filter(client -> inYear(client, year)).toList();
        String name = freelances.findById(freelanceId)
            .map(freelance -> String.join(" ", Objects.requireNonNullElse(freelance.getFirstName(), ""),
                Objects.requireNonNullElse(freelance.getLastName(), "")).strip())
            .orElse("");
        return new YearlyReviewDto(year, name, missions, totals(missions), totals(missions(all, workspaceReports, year - 1)),
            pipeline(opened),
            DashboardAnalytics.buildSkillTrends(opened).stream().limit(TOP_SKILLS)
                .map(trend -> new YearlyReviewDto.SkillCount(trend.getSkill(), trend.getCount())).toList(),
            new YearlyReviewDto.Network(
                (int) newClients.stream().filter(client -> !Boolean.FALSE.equals(client.getIsFinal())).count(),
                (int) newClients.stream().filter(client -> Boolean.FALSE.equals(client.getIsFinal())).count(),
                (int) contacts.findByFreelanceId(freelanceId).stream().filter(contact -> inYear(contact, year)).count(),
                (int) interactions.countByContactFreelanceIdAndOccurredOnBetween(freelanceId, LocalDate.of(year, 1, 1),
                    LocalDate.of(year, 12, 31))),
            freelances.findBilledDaysTarget(freelanceId).orElse(null));
    }

    /** The review as a PDF in {@code language}, named after its year: read in a short transaction, drawn after it with no connection held. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile renderPdf(Long freelanceId, int year, DocumentLanguage language) {
        YearlyReviewDto review = transactions.read(() -> read(freelanceId, year));
        byte[] content = pdfRenderer.render(review, language, LocalDate.now(clock.withZone(PARIS)));
        return new ActivityReportService.PdfFile((language == DocumentLanguage.EN ? "indezy-year-in-review-" : "indezy-bilan-") + year + ".pdf", content);
    }

    /**
     * The won missions worked in {@code year}, earliest first. Uses only VALIDATED activity reports; when a dated
     * mission has validated reports for only part of its active months in {@code year}, combines reported months with
     * estimated remaining months rather than collapsing the full year to a single month. Also includes WON missions
     * without a {@code startDate} when they have validated activity reports in {@code year}.
     */
    static List<Mission> missions(List<Project> projects, List<ActivityReport> reports, int year) {
        LocalDate first = LocalDate.of(year, 1, 1);
        LocalDate last = LocalDate.of(year, 12, 31);
        Map<Long, Map<Integer, Double>> validatedByProject = reports.stream()
            .filter(report -> report.getReportYear() == year && report.getProject() != null &&
                report.getStatus() == ActivityReportStatus.VALIDATED)
            .collect(Collectors.groupingBy(report -> report.getProject().getId(),
                Collectors.groupingBy(ActivityReport::getReportMonth, Collectors.summingDouble(ActivityReport::getWorkedDays))));
        return projects.stream()
            .filter(project -> project.getStatus() == ProjectStatus.WON)
            .filter(project -> coversYear(project, first, last) || validatedByProject.containsKey(project.getId()))
            .map(project -> toMission(project, validatedByProject.getOrDefault(project.getId(), Map.of()), year, first, last))
            .sorted(Comparator.comparing(Mission::start))
            .toList();
    }

    private static boolean coversYear(Project project, LocalDate first, LocalDate last) {
        return project.getStartDate() != null && !project.getStartDate().isAfter(last) &&
            (end(project) == null || !end(project).isBefore(first));
    }

    private static Mission toMission(Project project, Map<Integer, Double> reportedByMonth, int year, LocalDate first, LocalDate last) {
        LocalDate start = project.getStartDate();
        LocalDate end = end(project);
        double days;
        boolean fullyReported;
        if (start == null) {
            int firstMonth = reportedByMonth.keySet().stream().mapToInt(Integer::intValue).min().orElse(1);
            int lastMonth = reportedByMonth.keySet().stream().mapToInt(Integer::intValue).max().orElse(firstMonth);
            start = YearMonth.of(year, firstMonth).atDay(1);
            end = YearMonth.of(year, lastMonth).atEndOfMonth();
            days = reportedByMonth.values().stream().mapToDouble(Double::doubleValue).sum();
            fullyReported = true;
        } else if (reportedByMonth.isEmpty()) {
            days = estimatedDays(project, first, last);
            fullyReported = false;
        } else {
            LocalDate from = start.isAfter(first) ? start : first;
            LocalDate to = end == null || end.isAfter(last) ? last : end;
            int perYear = Objects.requireNonNullElse(project.getDaysPerYear(), DEFAULT_DAYS_PER_YEAR);
            double sum = 0;
            boolean allCovered = true;
            for (int month = from.getMonthValue(); month <= to.getMonthValue(); month++) {
                if (reportedByMonth.containsKey(month)) {
                    sum += reportedByMonth.get(month);
                } else {
                    allCovered = false;
                    YearMonth ym = YearMonth.of(year, month);
                    LocalDate segStart = from.isAfter(ym.atDay(1)) ? from : ym.atDay(1);
                    LocalDate segEnd = to.isBefore(ym.atEndOfMonth()) ? to : ym.atEndOfMonth();
                    sum += estimatedDaysForRange(segStart, segEnd, first.lengthOfYear(), perYear);
                }
            }
            days = Math.round(sum * 2) / 2.0;
            fullyReported = allCovered;
        }
        Long revenue = project.getDailyRate() == null ? null : Math.round(days * project.getDailyRate());
        return new Mission(project.getId(), project.getRole(),
            project.getClient() == null ? null : project.getClient().getCompanyName(), project.getDailyRate(),
            start, end, days, fullyReported, revenue);
    }

    /** The mission's last day: the day it was ended, else its start plus its duration, or none while it is open-ended. */
    static LocalDate end(Project project) {
        return project.lastDay();
    }

    /** Its working days within the year, from the calendar days it covers there and its days per year, by halves. */
    static double estimatedDays(Project project, LocalDate first, LocalDate last) {
        LocalDate from = project.getStartDate().isAfter(first) ? project.getStartDate() : first;
        LocalDate end = end(project);
        LocalDate to = end == null || end.isAfter(last) ? last : end;
        int perYear = Objects.requireNonNullElse(project.getDaysPerYear(), DEFAULT_DAYS_PER_YEAR);
        return estimatedDaysForRange(from, to, first.lengthOfYear(), perYear);
    }

    private static double estimatedDaysForRange(LocalDate from, LocalDate to, int yearLength, int perYear) {
        double covered = ChronoUnit.DAYS.between(from, to) + 1;
        return Math.round(covered / yearLength * perYear * 2) / 2.0;
    }

    static Totals totals(List<Mission> missions) {
        long revenue = missions.stream().map(Mission::revenue).filter(Objects::nonNull).mapToLong(Long::longValue).sum();
        double paidDays = missions.stream().filter(mission -> mission.revenue() != null).mapToDouble(Mission::days).sum();
        double days = missions.stream().mapToDouble(Mission::days).sum();
        return new Totals(revenue, days, paidDays > 0 ? (int) Math.round(revenue / paidDays) : null, missions.size());
    }

    static YearlyReviewDto.Pipeline pipeline(List<Project> opened) {
        int won = (int) opened.stream().filter(project -> project.getStatus() == ProjectStatus.WON).count();
        int lost = (int) opened.stream().filter(project -> project.getStatus() != null && project.getStatus().isRefused()).count();
        Map<LostReason, Integer> reasons = new EnumMap<>(LostReason.class);
        opened.stream().filter(project -> project.getStatus() != null && project.getStatus().isRefused() && project.getLostReason() != null)
            .forEach(project -> reasons.merge(project.getLostReason(), 1, Integer::sum));
        return new YearlyReviewDto.Pipeline(opened.size(), won, lost,
            won + lost == 0 ? null : Math.round(won * 100f / (won + lost)),
            reasons.entrySet().stream()
                .sorted(Map.Entry.<LostReason, Integer>comparingByValue().reversed())
                .map(entry -> new YearlyReviewDto.ReasonCount(entry.getKey(), entry.getValue())).toList());
    }

    private static boolean inYear(BaseEntity entity, int year) {
        return entity.getCreatedAt() != null && entity.getCreatedAt().getYear() == year;
    }
}
