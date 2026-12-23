package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static dev.swirlit.indezy.mail.SavedSearchEmailComposer.escape;

/**
 * Writes the email telling the freelancer a recruiter booked a call through the booking link, in the account's language:
 * when (Paris time, like the link's hours), who, and their message, with a link to the calendar. No tracking.
 */
@Component
public class BookingEmailComposer {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final String ACCENT = "#4F46E5";
    private static final String MUTED = "#6B7280";

    private final MailProperties properties;

    public BookingEmailComposer(MailProperties properties) {
        this.properties = properties;
    }

    public Email compose(Booking booking, String recipient, DocumentLanguage language) {
        return compose(booking, recipient, language, null);
    }

    public Email compose(Booking booking, String recipient, DocumentLanguage language, String location) {
        boolean english = language == DocumentLanguage.EN;
        Locale locale = language.locale();
        ZonedDateTime start = booking.getStartsAt().atZone(PARIS);
        String when = start.format(DateTimeFormatter.ofPattern(english ? "EEEE d MMMM, HH:mm" : "EEEE d MMMM, HH'h'mm", locale));
        long minutes = Duration.between(booking.getStartsAt(), booking.getEndsAt()).toMinutes();
        String subject = english ? "Call booked: " + booking.getName() + ", " + when : "Appel réservé : " + booking.getName() + ", " + when;
        String heading = english ? booking.getName() + " booked a call with you" : booking.getName() + " a réservé un appel avec vous";

        List<String[]> facts = new ArrayList<>();
        facts.add(new String[] {english ? "When" : "Quand", when + (english ? " (Paris time), " : " (heure de Paris), ") + minutes + " min"});
        if (location != null && !location.isBlank()) {
            facts.add(new String[] {english ? "Location" : "Lieu / lien", location.strip()});
        }
        if (booking.getCompany() != null) {
            facts.add(new String[] {english ? "Company" : "Société", booking.getCompany()});
        }
        facts.add(new String[] {"Email", booking.getEmail()});
        if (booking.getPhone() != null && !booking.getPhone().isBlank()) {
            facts.add(new String[] {english ? "Phone" : "Téléphone", booking.getPhone()});
        }
        if (booking.getMessage() != null) {
            facts.add(new String[] {"Message", booking.getMessage()});
        }

        StringBuilder html = new StringBuilder("<h1 style=\"font-size:20px;margin:0 0 16px\">").append(escape(heading)).append("</h1>")
            .append("<table style=\"border-collapse:collapse;margin:0 0 16px\">");
        StringBuilder text = new StringBuilder(heading).append("\n\n");
        for (String[] fact : facts) {
            html.append("<tr><td style=\"color:").append(MUTED).append(";padding:4px 16px 4px 0;vertical-align:top\">").append(escape(fact[0]))
                .append("</td><td style=\"padding:4px 0;white-space:pre-line\">").append(escape(fact[1])).append("</td></tr>");
            text.append(fact[0]).append(": ").append(fact[1]).append('\n');
        }
        html.append("</table>");
        String calendar = properties.appUrl() + "/calendar?month=" + start.getYear() + "-" + String.format("%02d", start.getMonthValue());
        String open = english ? "Open the calendar" : "Ouvrir le calendrier";
        html.append("<p style=\"margin:24px 0\"><a href=\"").append(escape(calendar)).append("\" style=\"color:").append(ACCENT).append("\">")
            .append(escape(open)).append("</a></p>");
        text.append('\n').append(open).append(": ").append(calendar).append("\n\n");
        String why = english ? "You receive this email because a call was booked through your booking link." :
            "Vous recevez cet e-mail car un appel a été réservé par votre lien de réservation.";
        String change = english ? "Manage my notifications" : "Gérer mes notifications";
        String settings = properties.appUrl() + "/profile?tab=notifications";
        html.append("<p style=\"color:").append(MUTED).append(";font-size:12px;border-top:1px solid #E5E7EB;padding-top:16px\">")
            .append(escape(why)).append("<br><a href=\"").append(escape(settings)).append("\" style=\"color:").append(MUTED).append("\">")
            .append(escape(change)).append("</a></p>");
        text.append("--\n").append(why).append('\n').append(change).append(": ").append(settings).append('\n');
        return new Email(recipient, subject, EmailHtml.document(SavedSearchEmailComposer.page(html), language), text.toString(), Map.of(),
            "booking-notice/" + booking.getId());
    }

    /** Confirmation email sent to the recruiter after booking, with a cancel link and attached .ics calendar invite. */
    public Email composeRecruiterConfirmation(Booking booking, String freelancerName, String freelancerEmail,
                                              String icsContent, DocumentLanguage language) {
        return composeRecruiterConfirmation(booking, freelancerName, freelancerEmail, booking.getCancelToken(), icsContent, language);
    }

    /** Confirmation email sent to the recruiter with an explicit unhashed cancel token and attached .ics calendar invite. */
    public Email composeRecruiterConfirmation(Booking booking, String freelancerName, String freelancerEmail,
                                              String rawCancelToken, String icsContent, DocumentLanguage language) {
        return composeRecruiterConfirmation(booking, freelancerName, freelancerEmail, rawCancelToken, icsContent, language, null);
    }

    /** Confirmation email sent to the recruiter with optional meeting URL/location and attached .ics calendar invite. */
    public Email composeRecruiterConfirmation(Booking booking, String freelancerName, String freelancerEmail,
                                              String rawCancelToken, String icsContent, DocumentLanguage language, String location) {
        boolean english = language == DocumentLanguage.EN;
        Locale locale = language.locale();
        ZonedDateTime start = booking.getStartsAt().atZone(PARIS);
        String when = start.format(DateTimeFormatter.ofPattern(english ? "EEEE d MMMM, HH:mm" : "EEEE d MMMM, HH'h'mm", locale));
        long minutes = Duration.between(booking.getStartsAt(), booking.getEndsAt()).toMinutes();
        String subject = english ? "Call confirmed with " + freelancerName + " — " + when :
            "Appel confirmé avec " + freelancerName + " — " + when;
        String heading = english ? "Your call with " + freelancerName + " is confirmed" :
            "Votre appel avec " + freelancerName + " est confirmé";
        String cancelUrl = properties.appUrl() + "/book/cancel/" + rawCancelToken;
        String cancelLabel = english ? "Cancel this call" : "Annuler cet appel";
        String cleanLocation = location == null || location.isBlank() ? null : location.strip();
        String locLabel = english ? "Location" : "Lieu / lien";

        StringBuilder html = new StringBuilder("<h1 style=\"font-size:20px;margin:0 0 16px\">").append(escape(heading)).append("</h1>")
            .append("<p style=\"margin:0 0 12px\">").append(escape(when))
            .append(english ? " (Paris time), " : " (heure de Paris), ").append(minutes).append(" min</p>");
        StringBuilder text = new StringBuilder(heading).append("\n\n")
            .append(when).append(english ? " (Paris time), " : " (heure de Paris), ").append(minutes).append(" min\n");
        if (cleanLocation != null) {
            boolean isUrl = cleanLocation.startsWith("https://") || cleanLocation.startsWith("http://");
            html.append("<p style=\"margin:0 0 16px\"><strong>").append(escape(locLabel)).append(":</strong> ");
            if (isUrl) {
                html.append("<a href=\"").append(escape(cleanLocation)).append("\" style=\"color:").append(ACCENT).append("\">")
                    .append(escape(cleanLocation)).append("</a>");
            } else {
                html.append(escape(cleanLocation));
            }
            html.append("</p>");
            text.append(locLabel).append(": ").append(cleanLocation).append('\n');
        }
        html.append("<p style=\"margin:16px 0\"><a href=\"").append(escape(cancelUrl)).append("\" style=\"color:").append(ACCENT).append("\">")
            .append(escape(cancelLabel)).append("</a></p>");
        text.append('\n').append(cancelLabel).append(": ").append(cancelUrl).append('\n');

        Email base = new Email(booking.getEmail(), subject, EmailHtml.document(SavedSearchEmailComposer.page(html), language),
            text.toString(), Map.of(), "booking-confirm/" + booking.getId(), freelancerName, freelancerEmail, List.of());
        if (icsContent != null && !icsContent.isBlank()) {
            return base.withAttachments(List.of(new Email.Attachment("call.ics", "text/calendar; charset=UTF-8",
                icsContent.getBytes(StandardCharsets.UTF_8))));
        }
        return base;
    }

    /** Cancellation notice sent to the other party when either the freelancer or the recruiter cancels a call. */
    public Email composeCancellation(Booking booking, String recipient, String otherPartyName,
                                     boolean cancelledByRecruiter, DocumentLanguage language) {
        boolean english = language == DocumentLanguage.EN;
        Locale locale = language.locale();
        ZonedDateTime start = booking.getStartsAt().atZone(PARIS);
        String when = start.format(DateTimeFormatter.ofPattern(english ? "EEEE d MMMM, HH:mm" : "EEEE d MMMM, HH'h'mm", locale));
        String subject = english ? "Call cancelled: " + otherPartyName + ", " + when :
            "Appel annulé : " + otherPartyName + ", " + when;
        String heading = cancelledByRecruiter ?
            (english ? otherPartyName + " cancelled the call" : otherPartyName + " a annulé l'appel") :
            (english ? "Your call with " + otherPartyName + " was cancelled" : "Votre appel avec " + otherPartyName + " a été annulé");
        String html = "<h1 style=\"font-size:20px;margin:0 0 16px\">" + escape(heading) + "</h1>" +
            "<p style=\"margin:0 0 16px\">" + escape(when) + (english ? " (Paris time)" : " (heure de Paris)") + "</p>";
        String text = heading + "\n\n" + when + (english ? " (Paris time)\n" : " (heure de Paris)\n");
        String key = "booking-cancel/" + booking.getId() + "/" + (cancelledByRecruiter ? "freelancer" : "recruiter");
        return new Email(recipient, subject, EmailHtml.document(SavedSearchEmailComposer.page(new StringBuilder(html)), language),
            text, Map.of(), key);
    }
}
