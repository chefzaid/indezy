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
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.QuoteStatus;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.pdf.YearlyReviewPdfRenderer;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import dev.swirlit.indezy.repository.TrainingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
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
    private InvoiceRepository invoices;
    private ExpenseRepository expenses;
    private QuoteRepository quotes;
    private TrainingRepository trainings;
    private TestimonialRepository testimonials;

    @Autowired(required = false)
    void setExtendedRepositories(InvoiceRepository invoiceRepo, ExpenseRepository expenseRepo, QuoteRepository quoteRepo,
                                 TrainingRepository trainingRepo, TestimonialRepository testimonialRepo) {
        this.invoices = invoiceRepo;
        this.expenses = expenseRepo;
        this.quotes = quoteRepo;
        this.trainings = trainingRepo;
        this.testimonials = testimonialRepo;
    }

    public YearlyReviewDto review(Long freelanceId, int year) {
        return read(freelanceId, year);
    }

    private YearlyReviewDto read(Long freelanceId, int year) {
        List<Project> all = projects.findByFreelanceId(freelanceId);
        List<ActivityReport> workspaceReports = reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(freelanceId);
        Map<Long, BigDecimal> invoicedCurrent = invoicedHtByProject(freelanceId, year);
        Map<Long, BigDecimal> invoicedPrevious = invoicedHtByProject(freelanceId, year - 1);
        List<Mission> missions = missions(all, workspaceReports, year, invoicedCurrent);
        List<Project> opened = all.stream().filter(project -> inYear(project, year)).toList();
        List<Client> newClients = clients.findByFreelanceId(freelanceId).stream().filter(client -> inYear(client, year)).toList();
        String name = freelances.findById(freelanceId)
            .map(freelance -> String.join(" ", Objects.requireNonNullElse(freelance.getFirstName(), ""),
                Objects.requireNonNullElse(freelance.getLastName(), "")).strip())
            .orElse("");
        return new YearlyReviewDto(year, name, missions, totals(missions), totals(missions(all, workspaceReports, year - 1, invoicedPrevious)),
            pipeline(opened),
            DashboardAnalytics.buildSkillTrends(opened).stream().limit(TOP_SKILLS)
                .map(trend -> new YearlyReviewDto.SkillCount(trend.getSkill(), trend.getCount())).toList(),
            new YearlyReviewDto.Network(
                (int) newClients.stream().filter(client -> !Boolean.FALSE.equals(client.getIsFinal())).count(),
                (int) newClients.stream().filter(client -> Boolean.FALSE.equals(client.getIsFinal())).count(),
                (int) contacts.findByFreelanceId(freelanceId).stream().filter(contact -> inYear(contact, year)).count(),
                (int) interactions.countByContactFreelanceIdAndOccurredOnBetween(freelanceId, LocalDate.of(year, 1, 1),
                    LocalDate.of(year, 12, 31))),
            freelances.findBilledDaysTarget(freelanceId).orElse(null),
            buildFinancials(freelanceId, year, all));
    }

    private YearlyReviewDto.Financials buildFinancials(Long freelanceId, int year, List<Project> allProjects) {
        if (invoices == null && expenses == null && quotes == null && trainings == null && testimonials == null) {
            return null;
        }
        Map<Long, OfferPricingKind> pricingByProject = allProjects.stream()
            .filter(p -> p.getId() != null && p.getPricingKind() != null)
            .collect(Collectors.toMap(Project::getId, Project::getPricingKind, (a, b) -> a));
        BigDecimal invoicedHt = BigDecimal.ZERO;
        BigDecimal paidTtc = BigDecimal.ZERO;
        BigDecimal creditNotesHt = BigDecimal.ZERO;
        BigDecimal forfaitInvoicedHt = BigDecimal.ZERO;
        if (invoices != null) {
            var allInvoices = invoices.findByFreelanceIdOrderByCreatedAtDesc(freelanceId);
            Map<Long, BigDecimal> creditedTtcByOriginal = new java.util.HashMap<>();
            for (var inv : allInvoices) {
                if (inv.getStatus() != InvoiceStatus.DRAFT && inv.isCreditNote() && inv.getCreditedInvoiceId() != null) {
                    InvoiceTotals noteTotals = InvoiceTotals.inEuros(inv);
                    if (noteTotals == null) {
                        noteTotals = InvoiceTotals.of(inv.getLines());
                    }
                    creditedTtcByOriginal.merge(inv.getCreditedInvoiceId(), noteTotals.total(), BigDecimal::add);
                }
            }
            for (var invoice : allInvoices) {
                if (invoice.getStatus() == InvoiceStatus.DRAFT || invoice.getIssueDate() == null ||
                    invoice.getIssueDate().getYear() != year) {
                    continue;
                }
                InvoiceTotals totals = InvoiceTotals.inEuros(invoice);
                if (totals == null) {
                    totals = InvoiceTotals.of(invoice.getLines());
                }
                boolean forfaitProject = invoice.getProjectId() != null &&
                    pricingByProject.get(invoice.getProjectId()) == OfferPricingKind.FORFAIT;
                if (invoice.getKind() == InvoiceKind.CREDIT_NOTE) {
                    creditNotesHt = creditNotesHt.add(totals.excludingVat());
                    invoicedHt = invoicedHt.subtract(totals.excludingVat());
                    if (forfaitProject) {
                        forfaitInvoicedHt = forfaitInvoicedHt.subtract(totals.excludingVat());
                    }
                } else {
                    invoicedHt = invoicedHt.add(totals.excludingVat());
                    BigDecimal creditedTtc = invoice.getId() == null ? BigDecimal.ZERO :
                        creditedTtcByOriginal.getOrDefault(invoice.getId(), BigDecimal.ZERO);
                    BigDecimal netTtc = totals.total().subtract(creditedTtc).max(BigDecimal.ZERO);
                    if (invoice.getStatus() == InvoiceStatus.PAID) {
                        paidTtc = paidTtc.add(netTtc);
                    } else if (invoice.getStatus() == InvoiceStatus.ISSUED && invoice.getPaidAmount() != null &&
                        invoice.getPaidAmount().signum() > 0) {
                        BigDecimal paidEur = invoice.getCurrency() == dev.swirlit.indezy.model.enums.InvoiceCurrency.EUR ||
                            invoice.getExchangeRate() == null ? invoice.getPaidAmount() :
                            InvoiceTotals.euros(invoice.getPaidAmount(), invoice.getExchangeRate());
                        paidTtc = paidTtc.add(paidEur.min(netTtc));
                    }
                    if (forfaitProject) {
                        forfaitInvoicedHt = forfaitInvoicedHt.add(totals.excludingVat());
                    }
                }
            }
        }
        BigDecimal expensesHt = BigDecimal.ZERO;
        BigDecimal expensesTtc = BigDecimal.ZERO;
        if (expenses != null) {
            for (var expense : expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(freelanceId)) {
                if (expense.getSpentOn() != null && expense.getSpentOn().getYear() == year && expense.getAmount() != null) {
                    expensesTtc = expensesTtc.add(expense.getAmount());
                    BigDecimal vat = expense.getVat() == null ? BigDecimal.ZERO : expense.getVat();
                    expensesHt = expensesHt.add(expense.getAmount().subtract(vat).max(BigDecimal.ZERO));
                }
            }
        }
        int quotesSent = 0;
        int quotesAccepted = 0;
        int quotesDecided = 0;
        if (quotes != null) {
            for (var quote : quotes.findByFreelanceIdOrderByCreatedAtDesc(freelanceId)) {
                LocalDate date = quote.getIssueDate() != null ? quote.getIssueDate() :
                    (quote.getCreatedAt() == null ? null : quote.getCreatedAt().atZone(java.time.ZoneId.systemDefault())
                        .withZoneSameInstant(dev.swirlit.indezy.scraping.FrenchDates.PARIS).toLocalDate());
                if (date == null || date.getYear() != year || quote.getStatus() == QuoteStatus.DRAFT) {
                    continue;
                }
                quotesSent++;
                if (quote.getStatus() == QuoteStatus.ACCEPTED) {
                    quotesAccepted++;
                    quotesDecided++;
                } else if (quote.getStatus() == QuoteStatus.REFUSED) {
                    quotesDecided++;
                }
            }
        }
        Integer quoteConversionRate = quotesDecided == 0 ? null : Math.round(quotesAccepted * 100f / quotesDecided);
        int trainingsCount = 0;
        int trainingHours = 0;
        int certificationsEarned = 0;
        if (trainings != null) {
            for (var training : trainings.findByFreelanceIdOrderByStartsOnDescIdDesc(freelanceId)) {
                boolean startedInYear = training.getStartsOn() != null && training.getStartsOn().getYear() == year;
                if (startedInYear) {
                    trainingsCount++;
                    trainingHours += Objects.requireNonNullElse(training.getHours(), 0);
                }
                if (training.getCertifiedOn() != null && training.getCertifiedOn().getYear() == year &&
                    training.getCertification() != null && !training.getCertification().isBlank()) {
                    certificationsEarned++;
                }
            }
        }
        int testimonialsReceived = 0;
        int testimonialsApproved = 0;
        if (testimonials != null) {
            for (var testimonial : testimonials.findByFreelanceIdOrderByIdDesc(freelanceId)) {
                if (testimonial.getReceivedAt() != null &&
                    testimonial.getReceivedAt().atZone(PARIS).getYear() == year) {
                    testimonialsReceived++;
                    if (testimonial.getStatus() == TestimonialStatus.APPROVED) {
                        testimonialsApproved++;
                    }
                }
            }
        }
        return new YearlyReviewDto.Financials(
            invoicedHt, paidTtc, creditNotesHt, forfaitInvoicedHt, expensesHt, expensesTtc,
            invoicedHt.subtract(expensesHt),
            quotesSent, quotesAccepted, quoteConversionRate,
            trainingsCount, trainingHours, certificationsEarned,
            testimonialsReceived, testimonialsApproved);
    }

    /** The review as a PDF in {@code language}, named after its year: read in a short transaction, drawn after it with no connection held. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile renderPdf(Long freelanceId, int year, DocumentLanguage language) {
        YearlyReviewDto review = transactions.read(() -> read(freelanceId, year));
        byte[] content = pdfRenderer.render(review, language, LocalDate.now(clock.withZone(PARIS)));
        return new ActivityReportService.PdfFile((language == DocumentLanguage.EN ? "indezy-year-in-review-" : "indezy-bilan-") + year + ".pdf", content);
    }

    private Map<Long, BigDecimal> invoicedHtByProject(Long freelanceId, int year) {
        if (invoices == null) {
            return Map.of();
        }
        Map<Long, BigDecimal> byProject = new java.util.HashMap<>();
        for (var invoice : invoices.findByFreelanceIdOrderByCreatedAtDesc(freelanceId)) {
            if (invoice.getStatus() == InvoiceStatus.DRAFT || invoice.getIssueDate() == null ||
                invoice.getIssueDate().getYear() != year || invoice.getProjectId() == null) {
                continue;
            }
            InvoiceTotals totals = InvoiceTotals.inEuros(invoice);
            if (totals == null) {
                totals = InvoiceTotals.of(invoice.getLines());
            }
            BigDecimal delta = invoice.getKind() == InvoiceKind.CREDIT_NOTE ?
                totals.excludingVat().negate() : totals.excludingVat();
            byProject.merge(invoice.getProjectId(), delta, BigDecimal::add);
        }
        return byProject;
    }

    /**
     * The won missions worked in {@code year}, earliest first. Uses only VALIDATED activity reports; when a dated
     * mission has validated reports for only part of its active months in {@code year}, combines reported months with
     * estimated remaining months rather than collapsing the full year to a single month. Also includes WON missions
     * without a {@code startDate} when they have validated activity reports in {@code year}.
     */
    static List<Mission> missions(List<Project> projects, List<ActivityReport> reports, int year) {
        return missions(projects, reports, year, Map.of());
    }

    static List<Mission> missions(List<Project> projects, List<ActivityReport> reports, int year,
                                  Map<Long, BigDecimal> invoicedByProject) {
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
            .map(project -> toMission(project, validatedByProject.getOrDefault(project.getId(), Map.of()), year, first, last,
                invoicedByProject.get(project.getId())))
            .sorted(Comparator.comparing(Mission::start))
            .toList();
    }

    private static boolean coversYear(Project project, LocalDate first, LocalDate last) {
        return project.getStartDate() != null && !project.getStartDate().isAfter(last) &&
            (end(project) == null || !end(project).isBefore(first));
    }

    private static Mission toMission(Project project, Map<Integer, Double> reportedByMonth, int year, LocalDate first, LocalDate last,
                                     BigDecimal invoicedHt) {
        LocalDate start = project.getStartDate();
        LocalDate end = end(project);
        double days;
        boolean fullyReported;
        if (start == null || !coversYear(project, first, last)) {
            if (start == null) {
                int firstMonth = reportedByMonth.keySet().stream().mapToInt(Integer::intValue).min().orElse(1);
                int lastMonth = reportedByMonth.keySet().stream().mapToInt(Integer::intValue).max().orElse(firstMonth);
                start = YearMonth.of(year, firstMonth).atDay(1);
                end = YearMonth.of(year, lastMonth).atEndOfMonth();
            }
            double sum = reportedByMonth.values().stream().mapToDouble(Double::doubleValue).sum();
            days = Math.round(sum * 2) / 2.0;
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
            int startMonth = from.getMonthValue();
            int endMonth = to.getMonthValue();
            for (int month = startMonth; month <= endMonth; month++) {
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
            for (Map.Entry<Integer, Double> entry : reportedByMonth.entrySet()) {
                if (entry.getKey() < startMonth || entry.getKey() > endMonth) {
                    sum += entry.getValue();
                }
            }
            days = Math.round(sum * 2) / 2.0;
            fullyReported = allCovered;
        }
        Long revenue;
        if (project.getPricingKind() == OfferPricingKind.FORFAIT) {
            if (invoicedHt != null) {
                revenue = Math.max(0L, Math.round(invoicedHt.doubleValue()));
            } else {
                revenue = project.getFixedBudget() != null && project.getFixedBudget() > 0 ?
                    project.getFixedBudget().longValue() : null;
            }
        } else {
            revenue = project.getDailyRate() != null && project.getDailyRate() > 0 ?
                Math.round(days * project.getDailyRate()) : null;
        }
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
        return entity.getCreatedAt() != null && entity.getCreatedAt().atZone(java.time.ZoneId.systemDefault())
            .withZoneSameInstant(dev.swirlit.indezy.scraping.FrenchDates.PARIS).getYear() == year;
    }
}
