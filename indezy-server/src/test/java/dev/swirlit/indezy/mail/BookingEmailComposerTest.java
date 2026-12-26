package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class BookingEmailComposerTest {

    private final BookingEmailComposer composer = new BookingEmailComposer(
        new MailProperties("re_test", "Indezy <noreply@swirlit.dev>", "https://indezy.example/", "https://api.resend.com"));

    private static Booking booking(String company, String message) {
        Booking booking = new Booking();
        booking.setId(12L);
        booking.setStartsAt(Instant.parse("2026-11-03T08:00:00Z"));
        booking.setEndsAt(Instant.parse("2026-11-03T08:45:00Z"));
        booking.setName("Jean <Dupont>");
        booking.setEmail("jean@esn.example");
        booking.setCompany(company);
        booking.setMessage(message);
        return booking;
    }

    @Test
    void tellsTheCallInFrenchInParisTime() {
        Email email = composer.compose(booking(null, null), "alice@example.com", DocumentLanguage.FR);

        assertThat(email.to()).isEqualTo("alice@example.com");
        assertThat(email.subject()).isEqualTo("Appel réservé : Jean <Dupont>, mardi 3 novembre, 09h00");
        assertThat(email.text()).contains("Jean <Dupont> a réservé un appel avec vous", "Quand: mardi 3 novembre, 09h00 (heure de Paris), 45 min",
            "Email: jean@esn.example", "https://indezy.example/calendar?month=2026-11", "Gérer mes notifications: https://indezy.example/profile")
            .doesNotContain("Société", "Message");
        assertThat(email.html()).contains("Jean &lt;Dupont&gt;").doesNotContain("<Dupont>");
        assertThat(email.headers()).isEmpty();
        assertThat(email.idempotencyKey()).isEqualTo("booking-notice/12");
    }

    @Test
    void givesTheCompanyAndMessageInEnglish() {
        Email email = composer.compose(booking("ESN & Co", "Java <mission>"), "alice@example.com", DocumentLanguage.EN);

        assertThat(email.subject()).isEqualTo("Call booked: Jean <Dupont>, Tuesday 3 November, 09:00");
        assertThat(email.text()).contains("When: Tuesday 3 November, 09:00 (Paris time), 45 min", "Company: ESN & Co", "Message: Java <mission>",
            "Open the calendar: https://indezy.example/calendar?month=2026-11");
        assertThat(email.html()).contains("ESN &amp; Co", "Java &lt;mission&gt;");
    }

    @Test
    void composesLocationPhoneRecruiterConfirmationsAndCancellations() {
        Booking b = booking("ESN Beta", "Role");
        b.setPhone("06 11 22 33 44");
        b.setCancelToken("tok-abc");

        Email withLoc = composer.compose(b, "alice@example.com", DocumentLanguage.FR, "https://meet.example/123");
        assertThat(withLoc.text()).contains("Lieu / lien: https://meet.example/123", "Téléphone: 06 11 22 33 44");

        Email confirmUrl = composer.composeRecruiterConfirmation(
            b, "Zaid Dev", "zaid@example.com", "raw-tok", "BEGIN:VCALENDAR\r\nEND:VCALENDAR", DocumentLanguage.EN,
            "https://meet.example/123");
        assertThat(confirmUrl.subject()).contains("Call confirmed with Zaid Dev");
        assertThat(confirmUrl.html()).contains("<a href=\"https://meet.example/123\"");
        assertThat(confirmUrl.attachments()).hasSize(1);

        Email confirmPlainLoc = composer.composeRecruiterConfirmation(
            b, "Zaid Dev", "zaid@example.com", "raw-tok", "", DocumentLanguage.FR, "Café République, Paris");
        assertThat(confirmPlainLoc.html()).contains("Café République, Paris").doesNotContain("<a href=\"Café");
        assertThat(confirmPlainLoc.attachments()).isEmpty();

        Email confirmDefault = composer.composeRecruiterConfirmation(
            b, "Zaid Dev", "zaid@example.com", "BEGIN:VCALENDAR", DocumentLanguage.FR);
        assertThat(confirmDefault.text()).contains("/book/cancel/tok-abc");

        Email cancelByRecFr = composer.composeCancellation(b, "zaid@example.com", "Jean <Dupont>", true, DocumentLanguage.FR);
        assertThat(cancelByRecFr.text()).contains("a annulé l'appel");
        Email cancelByRecEn = composer.composeCancellation(b, "zaid@example.com", "Jean", true, DocumentLanguage.EN);
        assertThat(cancelByRecEn.text()).contains("cancelled the call");
        Email cancelByFreeFr = composer.composeCancellation(b, "jean@esn.example", "Zaid", false, DocumentLanguage.FR);
        assertThat(cancelByFreeFr.text()).contains("a été annulé");
        Email cancelByFreeEn = composer.composeCancellation(b, "jean@esn.example", "Zaid", false, DocumentLanguage.EN);
        assertThat(cancelByFreeEn.text()).contains("was cancelled");

        // Cover English Location & Phone labels, blank location/phone, http:// URL, blank recruiter location, and null ICS
        Email enWithLocAndPhone = composer.compose(b, "alice@example.com", DocumentLanguage.EN, "  https://meet.example/en  ");
        assertThat(enWithLocAndPhone.text()).contains("Location: https://meet.example/en", "Phone: 06 11 22 33 44");

        b.setPhone("   ");
        Email blankLocAndPhone = composer.compose(b, "alice@example.com", DocumentLanguage.FR, "   ");
        assertThat(blankLocAndPhone.text()).doesNotContain("Lieu / lien").doesNotContain("Téléphone");

        Email confirmHttp = composer.composeRecruiterConfirmation(
            b, "Zaid Dev", "zaid@example.com", "raw-tok", null, DocumentLanguage.FR, "http://meet.example/room");
        assertThat(confirmHttp.html()).contains("<a href=\"http://meet.example/room\"");
        assertThat(confirmHttp.attachments()).isEmpty();

        Email confirmBlankLoc = composer.composeRecruiterConfirmation(
            b, "Zaid Dev", "zaid@example.com", "raw-tok", null, DocumentLanguage.EN, "   ");
        assertThat(confirmBlankLoc.text()).doesNotContain("Location:");
    }
}
