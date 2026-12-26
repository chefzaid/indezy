package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.service.ActivityReportService.DecisionNotice;
import dev.swirlit.indezy.service.ActivityReportService.LinkNotice;
import org.springframework.stereotype.Component;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static dev.swirlit.indezy.mail.SavedSearchEmailComposer.escape;

/**
 * Writes the emails of an activity report's validation (see docs/features.md#activity-reports), in the freelancer's
 * language: to the mission's validator, the month to validate with its PDF and two links, **Validate** and **Request
 * corrections**, both opening the report's page, where the answer is given (a link followed by a mail scanner decides
 * nothing); to the freelancer, the answer, the corrections asked included.
 */
@Component
public class ActivityReportEmailComposer {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final MailProperties properties;

    public ActivityReportEmailComposer(MailProperties properties) {
        this.properties = properties;
    }

    /** To the validator, from the freelancer (answers go to them), with the report's PDF. */
    public Email validationRequest(LinkNotice notice, DocumentLanguage language, String token, Instant expiresAt, String key) {
        boolean english = language == DocumentLanguage.EN;
        String month = month(notice.month(), english);
        String until = expiresAt.atZone(PARIS).toLocalDate()
            .format(DateTimeFormatter.ofPattern(english ? "MMMM d, yyyy" : "d MMMM yyyy", english ? Locale.ENGLISH : Locale.FRENCH));
        String days = days(notice.workedDays(), english);
        String hello = greeting(notice.contactFirstName(), english);
        String what = english ? notice.consultantName() + " sends you their activity report for " + month + " (" + notice.missionRole() +
            ", " + notice.companyName() + "): " + days + " worked. The PDF is attached." :
            notice.consultantName() + " vous transmet son compte rendu d'activité de " + month + " (" + notice.missionRole() + ", " +
            notice.companyName() + ") : " + days + " travaillés. Le PDF est joint.";
        String how = english ? "Each link opens the report, its days and its PDF, where you answer with your name; asking for corrections," +
            " you say which. The links are yours alone and open until " + until + "." :
            "Chaque lien ouvre le compte rendu, ses jours et son PDF, où vous répondez en signant de votre nom ; pour demander des" +
            " corrections, vous précisez lesquelles. Les liens vous sont personnels et s'ouvrent jusqu'au " + until + ".";
        String approve = english ? "Validate" : "Valider";
        String corrections = english ? "Request corrections" : "Demander des corrections";
        String approveLink = link("approve", token);
        String correctionsLink = link("corrections", token);
        String subject = english ? "Activity report for " + month + " to validate: " + notice.consultantName() :
            "CRA de " + month + " à valider : " + notice.consultantName();
        String html = "<p>" + escape(hello) + "</p><p>" + escape(what) + "</p><p><a href=\"" + escape(approveLink) + "\">" +
            escape(approve) + "</a> · <a href=\"" + escape(correctionsLink) + "\">" + escape(corrections) + "</a></p><p>" + escape(how) +
            "</p>";
        String text = hello + "\n\n" + what + "\n\n" + approve + " : " + approveLink + "\n" + corrections + " : " + correctionsLink + "\n\n" +
            how + "\n";
        String file = notice.pdf() != null && notice.pdf().fileName() != null && !notice.pdf().fileName().isBlank() ?
            notice.pdf().fileName() : "CRA-" + notice.month() + ".pdf";
        List<Email.Attachment> attachments = notice.pdf() == null ? List.of() :
            List.of(new Email.Attachment(file, "application/pdf", notice.pdf().content()));
        return new Email(notice.contactEmail(), subject, EmailHtml.document(html, language), text, Map.of(), key, notice.consultantName(),
            notice.consultantEmail(), attachments);
    }

    /** To the freelancer: the month validated, or the corrections asked and the report reopened for them. */
    public Email decision(DecisionNotice notice, DocumentLanguage language, String key) {
        boolean english = language == DocumentLanguage.EN;
        String month = month(notice.month(), english);
        String who = notice.validatorName();
        String mission = notice.missionRole() + ", " + notice.companyName();
        String subject;
        String what;
        String next;
        if (notice.approved()) {
            subject = english ? who + " validated your activity report for " + month : who + " a validé votre CRA de " + month;
            what = english ? who + " validated your activity report for " + month + " (" + mission + ")." :
                who + " a validé votre compte rendu d'activité de " + month + " (" + mission + ").";
            next = english ? "You can invoice it from Indezy." : "Vous pouvez le facturer depuis Indezy.";
        } else {
            subject = english ? who + " asks for corrections to your activity report for " + month :
                who + " demande des corrections sur votre CRA de " + month;
            what = english ? who + " asks for corrections to your activity report for " + month + " (" + mission + "): " + notice.comment() :
                who + " demande des corrections sur votre compte rendu d'activité de " + month + " (" + mission + ") : " + notice.comment();
            next = english ? "The report is open again: correct it, then send it once more." :
                "Le compte rendu est rouvert : corrigez-le, puis renvoyez-le.";
        }
        String action = english ? "Open the mission" : "Ouvrir la mission";
        String link = notice.projectId() != null ? properties.appUrl() + "/projects/" + notice.projectId() :
            properties.appUrl() + "/activity-reports";
        String html = "<p>" + escape(what) + "</p><p>" + escape(next) + "</p><p><a href=\"" + escape(link) + "\">" + escape(action) + "</a></p>";
        String text = what + "\n\n" + next + "\n\n" + action + " : " + link + "\n";
        return new Email(notice.freelancerEmail(), subject, EmailHtml.document(html, language), text, Map.of(), key);
    }

    /** To a co-validator when another designated validator already approved or requested corrections on the report. */
    public Email coValidatorDecision(DecisionNotice notice, String toEmail, DocumentLanguage language, String key) {
        boolean english = language == DocumentLanguage.EN;
        String month = month(notice.month(), english);
        String who = notice.validatorName();
        String consultant = notice.consultantName() != null && !notice.consultantName().isBlank() ?
            notice.consultantName() : notice.missionRole();
        String mission = notice.missionRole() + ", " + notice.companyName();
        String subject;
        String what;
        if (notice.approved()) {
            subject = english ? "Activity report for " + month + " already validated (" + consultant + ")" :
                "CRA de " + month + " déjà validé (" + consultant + ")";
            what = english ? who + " already validated " + consultant + "'s activity report for " + month + " (" + mission + ")." :
                who + " a déjà validé le compte rendu d'activité de " + consultant + " pour " + month + " (" + mission + ").";
        } else {
            subject = english ? "Corrections requested on " + month + " activity report (" + consultant + ")" :
                "Corrections demandées sur le CRA de " + month + " (" + consultant + ")";
            what = english ? who + " requested corrections on " + consultant + "'s activity report for " + month + " (" + mission + "): " +
                notice.comment() :
                who + " a demandé des corrections sur le compte rendu d'activité de " + consultant + " pour " + month + " (" + mission + ") : " +
                notice.comment();
        }
        String note = english ? "No further action is required on your side." : "Aucune action supplémentaire n'est requise de votre part.";
        String html = "<p>" + escape(what) + "</p><p>" + escape(note) + "</p>";
        String text = what + "\n\n" + note + "\n";
        return new Email(toEmail, subject, EmailHtml.document(html, language), text, Map.of(), key);
    }

    private String link(String decision, String token) {
        return properties.appUrl() + "/activity-report?decision=" + decision + "#" + token;
    }

    private static String month(YearMonth month, boolean english) {
        return month.format(DateTimeFormatter.ofPattern("MMMM yyyy", english ? Locale.ENGLISH : Locale.FRENCH));
    }

    private static String days(double worked, boolean english) {
        DecimalFormat format = new DecimalFormat("0.#", DecimalFormatSymbols.getInstance(english ? Locale.ENGLISH : Locale.FRENCH));
        String number = format.format(worked);
        String unit = english ? " day" : " jour";
        return number + unit + (worked > 1 ? "s" : "");
    }

    /** Hello with the contact's first name, or without one when they have none. */
    private static String greeting(String firstName, boolean english) {
        String hello = english ? "Hello" : "Bonjour";
        return firstName == null || firstName.isBlank() ? hello + "," : hello + " " + firstName.strip() + ",";
    }
}
