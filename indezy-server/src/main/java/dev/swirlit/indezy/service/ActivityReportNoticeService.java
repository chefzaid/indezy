package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.pdf.ActivityReportDocument;
import dev.swirlit.indezy.pdf.ActivityReportPdfRenderer;
import dev.swirlit.indezy.pdf.ActivityReportTemplate;
import dev.swirlit.indezy.push.PushEvent;
import dev.swirlit.indezy.push.PushService;
import dev.swirlit.indezy.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds activity report (CRA) validation/decision notices, push notifications, and PDF render inputs so
 * {@link ActivityReportService} stays focused on CRA lifecycle and validation rules.
 */
@Service
public class ActivityReportNoticeService {

    private static final int MAX_FILE_NAME_ROLE = 40;

    /** Pre-fetched CRA document data prepared inside a short read transaction before PDF rendering. */
    record RenderInput(String fileName, ActivityReportDocument document, List<String> logBullets) {
    }

    /** Pre-fetched validator email shells paired with the CRA PDF render input. */
    record PreparedLinkNotice(List<ActivityReportService.LinkNotice> shells, RenderInput pdfData) {
    }

    PreparedLinkNotice prepareLinkNotices(Project project, java.util.function.Supplier<ActivityReport> reportSupplier, YearMonth month,
                                          MissionLogService missionLogService) {
        List<Contact> recipients = Stream.of(project.getActivityValidator(), project.getSecondaryActivityValidator())
            .filter(contact -> contact != null && contact.getEmail() != null && !contact.getEmail().isBlank())
            .toList();
        if (recipients.isEmpty()) {
            return null;
        }
        ActivityReport report = reportSupplier.get();
        RenderInput pdfData = prepareRender(report, false, missionLogService);
        DocumentLanguage templateLanguage = templateOf(project).language();
        String consultantName = fullName(project.getFreelance());
        String consultantEmail = project.getFreelance().getEmail();
        Client approver = approverOf(project);
        String companyName = approver != null ? approver.getCompanyName() : null;
        double workedDays = report.getWorkedDays();
        List<ActivityReportService.LinkNotice> shells = new ArrayList<>();
        Set<String> seenEmails = new HashSet<>();
        for (Contact contact : recipients) {
            String email = contact.getEmail().strip();
            if (seenEmails.add(email.toLowerCase(Locale.ROOT))) {
                shells.add(new ActivityReportService.LinkNotice(contact.getFirstName(), contact.getFullName(), email, consultantName,
                    consultantEmail, project.getRole(), companyName, month, workedDays, null, templateLanguage));
            }
        }
        return new PreparedLinkNotice(shells, pdfData);
    }

    List<ActivityReportService.LinkNotice> attachPdf(PreparedLinkNotice prepared, ActivityReportPdfRenderer pdfRenderer) {
        if (prepared == null) {
            return List.of();
        }
        ActivityReportService.PdfFile pdf = renderPrepared(prepared.pdfData(), pdfRenderer);
        return prepared.shells().stream()
            .map(s -> new ActivityReportService.LinkNotice(s.contactFirstName(), s.contactFullName(), s.contactEmail(), s.consultantName(),
                s.consultantEmail(), s.missionRole(), s.companyName(), s.month(), s.workedDays(), pdf, s.language()))
            .toList();
    }

    Optional<ActivityReportService.DecisionNotice> toDecisionNotice(ActivityReport report) {
        Project project = report.getProject();
        if (project == null || (report.getStatus() != ActivityReportStatus.VALIDATED && report.getStatus() != ActivityReportStatus.REJECTED)) {
            return Optional.empty();
        }
        String freelancerEmail = project.getFreelance().getEmail();
        List<String> otherValidators = otherValidatorEmails(project, report.getValidatorName(), freelancerEmail);
        Client approver = approverOf(project);
        return Optional.of(new ActivityReportService.DecisionNotice(project.getId(), freelancerEmail, fullName(project.getFreelance()),
            project.getRole(), approver != null ? approver.getCompanyName() : null, report.getPeriod(),
            report.getStatus() == ActivityReportStatus.VALIDATED, report.getValidatorName(), report.getDecisionComment(),
            templateOf(project).language(), otherValidators));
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
        Set<String> seen = new HashSet<>();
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

    void pushReportDecision(ActivityReport report, boolean approved, PushService push, UserRepository userRepo) {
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
            push.notify(PushEvent.ACTIVITY_REPORTS, List.of(user.getId()), texts,
                "/projects/" + report.getProject().getId());
        });
    }

    RenderInput prepareRender(ActivityReport report, boolean includeMissionLog, MissionLogService missionLogService) {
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

    ActivityReportService.PdfFile renderPrepared(RenderInput input, ActivityReportPdfRenderer pdfRenderer) {
        byte[] content = input.logBullets().isEmpty() ? pdfRenderer.render(input.document()) :
            pdfRenderer.render(input.document(), input.logBullets());
        return new ActivityReportService.PdfFile(input.fileName(), content);
    }

    /** Who validates the month: the ESN when the mission has one, else the client. */
    static Client approverOf(Project project) {
        return project.getMiddleman() != null ? project.getMiddleman() : project.getClient();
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
    static ActivityReportTemplate templateOf(Project project) {
        Client templateOwner = project.getMiddleman() != null ? project.getMiddleman() : project.getClient();
        return ActivityReportTemplate.of(templateOwner);
    }

    /** {@code CRA-2026-10-java-developer.pdf}: ASCII only, so every browser and mail client keeps it. */
    static String fileName(Project project, YearMonth month) {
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

    static String fullName(Freelance freelance) {
        return Stream.of(freelance.getFirstName(), freelance.getLastName())
            .filter(part -> part != null && !part.isBlank())
            .collect(Collectors.joining(" "));
    }
}
