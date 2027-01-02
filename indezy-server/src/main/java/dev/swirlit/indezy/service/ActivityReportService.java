package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ActivityDayDto;
import dev.swirlit.indezy.dto.ActivityReportDecisionRequest;
import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.ActivityReportLinkDto;
import dev.swirlit.indezy.dto.ActivityReportUpdateRequest;
import dev.swirlit.indezy.dto.PublicActivityReportDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.pdf.ActivityReportDocument;
import dev.swirlit.indezy.pdf.ActivityReportPdfRenderer;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.extern.slf4j.Slf4j;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Monthly activity reports (CRA) of accepted missions. The freelance records the month's days, then submits the report:
 * the client or ESN opens the validation link it receives and approves or rejects it. Only the SHA-256 of a link token
 * is stored, the link expires after {@link #LINK_VALIDITY}, and reopening a report revokes it.
 */
@Service
@Slf4j
@Transactional
public class ActivityReportService {

    static final Duration LINK_VALIDITY = Duration.ofDays(30);

    final ActivityReportRepository activityReportRepository;
    private final ProjectRepository projectRepository;
    private final ContactRepository contactRepository;
    private final ActivityReportPdfRenderer pdfRenderer;
    final Clock clock;
    final ActivityReportNoticeService notices = new ActivityReportNoticeService();
    WebhookPublisher webhooks = WebhookPublisher.NONE;
    private InvoiceRepository invoiceRepository;
    dev.swirlit.indezy.repository.UserRepository users;

    @Autowired(required = false)
    void setInvoiceRepository(InvoiceRepository invoiceRepository) {
        this.invoiceRepository = invoiceRepository;
    }

    @Autowired(required = false)
    void setUsers(dev.swirlit.indezy.repository.UserRepository userRepository) {
        this.users = userRepository;
    }

    /** A rendered report: the file name to offer and the PDF bytes. */
    public record PdfFile(String fileName, byte[] content) {
        public PdfFile {
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof PdfFile other && java.util.Objects.equals(fileName, other.fileName) &&
                java.util.Arrays.equals(content, other.content);
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Objects.hash(fileName) + java.util.Arrays.hashCode(content);
        }

        @Override
        public String toString() {
            return "PdfFile[fileName=" + fileName + ", bytes=" + content.length + "]";
        }
    }

    public ActivityReportService(ActivityReportRepository activityReportRepository, ProjectRepository projectRepository,
                                 ContactRepository contactRepository, ActivityReportPdfRenderer pdfRenderer) {
        this(activityReportRepository, projectRepository, contactRepository, pdfRenderer, Clock.systemUTC());
    }

    @Autowired
    ActivityReportService(ActivityReportRepository activityReportRepository, ProjectRepository projectRepository,
                          ContactRepository contactRepository, ActivityReportPdfRenderer pdfRenderer, Clock clock) {
        this.activityReportRepository = activityReportRepository;
        this.projectRepository = projectRepository;
        this.contactRepository = contactRepository;
        this.pdfRenderer = pdfRenderer;
        this.clock = clock;
    }

    /** Tells the workspace's webhooks of the changes; none until Spring sets it (unit tests build the service by hand). */
    @Autowired
    void setWebhooks(WebhookPublisher webhooks) {
        this.webhooks = webhooks;
    }

    /** A project's saved reports, latest month first. */
    @Transactional(readOnly = true)
    public List<ActivityReportDto> getReports(Long projectId) {
        Project project = findProject(projectId);
        List<ActivityReport> found = activityReportRepository.findByProjectIdOrderByReportYearDescReportMonthDesc(projectId);
        Map<Long, dev.swirlit.indezy.model.Invoice> invoices = invoicesByReport(found);
        return found.stream().map(report -> toDto(project, report, true,
            report.getId() == null ? null : invoices.get(report.getId()))).toList();
    }

    /** The month's report, or an empty draft with the month's calendar when nothing was saved yet. */
    @Transactional(readOnly = true)
    public ActivityReportDto getReport(Long projectId, YearMonth month) {
        Project project = findProject(projectId);
        return findReport(projectId, month)
            .map(report -> toDto(project, report, true))
            .orElseGet(() -> calendar(project, month, true));
    }

    /**
     * Replaces the month's days and comment, creating the report on first save; only accepted missions get one. The
     * month's first report saved twice at the same moment (a double click) is tried once more, on the one created first.
     */
    @RetriedOnRace
    public ActivityReportDto saveReport(Long projectId, YearMonth month, ActivityReportUpdateRequest request) {
        Project project = findProject(projectId);
        ActivityReport report = findReport(projectId, month).orElseGet(() -> newReport(project, month));
        if (!report.getStatus().isEditable()) {
            throw new InvalidStateException(ErrorMessages.ACTIVITY_REPORT_LOCKED);
        }
        if (report.getId() != null) {
            InvoiceRepository invRepo = this.invoiceRepository;
            if (invRepo != null && invRepo.existsByActivityReportIdAndStatusNot(report.getId(), InvoiceStatus.CREDITED)) {
                throw new InvalidStateException("An invoiced activity report cannot be modified until its invoice is deleted or credited");
            }
            OptimisticLocks.check(ActivityReport.class, report.getId(), request.getVersion(), report.getVersion());
        }
        report.setDays(toDays(month, request.getDays()));
        report.setComment(trimToNull(request.getComment()));
        ActivityReport saved = activityReportRepository.saveAndFlush(report);
        log.info("Saved activity report {} of project {} ({} days)", saved.getId(), projectId, saved.getDays().size());
        return toDto(project, saved, true);
    }

    /** Locks the report and issues its validation link, replacing an earlier decision. */
    public ActivityReportLinkDto submit(Long projectId, YearMonth month) {
        return submit(projectId, month, null, null);
    }

    /**
     * Locks the report and issues its validation link, replacing an earlier decision; a contact given becomes the
     * mission's validator first, emailed the link (by {@link ActivityReportEmails}, once this transaction is over).
     */
    public ActivityReportLinkDto submit(Long projectId, YearMonth month, Long validatorContactId) {
        return submit(projectId, month, validatorContactId, null);
    }

    /** Locks the report and issues its validation link, optionally setting one or two designated validator contacts. */
    public ActivityReportLinkDto submit(Long projectId, YearMonth month, Long validatorContactId, Long secondaryValidatorContactId) {
        return submit(projectId, month, validatorContactId, secondaryValidatorContactId, null);
    }

    /** Locks the report and issues its validation link, with optional validator update and optimistic-lock version check. */
    public ActivityReportLinkDto submit(Long projectId, YearMonth month, Long validatorContactId, Long secondaryValidatorContactId, Long version) {
        Project project = findProject(projectId);
        if (validatorContactId != null) {
            applyValidators(project, validatorContactId, secondaryValidatorContactId);
        } else if (secondaryValidatorContactId != null && project.getActivityValidator() != null) {
            applyValidators(project, project.getActivityValidator().getId(), secondaryValidatorContactId);
        }
        ActivityReport report = requireReport(projectId, month);
        OptimisticLocks.check(ActivityReport.class, report.getId(), version, report.getVersion());
        if (!report.getStatus().isEditable()) {
            throw new InvalidStateException(ErrorMessages.ACTIVITY_REPORT_LOCKED);
        }
        report.clearValidation();
        report.setStatus(ActivityReportStatus.SUBMITTED);
        report.setSubmittedAt(clock.instant());
        ActivityReportLinkDto link = issueLink(project, report);
        activityReportRepository.saveAndFlush(report);
        webhooks.publish(workspaceOf(project), WebhookEvent.ACTIVITY_REPORT_SUBMITTED, WebhookPayloads.report(report));
        return link;
    }

    /** Chooses, changes or forgets ({@code contactId} null) who validates the mission's reports; the month as it now reads. */
    public ActivityReportDto setValidator(Long projectId, YearMonth month, Long contactId) {
        return setValidator(projectId, month, contactId, null);
    }

    /** Chooses, changes or forgets one or two contacts designated to validate the mission's reports. */
    public ActivityReportDto setValidator(Long projectId, YearMonth month, Long contactId, Long secondaryContactId) {
        return setValidator(projectId, month, contactId, secondaryContactId, null);
    }

    /** Chooses, changes or forgets mission activity report validators, enforcing an optional optimistic-lock version. */
    public ActivityReportDto setValidator(Long projectId, YearMonth month, Long contactId, Long secondaryContactId, Long version) {
        Project project = findProject(projectId);
        OptimisticLocks.check(Project.class, projectId, version, project.getVersion());
        applyValidators(project, contactId, secondaryContactId);
        projectRepository.saveAndFlush(project);
        log.info("Set the activity report validator(s) of project {}", projectId);
        return findReport(projectId, month).map(report -> toDto(project, report, true)).orElseGet(() -> calendar(project, month, true));
    }

    private void applyValidators(Project project, Long primaryId, Long secondaryId) {
        ActivityReportValidationHelper.applyValidators(contactRepository, project, primaryId, secondaryId);
    }

    /** What the email asking the validator to answer says, and to whom; empty for a mission without a validator to email. */
    public record LinkNotice(String contactFirstName, String contactFullName, String contactEmail, String consultantName, String consultantEmail,
                             String missionRole, String companyName, YearMonth month, double workedDays, PdfFile pdf, DocumentLanguage language) {

        @Override
        public String toString() {
            return "LinkNotice[month=" + month + ", workedDays=" + workedDays + ", language=" + language + "]";
        }
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public Optional<LinkNotice> linkNotice(Long projectId, YearMonth month) {
        return linkNotices(projectId, month).stream().findFirst();
    }

    /** Validation link email notices for the mission's 0, 1 or 2 designated validators; renders PDF outside the DB transaction. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public List<LinkNotice> linkNotices(Long projectId, YearMonth month) {
        ActivityReportNoticeService.PreparedLinkNotice prepared = tx.read(() -> {
            Project project = findProject(projectId);
            return notices.prepareLinkNotices(project, () -> requireReport(projectId, month), month, missionLogService);
        });
        return notices.attachPdf(prepared, pdfRenderer);
    }

    /** What the freelancer (and any other designated validator) is told of the validator's answer; empty when the link leads nowhere. */
    public record DecisionNotice(Long projectId, String freelancerEmail, String consultantName, String missionRole, String companyName,
                                 YearMonth month, boolean approved, String validatorName, String comment, DocumentLanguage language,
                                 List<String> otherValidatorEmails) {
        public DecisionNotice {
            otherValidatorEmails = otherValidatorEmails == null ? List.of() : List.copyOf(otherValidatorEmails);
        }

        public DecisionNotice(String freelancerEmail, String missionRole, String companyName, YearMonth month, boolean approved,
                              String validatorName, String comment) {
            this(null, freelancerEmail, null, missionRole, companyName, month, approved, validatorName, comment, null, List.of());
        }

        @Override
        public String toString() {
            return "DecisionNotice[projectId=" + projectId + ", month=" + month + ", approved=" + approved + "]";
        }
    }

    @Transactional(readOnly = true)
    public Optional<DecisionNotice> decisionNotice(String token) {
        return notices.toDecisionNotice(findByToken(token));
    }

    @Transactional(readOnly = true)
    public Optional<DecisionNotice> decisionNoticeById(Long reportId) {
        return activityReportRepository.findById(reportId).flatMap(notices::toDecisionNotice);
    }

    /** Replaces the validation link of a submitted report, for instance when the first one was lost. */
    public ActivityReportLinkDto renewLink(Long projectId, YearMonth month) {
        return renewLink(projectId, month, null);
    }

    /** Replaces the validation link of a submitted report with optional optimistic-lock version check. */
    public ActivityReportLinkDto renewLink(Long projectId, YearMonth month, Long version) {
        Project project = findProject(projectId);
        ActivityReport report = requireReport(projectId, month);
        OptimisticLocks.check(ActivityReport.class, report.getId(), version, report.getVersion());
        if (report.getStatus() != ActivityReportStatus.SUBMITTED) {
            throw new InvalidStateException(ErrorMessages.ACTIVITY_REPORT_NOT_SUBMITTED);
        }
        return issueLink(project, report);
    }

    /** Back to draft: the link stops working and any approval or rejection is forgotten; refused once invoiced. */
    public ActivityReportDto reopen(Long projectId, YearMonth month) {
        return reopen(projectId, month, null);
    }

    /** Back to draft with optional optimistic-lock version check. */
    public ActivityReportDto reopen(Long projectId, YearMonth month, Long version) {
        Project project = findProject(projectId);
        ActivityReport report = requireReport(projectId, month);
        OptimisticLocks.check(ActivityReport.class, report.getId(), version, report.getVersion());
        if (invoiceRepository != null && invoiceRepository.existsByActivityReportIdAndStatusNot(report.getId(), InvoiceStatus.CREDITED)) {
            throw new InvalidStateException("An invoiced activity report cannot be reopened until its invoice is deleted or credited");
        }
        report.clearValidation();
        report.setSubmittedAt(null);
        report.setStatus(ActivityReportStatus.DRAFT);
        ActivityReport saved = activityReportRepository.saveAndFlush(report);
        log.info("Reopened activity report {} of project {}", saved.getId(), projectId);
        return toDto(project, saved, true);
    }

    private Transactions tx = Transactions.inline();

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        if (transactions != null) {
            this.tx = transactions;
        }
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public PdfFile renderPdf(Long projectId, YearMonth month) {
        return renderPdf(projectId, month, false);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public PdfFile renderPdf(Long projectId, YearMonth month, boolean includeMissionLog) {
        ActivityReportNoticeService.RenderInput input = tx.read(() -> {
            findProject(projectId);
            return notices.prepareRender(requireReport(projectId, month), includeMissionLog, missionLogService);
        });
        return notices.renderPrepared(input, pdfRenderer);
    }

    /** The report behind a validation link, as the validator sees it. */
    @Transactional(readOnly = true)
    public PublicActivityReportDto getPublicReport(String token) {
        return toPublicDto(findByToken(token));
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public PdfFile renderPublicPdf(String token) {
        ActivityReportNoticeService.RenderInput input = tx.read(() -> notices.prepareRender(findByToken(token), false, missionLogService));
        return notices.renderPrepared(input, pdfRenderer);
    }

    /** Records the validator's approval or rejection; a submitted report can be decided once. */
    public PublicActivityReportDto decide(String token, ActivityReportDecisionRequest request) {
        return ActivityReportValidationHelper.decide(this, token, request);
    }

    dev.swirlit.indezy.push.PushService pushService;

    @Autowired(required = false)
    void setPushService(dev.swirlit.indezy.push.PushService push) {
        this.pushService = push;
    }

    /** Every report of a workspace, for the account data export. */
    @Transactional(readOnly = true)
    public List<ActivityReportDto> findByFreelanceId(Long freelanceId) {
        List<ActivityReport> found = activityReportRepository.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(freelanceId);
        Map<Long, dev.swirlit.indezy.model.Invoice> invoices = invoicesByReport(found);
        return found.stream().map(report -> toDto(report.getProject(), report, true,
            report.getId() == null ? null : invoices.get(report.getId()))).toList();
    }

    private Map<Long, dev.swirlit.indezy.model.Invoice> invoicesByReport(List<ActivityReport> reports) {
        return ActivityReportValidationHelper.invoicesByReport(invoiceRepository, reports);
    }

    private ActivityReportLinkDto issueLink(Project project, ActivityReport report) {
        return ActivityReportValidationHelper.issueLink(activityReportRepository, clock, project, report, (p, saved) -> toDto(p, saved, true));
    }

    private ActivityReport findByToken(String token) {
        return ActivityReportValidationHelper.findByToken(activityReportRepository, users, clock, token);
    }

    private ActivityReport newReport(Project project, YearMonth month) {
        if (project.getStatus() != ProjectStatus.WON) {
            throw new InvalidStateException(ErrorMessages.ACTIVITY_REPORT_MISSION_REQUIRED);
        }
        ActivityReport report = new ActivityReport();
        report.setProject(project);
        report.setReportYear(month.getYear());
        report.setReportMonth(month.getMonthValue());
        return report;
    }

    private Project findProject(Long projectId) {
        return projectRepository.findById(projectId)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, projectId)));
    }

    private Optional<ActivityReport> findReport(Long projectId, YearMonth month) {
        return activityReportRepository.findByProjectIdAndReportYearAndReportMonth(projectId, month.getYear(), month.getMonthValue());
    }

    private ActivityReport requireReport(Long projectId, YearMonth month) {
        return findReport(projectId, month).orElseThrow(() ->
            new ResourceNotFoundException(String.format(ErrorMessages.ACTIVITY_REPORT_NOT_FOUND, projectId, month)));
    }

    private static List<ActivityDay> toDays(YearMonth month, List<ActivityDayDto> requested) {
        return ActivityReportCalendarMapper.toDays(month, requested);
    }

    private ActivityReportDto calendar(Project project, YearMonth month, boolean forFreelance) {
        return ActivityReportCalendarMapper.calendar(project, month, forFreelance);
    }

    private ActivityReportDto toDto(Project project, ActivityReport report, boolean forFreelance) {
        dev.swirlit.indezy.model.Invoice linked = null;
        if (forFreelance && report.getId() != null && this.invoiceRepository != null) {
            linked = this.invoiceRepository.findFirstByActivityReportIdAndStatusNot(report.getId(), InvoiceStatus.CREDITED).orElse(null);
        }
        return toDto(project, report, forFreelance, linked);
    }

    private ActivityReportDto toDto(Project project, ActivityReport report, boolean forFreelance,
                                    dev.swirlit.indezy.model.Invoice linkedInvoice) {
        return ActivityReportCalendarMapper.toDto(project, report, forFreelance, linkedInvoice);
    }

    private PublicActivityReportDto toPublicDto(ActivityReport report) {
        return ActivityReportCalendarMapper.toPublicDto(report);
    }

    private MissionLogService missionLogService;

    @Autowired(required = false)
    void setMissionLogService(MissionLogService service) {
        this.missionLogService = service;
    }

    /** The freelancer's company as the invoices print it, from the same company settings, and their email and phone. */
    static ActivityReportDocument.Company company(Freelance freelance, DocumentLanguage language) {
        return ActivityReportNoticeService.company(freelance, language);
    }

    private static String trimToNull(String text) {
        return ActivityReportValidationHelper.trimToNull(text);
    }

    private static Long workspaceOf(Project project) {
        return project.getFreelance() == null ? null : project.getFreelance().getId();
    }
}
