package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ActivityDayDto;
import dev.swirlit.indezy.dto.ActivityReportDecisionRequest;
import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.ActivityReportLinkDto;
import dev.swirlit.indezy.dto.ActivityReportUpdateRequest;
import dev.swirlit.indezy.dto.PublicActivityReportDto;
import dev.swirlit.indezy.dto.PublicHolidayDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ActivityDayPeriod;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.pdf.ActivityReportDocument;
import dev.swirlit.indezy.pdf.ActivityReportPdfRenderer;
import dev.swirlit.indezy.pdf.ActivityReportTemplate;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.util.FrenchPublicHolidays;
import dev.swirlit.indezy.util.Tokens;
import lombok.extern.slf4j.Slf4j;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
    private static final int MAX_TOKEN_LENGTH = 128;
    private static final int MAX_FILE_NAME_ROLE = 40;

    private final ActivityReportRepository activityReportRepository;
    private final ProjectRepository projectRepository;
    private final ContactRepository contactRepository;
    private final ActivityReportPdfRenderer pdfRenderer;
    private final Clock clock;
    private WebhookPublisher webhooks = WebhookPublisher.NONE;
    private InvoiceRepository invoiceRepository;
    private dev.swirlit.indezy.repository.UserRepository users;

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

    @Autowired
    public ActivityReportService(ActivityReportRepository activityReportRepository, ProjectRepository projectRepository,
                                 ContactRepository contactRepository, ActivityReportPdfRenderer pdfRenderer) {
        this(activityReportRepository, projectRepository, contactRepository, pdfRenderer, Clock.systemUTC());
    }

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
        Project project = findProject(projectId);
        if (validatorContactId != null) {
            applyValidators(project, validatorContactId, secondaryValidatorContactId);
        } else if (secondaryValidatorContactId != null && project.getActivityValidator() != null) {
            applyValidators(project, project.getActivityValidator().getId(), secondaryValidatorContactId);
        }
        ActivityReport report = requireReport(projectId, month);
        if (!report.getStatus().isEditable()) {
            throw new InvalidStateException(ErrorMessages.ACTIVITY_REPORT_LOCKED);
        }
        report.clearValidation();
        report.setStatus(ActivityReportStatus.SUBMITTED);
        report.setSubmittedAt(clock.instant());
        ActivityReportLinkDto link = issueLink(project, report);
        webhooks.publish(workspaceOf(project), WebhookEvent.ACTIVITY_REPORT_SUBMITTED, WebhookPayloads.report(report));
        return link;
    }

    /** Chooses, changes or forgets ({@code contactId} null) who validates the mission's reports; the month as it now reads. */
    public ActivityReportDto setValidator(Long projectId, YearMonth month, Long contactId) {
        return setValidator(projectId, month, contactId, null);
    }

    /** Chooses, changes or forgets one or two contacts designated to validate the mission's reports. */
    public ActivityReportDto setValidator(Long projectId, YearMonth month, Long contactId, Long secondaryContactId) {
        Project project = findProject(projectId);
        applyValidators(project, contactId, secondaryContactId);
        log.info("Set the activity report validator(s) of project {}", projectId);
        return findReport(projectId, month).map(report -> toDto(project, report, true)).orElseGet(() -> calendar(project, month, true));
    }

    private void applyValidators(Project project, Long primaryId, Long secondaryId) {
        if (primaryId == null) {
            project.setActivityValidator(null);
            project.setSecondaryActivityValidator(null);
            return;
        }
        Contact primary = validatorContact(project, primaryId);
        Contact secondary = secondaryId != null && !Objects.equals(secondaryId, primaryId) ?
            validatorContact(project, secondaryId) : null;
        project.setActivityValidator(primary);
        project.setSecondaryActivityValidator(secondary);
    }

    /** What the email asking the validator to answer says, and to whom; empty for a mission without a validator to email. */
    public record LinkNotice(String contactFirstName, String contactFullName, String contactEmail, String consultantName, String consultantEmail,
                             String missionRole, String companyName, YearMonth month, double workedDays, PdfFile pdf, DocumentLanguage language) {
    }

    private record PreparedLinkNotice(List<LinkNotice> shells, RenderInput pdfData) {
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public Optional<LinkNotice> linkNotice(Long projectId, YearMonth month) {
        return linkNotices(projectId, month).stream().findFirst();
    }

    /** Validation link email notices for the mission's 0, 1 or 2 designated validators; renders PDF outside the DB transaction. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public List<LinkNotice> linkNotices(Long projectId, YearMonth month) {
        PreparedLinkNotice prepared = tx.read(() -> {
            Project project = findProject(projectId);
            List<Contact> recipients = Stream.of(project.getActivityValidator(), project.getSecondaryActivityValidator())
                .filter(contact -> contact != null && contact.getEmail() != null && !contact.getEmail().isBlank())
                .toList();
            if (recipients.isEmpty()) {
                return null;
            }
            ActivityReport report = requireReport(projectId, month);
            RenderInput pdfData = prepareRender(report, false);
            DocumentLanguage templateLanguage = templateOf(project).language();
            String consultantName = fullName(project.getFreelance());
            String consultantEmail = project.getFreelance().getEmail();
            Client approver = approverOf(project);
            String companyName = approver != null ? approver.getCompanyName() : null;
            double workedDays = report.getWorkedDays();
            List<LinkNotice> shells = new ArrayList<>();
            java.util.Set<String> seenEmails = new java.util.HashSet<>();
            for (Contact contact : recipients) {
                String email = contact.getEmail().strip();
                if (seenEmails.add(email.toLowerCase(Locale.ROOT))) {
                    shells.add(new LinkNotice(contact.getFirstName(), contact.getFullName(), email, consultantName, consultantEmail,
                        project.getRole(), companyName, month, workedDays, null, templateLanguage));
                }
            }
            return new PreparedLinkNotice(shells, pdfData);
        });
        if (prepared == null) {
            return List.of();
        }
        PdfFile pdf = renderPrepared(prepared.pdfData());
        return prepared.shells().stream()
            .map(s -> new LinkNotice(s.contactFirstName(), s.contactFullName(), s.contactEmail(), s.consultantName(),
                s.consultantEmail(), s.missionRole(), s.companyName(), s.month(), s.workedDays(), pdf, s.language()))
            .toList();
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
    }

    @Transactional(readOnly = true)
    public Optional<DecisionNotice> decisionNotice(String token) {
        return toDecisionNotice(findByToken(token));
    }

    @Transactional(readOnly = true)
    public Optional<DecisionNotice> decisionNoticeById(Long reportId) {
        return activityReportRepository.findById(reportId).flatMap(ActivityReportService::toDecisionNotice);
    }

    private static Optional<DecisionNotice> toDecisionNotice(ActivityReport report) {
        Project project = report.getProject();
        if (project == null || (report.getStatus() != ActivityReportStatus.VALIDATED && report.getStatus() != ActivityReportStatus.REJECTED)) {
            return Optional.empty();
        }
        String freelancerEmail = project.getFreelance().getEmail();
        List<String> otherValidators = otherValidatorEmails(project, report.getValidatorName(), freelancerEmail);
        Client approver = approverOf(project);
        return Optional.of(new DecisionNotice(project.getId(), freelancerEmail, fullName(project.getFreelance()), project.getRole(),
            approver != null ? approver.getCompanyName() : null, report.getPeriod(), report.getStatus() == ActivityReportStatus.VALIDATED,
            report.getValidatorName(), report.getDecisionComment(), templateOf(project).language(), otherValidators));
    }

    /** Emails of designated validators other than the one who submitted the decision (when two validators are configured). */
    private static List<String> otherValidatorEmails(Project project, String decidedBy, String freelancerEmail) {
        List<Contact> designated = Stream.of(project.getActivityValidator(), project.getSecondaryActivityValidator())
            .filter(contact -> contact != null && contact.getEmail() != null && !contact.getEmail().isBlank())
            .toList();
        if (designated.size() < 2) {
            return List.of();
        }
        String actor = decidedBy == null ? "" : decidedBy.strip().toLowerCase(Locale.ROOT);
        String exclude = freelancerEmail == null ? "" : freelancerEmail.strip().toLowerCase(Locale.ROOT);
        List<String> recipients = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Contact contact : designated) {
            String full = contact.getFullName() == null ? "" : contact.getFullName().strip().toLowerCase(Locale.ROOT);
            String first = contact.getFirstName() == null ? "" : contact.getFirstName().strip().toLowerCase(Locale.ROOT);
            if (!actor.isEmpty() && (actor.equals(full) || actor.equals(first))) {
                continue;
            }
            String email = contact.getEmail().strip();
            String lower = email.toLowerCase(Locale.ROOT);
            if (!lower.equals(exclude) && seen.add(lower)) {
                recipients.add(email);
            }
        }
        return recipients;
    }

    /** Who validates the month: the ESN when the mission has one, else the client. */
    private static Client approverOf(Project project) {
        return project.getMiddleman() != null ? project.getMiddleman() : project.getClient();
    }

    /** One of the workspace's own contacts, with an email address to send the link to. */
    private Contact validatorContact(Project project, Long contactId) {
        Contact contact = contactRepository.findById(contactId)
            .filter(found -> found.getFreelance() != null && Objects.equals(found.getFreelance().getId(), project.getFreelance().getId()))
            .orElseThrow(() -> new FieldRejectedException("validatorContactId", ErrorMessages.ACTIVITY_REPORT_VALIDATOR_UNKNOWN));
        if (contact.getEmail() == null || contact.getEmail().isBlank()) {
            throw new FieldRejectedException("validatorContactId", ErrorMessages.ACTIVITY_REPORT_VALIDATOR_WITHOUT_EMAIL);
        }
        return contact;
    }

    /** Replaces the validation link of a submitted report, for instance when the first one was lost. */
    public ActivityReportLinkDto renewLink(Long projectId, YearMonth month) {
        Project project = findProject(projectId);
        ActivityReport report = requireReport(projectId, month);
        if (report.getStatus() != ActivityReportStatus.SUBMITTED) {
            throw new InvalidStateException(ErrorMessages.ACTIVITY_REPORT_NOT_SUBMITTED);
        }
        return issueLink(project, report);
    }

    /** Back to draft: the link stops working and any approval or rejection is forgotten; refused once invoiced. */
    public ActivityReportDto reopen(Long projectId, YearMonth month) {
        Project project = findProject(projectId);
        ActivityReport report = requireReport(projectId, month);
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
        RenderInput input = tx.read(() -> {
            findProject(projectId);
            return prepareRender(requireReport(projectId, month), includeMissionLog);
        });
        return renderPrepared(input);
    }

    /** The report behind a validation link, as the validator sees it. */
    @Transactional(readOnly = true)
    public PublicActivityReportDto getPublicReport(String token) {
        return toPublicDto(findByToken(token));
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public PdfFile renderPublicPdf(String token) {
        RenderInput input = tx.read(() -> prepareRender(findByToken(token), false));
        return renderPrepared(input);
    }

    /** Records the validator's approval or rejection; a submitted report can be decided once. */
    public PublicActivityReportDto decide(String token, ActivityReportDecisionRequest request) {
        ActivityReport report = findByToken(token);
        if (report.getStatus() != ActivityReportStatus.SUBMITTED) {
            throw new InvalidStateException(ErrorMessages.ACTIVITY_REPORT_NOT_SUBMITTED);
        }
        boolean approved = Boolean.TRUE.equals(request.getApproved());
        String comment = trimToNull(request.getComment());
        if (!approved && comment == null) {
            throw new IllegalArgumentException(ErrorMessages.ACTIVITY_REPORT_REJECTION_REASON_REQUIRED);
        }
        report.setStatus(approved ? ActivityReportStatus.VALIDATED : ActivityReportStatus.REJECTED);
        report.setValidatorName(request.getValidatorName() == null ? "" : request.getValidatorName().trim());
        report.setDecidedAt(clock.instant());
        report.setDecisionComment(comment);
        ActivityReport saved = activityReportRepository.save(report);
        webhooks.publish(workspaceOf(saved.getProject()), approved ? WebhookEvent.ACTIVITY_REPORT_APPROVED : WebhookEvent.ACTIVITY_REPORT_REJECTED,
            WebhookPayloads.report(saved));
        pushReportDecision(saved, approved);
        log.info("Activity report {} {} through its validation link", saved.getId(), saved.getStatus());
        return toPublicDto(saved);
    }

    private dev.swirlit.indezy.push.PushService pushService;

    @Autowired(required = false)
    void setPushService(dev.swirlit.indezy.push.PushService push) {
        this.pushService = push;
    }

    private void pushReportDecision(ActivityReport report, boolean approved) {
        var push = this.pushService;
        var userRepo = this.users;
        if (push == null || userRepo == null) {
            return;
        }
        String email = report.getProject().getFreelance().getEmail();
        if (email == null) {
            return;
        }
        userRepo.findByEmail(email).ifPresent(user -> {
            String month = report.getReportYear() + "-" + String.format("%02d", report.getReportMonth());
            Map<DocumentLanguage, String[]> texts = approved ?
                Map.of(
                    DocumentLanguage.FR, new String[]{"CRA validé", "Le CRA " + month + " a été validé par " + report.getValidatorName() + "."},
                    DocumentLanguage.EN, new String[]{"Activity report approved", "Report " + month + " was approved by " + report.getValidatorName() + "."}) :
                Map.of(
                    DocumentLanguage.FR, new String[]{"CRA refusé", "Le CRA " + month + " a été refusé par " + report.getValidatorName() + "."},
                    DocumentLanguage.EN, new String[]{"Activity report rejected", "Report " + month + " was rejected by " + report.getValidatorName() + "."});
            push.notify(dev.swirlit.indezy.push.PushEvent.ACTIVITY_REPORTS, List.of(user.getId()), texts,
                "/projects/" + report.getProject().getId());
        });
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
        InvoiceRepository invRepo = this.invoiceRepository;
        if (invRepo == null || reports.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = reports.stream().map(ActivityReport::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, dev.swirlit.indezy.model.Invoice> map = new java.util.HashMap<>();
        for (dev.swirlit.indezy.model.Invoice inv : invRepo.findByActivityReportIdInAndStatusNot(ids, InvoiceStatus.CREDITED)) {
            if (inv.getActivityReportId() != null) {
                map.putIfAbsent(inv.getActivityReportId(), inv);
            }
        }
        return map;
    }

    private ActivityReportLinkDto issueLink(Project project, ActivityReport report) {
        String token = Tokens.random();
        Instant expiresAt = clock.instant().plus(LINK_VALIDITY);
        report.setValidationTokenHash(Tokens.sha256Hex(token));
        report.setValidationExpiresAt(expiresAt);
        ActivityReport saved = activityReportRepository.saveAndFlush(report);
        log.info("Issued a validation link for activity report {} of project {}", saved.getId(), project.getId());
        return new ActivityReportLinkDto(token, expiresAt, toDto(project, saved, true));
    }

    private ActivityReport findByToken(String token) {
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH) {
            throw new ResourceNotFoundException(ErrorMessages.ACTIVITY_REPORT_LINK_INVALID);
        }
        return activityReportRepository.findByValidationTokenHash(Tokens.sha256Hex(token.trim()))
            .filter(report -> report.getValidationExpiresAt() != null && report.getValidationExpiresAt().isAfter(clock.instant()))
            .filter(this::ownerActive)
            .orElseThrow(() -> new ResourceNotFoundException(ErrorMessages.ACTIVITY_REPORT_LINK_INVALID));
    }

    private boolean ownerActive(ActivityReport report) {
        dev.swirlit.indezy.repository.UserRepository userRepo = this.users;
        if (userRepo == null) {
            return true;
        }
        if (report.getProject() == null || report.getProject().getFreelance() == null) {
            return false;
        }
        return userRepo.findByEmail(report.getProject().getFreelance().getEmail())
            .map(dev.swirlit.indezy.model.User::isActive)
            .orElse(false);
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

    /**
     * The requested entries, each date holding a full day or one or two halves of their own kinds; a half without its
     * half takes the first one free (the morning, then the afternoon), as two halves of a date say both.
     */
    private static List<ActivityDay> toDays(YearMonth month, List<ActivityDayDto> requested) {
        if (requested == null || requested.isEmpty()) {
            return List.of();
        }
        Map<LocalDate, List<ActivityDayDto>> byDate = new TreeMap<>();
        for (ActivityDayDto day : requested) {
            if (!YearMonth.from(day.getDate()).equals(month)) {
                throw new IllegalArgumentException(ErrorMessages.ACTIVITY_REPORT_DAY_OUTSIDE_MONTH);
            }
            byDate.computeIfAbsent(day.getDate(), date -> new ArrayList<>()).add(day);
        }
        List<ActivityDay> days = new ArrayList<>();
        byDate.forEach((date, entries) -> days.addAll(dayEntries(date, entries)));
        return days;
    }

    private static List<ActivityDay> dayEntries(LocalDate date, List<ActivityDayDto> entries) {
        if (entries.size() == 1 && !entries.getFirst().countsAsHalfDay()) {
            return List.of(new ActivityDay(date, entries.getFirst().getType(), false));
        }
        if (entries.size() > 2 || entries.stream().anyMatch(entry -> !entry.countsAsHalfDay())) {
            throw new IllegalArgumentException(ErrorMessages.ACTIVITY_REPORT_DUPLICATE_DAY);
        }
        EnumSet<ActivityDayPeriod> free = EnumSet.allOf(ActivityDayPeriod.class);
        entries.stream().map(ActivityDayDto::getPeriod).filter(Objects::nonNull).forEach(period -> {
            if (!free.remove(period)) {
                throw new IllegalArgumentException(ErrorMessages.ACTIVITY_REPORT_DUPLICATE_DAY);
            }
        });
        List<ActivityDay> halves = new ArrayList<>();
        for (ActivityDayDto entry : entries) {
            ActivityDayPeriod period = entry.getPeriod();
            if (period == null) {
                period = free.iterator().next();
                free.remove(period);
            }
            halves.add(new ActivityDay(date, entry.getType(), true, period));
        }
        halves.sort(ActivityDay.IN_ORDER);
        return halves;
    }

    /** The month's calendar for the mission: holidays, business days, mission dates and rate, without recorded days. */
    private ActivityReportDto calendar(Project project, YearMonth month, boolean forFreelance) {
        ActivityReportDto dto = new ActivityReportDto();
        dto.setYear(month.getYear());
        dto.setMonth(month.getMonthValue());
        dto.setStatus(ActivityReportStatus.DRAFT);
        dto.setDays(List.of());
        dto.setPublicHolidays(FrenchPublicHolidays.in(month).entrySet().stream()
            .map(entry -> new PublicHolidayDto(entry.getKey(), entry.getValue()))
            .toList());
        dto.setBusinessDays(FrenchPublicHolidays.businessDays(month));
        dto.setMissionStart(project.getStartDate());
        dto.setMissionEnd(project.lastDay());
        if (forFreelance) {
            dto.setProjectId(project.getId());
            Contact validator = project.getActivityValidator();
            dto.setValidatorContactId(validator != null ? validator.getId() : null);
            dto.setValidatorContactName(validator != null ? validator.getFullName() : null);
            Contact secondaryValidator = project.getSecondaryActivityValidator();
            dto.setSecondaryValidatorContactId(secondaryValidator != null ? secondaryValidator.getId() : null);
            dto.setSecondaryValidatorContactName(secondaryValidator != null ? secondaryValidator.getFullName() : null);
            dto.setDailyRate(project.getDailyRate());
            dto.setAmount(project.getDailyRate() != null ? 0.0 : null);
        }
        return dto;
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
        ActivityReportDto dto = calendar(project, report.getPeriod(), forFreelance);
        dto.setStatus(report.getStatus());
        dto.setComment(report.getComment());
        dto.setDays(report.getDays().stream().sorted(ActivityDay.IN_ORDER)
            .map(day -> new ActivityDayDto(day.getDate(), day.getType(), day.isHalfDay(), day.getHalf()))
            .toList());
        dto.setWorkedDays(report.getWorkedDays());
        dto.setOnsiteDays(report.getDaysOf(ActivityDayType.ONSITE));
        dto.setRemoteDays(report.getDaysOf(ActivityDayType.REMOTE));
        dto.setAbsenceDays(report.getDaysOf(ActivityDayType.ABSENCE));
        dto.setSubmittedAt(report.getSubmittedAt());
        dto.setValidatorName(report.getValidatorName());
        dto.setDecidedAt(report.getDecidedAt());
        dto.setDecisionComment(report.getDecisionComment());
        if (forFreelance) {
            dto.setId(report.getId());
            dto.setAmount(project.getDailyRate() != null ? report.getWorkedDays() * project.getDailyRate() : null);
            dto.setLinkExpiresAt(report.getValidationExpiresAt());
            if (linkedInvoice != null) {
                dto.setInvoiceId(linkedInvoice.getId());
                dto.setInvoiceNumber(linkedInvoice.getNumber());
            }
            dto.setUpdatedAt(report.getUpdatedAt());
            dto.setVersion(report.getVersion());
        }
        return dto;
    }

    private PublicActivityReportDto toPublicDto(ActivityReport report) {
        Project project = report.getProject();
        PublicActivityReportDto dto = new PublicActivityReportDto();
        dto.setConsultantName(fullName(project.getFreelance()));
        dto.setClientName(project.getClient() != null ? project.getClient().getCompanyName() : null);
        dto.setMiddlemanName(project.getMiddleman() != null ? project.getMiddleman().getCompanyName() : null);
        dto.setMissionRole(project.getRole());
        dto.setShowsLocation(templateOf(project).showsLocation());
        dto.setValidatorNames(Stream.of(project.getActivityValidator(), project.getSecondaryActivityValidator())
            .filter(Objects::nonNull)
            .map(Contact::getFullName)
            .filter(name -> name != null && !name.isBlank())
            .distinct()
            .toList());
        dto.setReport(toDto(project, report, false));
        return dto;
    }

    private MissionLogService missionLogService;

    @Autowired(required = false)
    void setMissionLogService(MissionLogService service) {
        this.missionLogService = service;
    }

    private record RenderInput(String fileName, ActivityReportDocument document, List<String> logBullets) {
    }

    private RenderInput prepareRender(ActivityReport report, boolean includeMissionLog) {
        Project project = report.getProject();
        List<String> logBullets = includeMissionLog && missionLogService != null ?
            missionLogService.monthlyCraBullets(project.getId(), report.getPeriod()) : List.of();
        ActivityReportDocument document = new ActivityReportDocument(templateOf(project), fullName(project.getFreelance()),
            project.getClient() != null ? project.getClient().getCompanyName() : null,
            project.getMiddleman() != null ? project.getMiddleman().getCompanyName() : null,
            project.getRole(), report.getPeriod(), report.getDays(), report.getComment(), report.getStatus(),
            report.getValidatorName(), report.getDecidedAt(), report.getDecisionComment(),
            company(project.getFreelance(), templateOf(project).language()));
        return new RenderInput(fileName(project, report.getPeriod()), document, logBullets);
    }

    private PdfFile renderPrepared(RenderInput input) {
        byte[] content = input.logBullets().isEmpty() ? pdfRenderer.render(input.document()) :
            pdfRenderer.render(input.document(), input.logBullets());
        return new PdfFile(input.fileName(), content);
    }

    /** The freelancer's company as the invoices print it, from the same company settings, and their email and phone. */
    static ActivityReportDocument.Company company(Freelance freelance, DocumentLanguage language) {
        String contact = Stream.of(freelance.getEmail(), freelance.getPhone())
            .filter(part -> part != null && !part.isBlank())
            .map(String::strip)
            .collect(Collectors.joining(" · "));
        return ActivityReportDocument.Company.of(InvoiceService.seller(BillingIdentityService.toDto(freelance)),
            contact.isEmpty() ? null : contact, language);
    }

    /** The template of the mission's ESN when it has one, otherwise of its final client. */
    private static ActivityReportTemplate templateOf(Project project) {
        Client templateOwner = project.getMiddleman() != null ? project.getMiddleman() : project.getClient();
        return ActivityReportTemplate.of(templateOwner);
    }

    /** {@code CRA-2026-10-java-developer.pdf}: ASCII only, so every browser and mail client keeps it. */
    private static String fileName(Project project, YearMonth month) {
        String role = Normalizer.normalize(project.getRole() == null ? "" : project.getRole(), Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "")
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("(?:^-)|(?:-$)", "");
        if (role.length() > MAX_FILE_NAME_ROLE) {
            int lastWord = role.lastIndexOf('-', MAX_FILE_NAME_ROLE);
            role = role.substring(0, lastWord > 0 ? lastWord : MAX_FILE_NAME_ROLE);
        }
        return "CRA-" + month + (role.isEmpty() ? "" : "-" + role) + ".pdf";
    }

    private static String fullName(Freelance freelance) {
        return Stream.of(freelance.getFirstName(), freelance.getLastName())
            .filter(part -> part != null && !part.isBlank())
            .collect(Collectors.joining(" "));
    }

    private static String trimToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static Long workspaceOf(Project project) {
        return project.getFreelance() == null ? null : project.getFreelance().getId();
    }
}
