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
import java.util.Optional;

/**
 * Sends the emails of an activity report's validation once the change is saved and outside its transaction: the link to
 * the mission's validator when the report is sent, and the answer to the freelancer. An email that cannot go leaves the
 * report as it is: the link is then shown for the freelancer to pass on, and the answer reads in Indezy.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ActivityReportEmails {

    private final ResendMailer mailer;
    private final ActivityReportEmailComposer composer;
    private final ActivityReportService reports;
    private final UserRepository users;

    /** The link, saying to whom it went when it was emailed to the mission's validator. */
    public ActivityReportLinkDto sendLink(Long projectId, YearMonth month, ActivityReportLinkDto link) {
        if (!mailer.configured()) {
            return link;
        }
        Optional<ActivityReportService.LinkNotice> notice = reports.linkNotice(projectId, month);
        if (notice.isEmpty()) {
            return link;
        }
        ActivityReportService.LinkNotice found = notice.get();
        String key = "activity-report-link-" + link.getReport().getId() + "-" + link.getExpiresAt().toEpochMilli();
        if (deliver(composer.validationRequest(found, language(found.consultantEmail()), link.getToken(), link.getExpiresAt(), key),
            "the validation link of activity report " + link.getReport().getId())) {
            link.setEmailedTo(link.getReport().getValidatorContactName());
        }
        return link;
    }

    /** Tells the freelancer of the validator's answer. */
    public void sendDecision(String token) {
        if (!mailer.configured()) {
            return;
        }
        reports.decisionNotice(token).filter(notice -> notice.freelancerEmail() != null).ifPresent(notice -> deliver(composer.decision(notice,
            language(notice.freelancerEmail()), "activity-report-decision-" + Integer.toHexString(token.hashCode()) + "-" + notice.month()),
            "the answer on an activity report of " + notice.month()));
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
