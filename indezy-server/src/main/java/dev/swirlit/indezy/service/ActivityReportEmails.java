package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ActivityReportLinkDto;
import dev.swirlit.indezy.mail.ActivityReportEmailComposer;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

/**
 * Sends the emails of an activity report's validation once the change is saved and outside its transaction: the link to
 * the mission's designated validator(s) when the report is sent, and the answer to the freelancer. An email that cannot
 * go leaves the report as it is: the link is then shown for the freelancer to pass on, and the answer reads in Indezy.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ActivityReportEmails {

    private final ResendMailer mailer;
    private final ActivityReportEmailComposer composer;
    private final ActivityReportService reports;
    private final UserRepository users;

    /** The link, saying to whom it went when it was emailed to the mission's designated validator(s). */
    public ActivityReportLinkDto sendLink(Long projectId, YearMonth month, ActivityReportLinkDto link) {
        if (!mailer.configured()) {
            return link;
        }
        List<ActivityReportService.LinkNotice> notices = reports.linkNotices(projectId, month);
        if (notices.isEmpty()) {
            return link;
        }
        String baseKey = "activity-report-link-" + link.getReport().getId() + "-" + link.getExpiresAt().toEpochMilli();
        List<String> recipientNames = List.of(
            link.getReport().getValidatorContactName() != null ? link.getReport().getValidatorContactName() : "",
            link.getReport().getSecondaryValidatorContactName() != null ? link.getReport().getSecondaryValidatorContactName() : ""
        );
        List<String> delivered = new ArrayList<>();
        DocumentLanguage fallbackLang = language(notices.getFirst().consultantEmail());
        for (int index = 0; index < notices.size(); index++) {
            ActivityReportService.LinkNotice notice = notices.get(index);
            DocumentLanguage lang = notice.language() != null ? notice.language() : fallbackLang;
            String key = index == 0 ? baseKey : baseKey + "-" + (index + 1);
            if (deliver(composer.validationRequest(notice, lang, link.getToken(), link.getExpiresAt(), key),
                "the validation link of activity report " + link.getReport().getId())) {
                String label = notice.contactFullName() != null && !notice.contactFullName().isBlank() ?
                    notice.contactFullName().strip() :
                    (index < recipientNames.size() && !recipientNames.get(index).isBlank() ?
                        recipientNames.get(index) :
                        (notice.contactFirstName() != null && !notice.contactFirstName().isBlank() ? notice.contactFirstName() : notice.contactEmail()));
                delivered.add(label);
            }
        }
        if (!delivered.isEmpty()) {
            link.setEmailedTo(String.join(", ", delivered));
        }
        return link;
    }

    /** Tells the freelancer (and any other designated validator) of the validator's answer. */
    public void sendDecision(String token) {
        if (!mailer.configured()) {
            return;
        }
        reports.decisionNotice(token).ifPresent(notice ->
            deliverDecision(notice, "activity-report-decision-" + Integer.toHexString(token.hashCode()) + "-" + notice.month()));
    }

    /** Tells the freelancer (and any other designated validator) of a decision submitted via the Client Mission Portal. */
    public void sendDecisionByReportId(Long reportId) {
        if (!mailer.configured() || reportId == null) {
            return;
        }
        reports.decisionNoticeById(reportId).ifPresent(notice ->
            deliverDecision(notice, "activity-report-portal-decision-" + reportId + "-" + notice.month()));
    }

    private void deliverDecision(ActivityReportService.DecisionNotice notice, String baseKey) {
        DocumentLanguage freelancerLang = language(notice.freelancerEmail());
        if (notice.freelancerEmail() != null) {
            deliver(composer.decision(notice, freelancerLang, baseKey),
                "the answer on an activity report of " + notice.month());
        }
        DocumentLanguage coValidatorLang = notice.language() != null ? notice.language() : freelancerLang;
        List<String> others = notice.otherValidatorEmails();
        for (int index = 0; index < others.size(); index++) {
            deliver(composer.coValidatorDecision(notice, others.get(index), coValidatorLang, baseKey + "-co-" + (index + 1)),
                "the co-validator notice on an activity report of " + notice.month());
        }
    }

    private boolean deliver(Email email, String what) {
        try {
            mailer.send(email);
            log.info("Emailed {}", what);
            return true;
        } catch (MailException e) {
            log.warn("Could not email {}: {}", what, e.getMessage());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** The freelancer's language, French unless they chose English. */
    private DocumentLanguage language(String freelancerEmail) {
        return freelancerEmail == null ? DocumentLanguage.FR : users.findByEmail(freelancerEmail)
            .filter(user -> "en".equalsIgnoreCase(user.getLanguagePreference())).map(user -> DocumentLanguage.EN).orElse(DocumentLanguage.FR);
    }
}
