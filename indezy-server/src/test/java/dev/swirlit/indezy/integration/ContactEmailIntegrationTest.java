package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.enums.OfferDatePrecision;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.repository.JobOfferRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Alice emails a contact through Indezy, Resend replaced: the email goes in her name with answers to her, is recorded
 * as an exchange from her, and with open tracking asked tells her when it is opened, scanners and late opens aside.
 */
@TestPropertySource(properties = "indezy.mail.resend-api-key=re_test")
class ContactEmailIntegrationTest extends TwoAccountsIntegrationTest {

    @MockitoBean
    private ResendMailer mailer;

    @Autowired
    private JobOfferRepository offers;

    @Autowired
    private dev.swirlit.indezy.service.ContactEmailScheduleService schedule;

    private ResponseEntity<byte[]> pixel(String token) {
        return exchange("/public/emails/" + token + ".gif", HttpMethod.GET, HttpEntity.EMPTY, byte[].class);
    }

    private Map<String, Object> opened(long exchangeId) {
        return jdbcTemplate.queryForMap("SELECT email_opens, email_opened_at FROM contact_interactions WHERE id = ?", exchangeId);
    }

    /** Resend answers {@code id}, and fails an email sent inside a transaction: none holds a connection while it answers. */
    private void sendsOutsideTransactions(String id) throws Exception {
        when(mailer.send(any())).thenAnswer(invocation -> {
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("Emailed inside a transaction");
            }
            return id;
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void emailsAContactAndTellsWhenItIsOpened() throws Exception {
        long contact = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Martin", "email",
            "lea@acme.example", "clientId", aliceClientId), Map.class));
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Java Senior", "dailyRate", 650, "status", "INTERVIEW",
            "clientId", aliceClientId), Map.class));
        Map<String, Object> message = Map.of("projectId", project, "subject", "Mission Java Senior", "body",
            "Bonjour Léa,\n\nJe reviens vers vous.\nBien à vous,\n\nAlice <b>", "track", true, "copy", true, "language", "EN");

        // Without a Resend key, nothing can go.
        when(mailer.configured()).thenReturn(false);
        assertThat(call(alice, HttpMethod.GET, "/contacts/emails/status", null, Map.class).getBody()).containsEntry("available", false)
            .containsEntry("sentToday", 0).containsEntry("dailyMax", 50);
        assertThat(call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", message, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        when(mailer.configured()).thenReturn(true);
        sendsOutsideTransactions("e-1");
        Map<String, Object> sent = call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", message, Map.class).getBody();
        assertThat(sent).containsEntry("channel", "EMAIL").containsEntry("direction", "OUTGOING").containsEntry("replied", null)
            .containsEntry("summary", "Mission Java Senior").containsEntry("projectId", ((Number) project).intValue());
        assertThat((Map<String, Object>) sent.get("email")).containsEntry("tracked", true).containsEntry("opens", 0)
            .containsEntry("openedAt", null);
        long exchangeId = ((Number) sent.get("id")).longValue();

        ArgumentCaptor<Email> emails = ArgumentCaptor.forClass(Email.class);
        verify(mailer, times(2)).send(emails.capture());
        Email email = emails.getAllValues().getFirst();
        String token = jdbcTemplate.queryForObject("SELECT email_token FROM contact_interactions WHERE id = ?", String.class, exchangeId);
        assertThat(token).hasSize(43);
        assertThat(email.to()).isEqualTo("lea@acme.example");
        assertThat(email.replyTo()).isEqualTo(aliceEmail);
        assertThat(email.senderName()).isEqualTo("alice Test");
        assertThat(email.subject()).isEqualTo("Mission Java Senior");
        assertThat(email.html()).contains("<p>Bonjour Léa,</p>", "Je reviens vers vous.<br>Bien à vous,", "Alice &lt;b&gt;",
            "which tells them when it is opened", "/api/public/emails/" + token + ".gif");
        assertThat(email.text()).contains("Je reviens vers vous.", "which tells them when it is opened").doesNotContain(token);
        Email copy = emails.getAllValues().get(1);
        assertThat(copy.to()).isEqualTo(aliceEmail);
        assertThat(copy.subject()).isEqualTo("Copy: Mission Java Senior");
        assertThat(copy.html()).contains("Léa Martin").doesNotContain(token, "<img");

        // The exchange is on the contact and the opportunity, and counts as an email waiting for an answer.
        Map<String, Object> list = call(alice, HttpMethod.GET, "/contacts/" + contact + "/interactions", null, Map.class).getBody();
        assertThat((List<Map<String, Object>>) list.get("interactions")).hasSize(1);
        assertThat(call(alice, HttpMethod.GET, "/contacts/emails/status", null, Map.class).getBody()).containsEntry("sentToday", 1);

        // A scanner fetching the image at once counts nothing; the recipient's opens later do, the first one dated.
        assertThat(pixel(token).getHeaders().getContentType().toString()).isEqualTo("image/gif");
        assertThat(pixel(token).getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(opened(exchangeId)).containsEntry("email_opens", 0).containsEntry("email_opened_at", null);
        jdbcTemplate.update("UPDATE contact_interactions SET email_sent_at = email_sent_at - INTERVAL '1' MINUTE WHERE id = ?", exchangeId);
        pixel(token);
        pixel(token);
        assertThat(opened(exchangeId)).containsEntry("email_opens", 2);
        assertThat(opened(exchangeId).get("email_opened_at")).isNotNull();
        List<Map<String, Object>> exchanges = (List<Map<String, Object>>) call(alice, HttpMethod.GET, "/contacts/" + contact + "/interactions",
            null, Map.class).getBody().get("interactions");
        assertThat((Map<String, Object>) exchanges.getFirst().get("email")).containsEntry("opens", 2).doesNotContainEntry("openedAt", null);
        // A month later, opens are no longer counted; an unknown or malformed token gets the same image.
        jdbcTemplate.update("UPDATE contact_interactions SET email_sent_at = email_sent_at - INTERVAL '31' DAY WHERE id = ?", exchangeId);
        pixel(token);
        assertThat(opened(exchangeId)).containsEntry("email_opens", 2);
        assertThat(pixel("x".repeat(43)).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pixel("short").getBody()).isEqualTo(pixel(token).getBody());

        // Without tracking: no image and no word of it; nor a copy unless asked.
        reset(mailer);
        when(mailer.configured()).thenReturn(true);
        sendsOutsideTransactions("e-2");
        Map<String, Object> plain = call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", Map.of("subject", "Merci",
            "body", "Merci pour l'échange."), Map.class).getBody();
        assertThat((Map<String, Object>) plain.get("email")).containsEntry("tracked", false);
        verify(mailer).send(emails.capture());
        assertThat(emails.getValue().html()).doesNotContain("<img", "informe de son ouverture").contains("via Indezy");

        // Bob cannot email Alice's contact; a contact without an address cannot be emailed; a refused email records nothing.
        assertThat(call(bob, HttpMethod.POST, "/contacts/" + contact + "/emails", message, String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        long noEmail = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Paul", "lastName", "Durand", "clientId",
            aliceClientId), Map.class));
        assertThat(call(alice, HttpMethod.POST, "/contacts/" + noEmail + "/emails", message, String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", Map.of("subject", " ", "body", "x"), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        when(mailer.send(any())).thenThrow(new MailException("Resend answered 422: validation_error"));
        assertThat(call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", message, String.class).getStatusCode())
            .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM contact_interactions WHERE contact_id = ?", Integer.class, contact))
            .isEqualTo(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void ranksFirstTheCompaniesWhoseMissionEndsSoon() throws Exception {
        long answering = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Répond ESN", "city", "Lyon", "isFinal", false, "freelanceId", alice.freelanceId()), Map.class));
        long ending = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Fin Proche", "city", "Lyon", "isFinal", false, "freelanceId", alice.freelanceId()), Map.class));
        long later = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Fin Lointaine", "city", "Lyon", "isFinal", false, "freelanceId", alice.freelanceId()), Map.class));
        long bank = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Banque Fin", "city", "Lyon", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class));
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Paris"));
        // A mission won through Fin Proche ends in about a month; the one through Fin Lointaine in about seven.
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 600, "status", "WON", "clientId", bank, "middlemanId", ending,
            "startDate", today.minusMonths(5).toString(), "durationInMonths", 6), Map.class);
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 600, "status", "WON", "clientId", bank, "middlemanId", later,
            "startDate", today.minusMonths(5).toString(), "durationInMonths", 12), Map.class);
        long ines = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Inès", "lastName", "Répond", "email", "ines@repond.example",
            "clientId", answering), Map.class));
        call(alice, HttpMethod.POST, "/contacts/" + ines + "/interactions", Map.of("occurredOn", today.minusDays(60).toString(),
            "channel", "EMAIL", "direction", "INCOMING", "summary", "Bonjour"), Map.class);
        call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Nora", "lastName", "Proche", "email", "nora@proche.example",
            "clientId", ending), Map.class);
        call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Luc", "lastName", "Loin", "email", "luc@loin.example",
            "clientId", later), Map.class);
        // An ESN with no tie yet: its contact is a recruiter all the same, listed last.
        long cold = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Froide ESN", "city", "Lyon", "isFinal", false, "freelanceId", alice.freelanceId()), Map.class));
        call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Yan", "lastName", "Froid", "email", "yan@froide.example",
            "clientId", cold), Map.class);

        List<Map<String, Object>> recipients = call(alice, HttpMethod.GET, "/contacts/emails/availability-recipients", null, List.class).getBody();
        assertThat(recipients).extracting(recipient -> recipient.get("name") + " " + recipient.get("missionEndsOn") + " " + recipient.get("related"))
            .containsExactly("Nora Proche " + today.minusMonths(5).plusMonths(6).minusDays(1) + " true", "Inès Répond null true",
                "Luc Loin null true", "Yan Froid null false");
    }

    @Test
    @SuppressWarnings("unchecked")
    void listsTheEsnContactsWorkedWithAndAttachesTheDossier() throws Exception {
        long esn = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Conseil Exemple", "city", "Lyon", "isFinal", false, "freelanceId", alice.freelanceId()), Map.class));
        long endClient = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Banque Exemple", "city", "Lyon", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class));
        long unknown = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Autre ESN", "city", "Lyon", "isFinal", false, "freelanceId", alice.freelanceId()), Map.class));
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "status", "WON", "clientId", endClient,
            "middlemanId", esn), Map.class);
        long lea = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Martin", "email", "lea@conseil.example",
            "clientId", esn), Map.class));
        call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Paul", "lastName", "Sans", "clientId", esn), Map.class);
        call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Zoé", "lastName", "Banque", "email", "zoe@banque.example",
            "clientId", endClient), Map.class);
        call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Marc", "lastName", "Autre", "email", "marc@autre.example",
            "clientId", unknown), Map.class);
        // An ESN never worked with whose contact answered before counts, all its contacts; one written to last week is left out for now.
        long ines = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Inès", "lastName", "Répond", "email", "ines@autre.example",
            "clientId", unknown), Map.class));
        call(alice, HttpMethod.POST, "/contacts/" + ines + "/interactions", Map.of("occurredOn", java.time.LocalDate.now().minusDays(60).toString(),
            "channel", "EMAIL", "direction", "INCOMING", "summary", "Bonjour"), Map.class);
        long recent = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Rémi", "lastName", "Récent", "email",
            "remi@conseil.example", "clientId", esn), Map.class));
        call(alice, HttpMethod.POST, "/contacts/" + recent + "/interactions", Map.of("occurredOn", java.time.LocalDate.now().minusDays(7).toString(),
            "channel", "EMAIL", "direction", "OUTGOING", "summary", "Point"), Map.class);

        List<Map<String, Object>> recipients = call(alice, HttpMethod.GET, "/contacts/emails/availability-recipients", null, List.class).getBody();
        assertThat(recipients).extracting(recipient -> recipient.get("name") + " <" + recipient.get("email") + "> " + recipient.get("company"))
            .containsExactly("Inès Répond <ines@autre.example> Autre ESN", "Léa Martin <lea@conseil.example> Conseil Exemple",
                "Marc Autre <marc@autre.example> Autre ESN");
        assertThat(recipients.getFirst()).containsEntry("answers", 1);
        // Léa's ESN paid 650 a day on a mission won through it, which ranks her before Marc.
        assertThat(recipients.get(1)).containsEntry("ratePaid", 650);
        assertThat(call(bob, HttpMethod.GET, "/contacts/emails/availability-recipients", null, List.class).getBody()).isEmpty();

        when(mailer.configured()).thenReturn(true);
        sendsOutsideTransactions("e-3");
        call(alice, HttpMethod.POST, "/contacts/" + lea + "/emails", Map.of("subject", "Disponible en février", "body", "Bonjour Léa,",
            "dossier", true, "language", "FR"), Map.class);
        ArgumentCaptor<Email> emails = ArgumentCaptor.forClass(Email.class);
        verify(mailer).send(emails.capture());
        assertThat(emails.getValue().attachments()).singleElement().satisfies(file -> {
            assertThat(file.contentType()).isEqualTo("application/pdf");
            assertThat(file.fileName()).endsWith(".pdf");
            assertThat(new String(file.content(), 0, 5, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void attachesTheCvProfileClosestToWhatTheEmailIsAboutOrTheOneChosen() throws Exception {
        Map<String, Object> profile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody();
        profile.put("skills", List.of("Java", "Kafka", "Angular"));
        call(alice, HttpMethod.PUT, "/users/profile", profile, Map.class);
        long backend = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Lead Kafka",
            "skills", List.of("Java", "Kafka")), Map.class));
        idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Front", "headline", "Lead Angular", "skills", List.of("Angular")),
            Map.class));
        long client = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "ESN Front", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        long contact = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Zoé", "lastName", "Front", "email", "zoe@front.example",
            "clientId", client), Map.class));
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Angular", "dailyRate", 600, "status", "CONTACT",
            "clientId", client, "techStack", "Angular"), Map.class));

        // About an Angular mission, the Front profile; about nothing in particular, the default (the first one).
        assertThat(call(alice, HttpMethod.GET, "/contacts/" + contact + "/emails/cv-profile?projectId=" + project, null, Map.class).getBody())
            .containsEntry("name", "Front");
        assertThat(call(alice, HttpMethod.GET, "/contacts/" + contact + "/emails/cv-profile", null, Map.class).getBody()).containsEntry("name", "Backend");

        when(mailer.configured()).thenReturn(true);
        sendsOutsideTransactions("e-9");
        call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", Map.of("subject", "Mission Angular", "body", "Bonjour Zoé,",
            "dossier", true, "language", "FR", "projectId", project), Map.class);
        call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", Map.of("subject", "Autre", "body", "Bonjour Zoé,",
            "dossier", true, "language", "FR", "projectId", project, "cvProfileId", backend), Map.class);
        // A profile chosen that is not the workspace's (deleted since, or another's) gives way to the closest one.
        long bobs = idOf(call(bob, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Bob", "headline", "Lead Bob"), Map.class));
        call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", Map.of("subject", "Encore", "body", "Bonjour Zoé,",
            "dossier", true, "language", "FR", "projectId", project, "cvProfileId", bobs), Map.class);
        ArgumentCaptor<Email> emails = ArgumentCaptor.forClass(Email.class);
        verify(mailer, org.mockito.Mockito.times(3)).send(emails.capture());
        assertThat(pdfText(emails.getAllValues().get(0).attachments().getFirst().content())).contains("Lead Angular");
        assertThat(pdfText(emails.getAllValues().get(1).attachments().getFirst().content())).contains("Lead Kafka");
        assertThat(pdfText(emails.getAllValues().get(2).attachments().getFirst().content())).contains("Lead Angular").doesNotContain("Lead Bob");
        // Which CV works best: each email kept with the profile it carried, then what came of it.
        Long frontId = jdbcTemplate.queryForObject("SELECT id FROM cv_profiles WHERE name = 'Front' AND freelance_id = ?", Long.class, alice.freelanceId());
        assertThat(jdbcTemplate.queryForList("SELECT cv_profile_id FROM contact_interactions WHERE contact_id = ? ORDER BY id", Long.class, contact))
            .containsExactly(frontId, backend, frontId);
        // Each named in the exchanges by the profile it carried, the newest first.
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/contacts/" + contact + "/interactions", null, Map.class).getBody()
            .get("interactions")).extracting(exchange -> ((Map<String, Object>) exchange.get("email")).get("cv")).containsExactly(
                Map.of("kind", "PROFILE", "name", "Front"), Map.of("kind", "PROFILE", "name", "Backend"), Map.of("kind", "PROFILE", "name", "Front"));
        call(alice, HttpMethod.POST, "/contacts/" + contact + "/interactions", Map.of("occurredOn", java.time.LocalDate.now().toString(),
            "channel", "EMAIL", "direction", "INCOMING", "summary", "Intéressée"), Map.class);
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 650, "status", "WON", "clientId", client,
            "techStack", "Kafka"), Map.class);
        List<Map<String, Object>> results = call(alice, HttpMethod.GET, "/users/cv-profiles/results?months=12", null, List.class).getBody();
        assertThat(results).extracting(result -> result.get("name") + " " + result.get("sent") + " " + result.get("answered") + " " +
            result.get("opportunities") + " " + result.get("won") + " " + result.get("enough")).containsExactlyInAnyOrder("Front 2 1 1 1 false",
            "Backend 1 1 1 1 false");
        assertThat(call(bob, HttpMethod.GET, "/users/cv-profiles/results", null, List.class).getBody()).isEmpty();
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/results?months=40", null, String.class).getStatusCode().is4xxClientError()).isTrue();
        assertThat(call(bob, HttpMethod.GET, "/contacts/" + contact + "/emails/cv-profile", null, String.class).getStatusCode().is4xxClientError()).isTrue();

        // Per target, before a prospection goes: each contact's closest profile, read at once; and each email's own choice planned.
        long other = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Yann", "lastName", "Autre", "email", "yann@front.example",
            "clientId", client), Map.class));
        assertThat(call(alice, HttpMethod.GET, "/contacts/emails/cv-profiles?contactIds=" + contact + "&contactIds=" + other, null, List.class).getBody())
            .containsExactly(Map.of("contactId", (int) contact, "id", (int) backend, "name", "Backend"),
                Map.of("contactId", (int) other, "id", (int) backend, "name", "Backend"));
        assertThat(call(bob, HttpMethod.GET, "/contacts/emails/cv-profiles?contactIds=" + contact, null, String.class).getStatusCode().is4xxClientError())
            .isTrue();
        long front = frontId;
        call(alice, HttpMethod.POST, "/contacts/emails/scheduled", Map.of("emails", List.of(
            Map.of("contactId", contact, "subject", "Dispo", "body", "Bonjour Zoé,", "cvProfileId", front),
            Map.of("contactId", other, "subject", "Dispo", "body", "Bonjour Yann,")), "dossier", true, "language", "FR", "days", 1, "dailyMax", 5,
            "cvProfileId", backend), List.class);
        assertThat(jdbcTemplate.queryForList("SELECT cv_profile_id FROM scheduled_contact_emails WHERE freelance_id = ? ORDER BY id",
            Long.class, alice.freelanceId())).containsExactly(front, backend);
        // Sent, it is kept for what it went out with: archived, not deleted.
        assertThat(call(alice, HttpMethod.DELETE, "/users/cv-profiles/" + backend, null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend + "/archived", Map.of("archived", true), Map.class).getBody())
            .containsEntry("archived", true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void attachesTheCvVersionOfTheOpportunityChosenAndKeepsWhichOneWent() throws Exception {
        Map<String, Object> profile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody();
        profile.put("skills", List.of("Java", "Kafka"));
        call(alice, HttpMethod.PUT, "/users/profile", profile, Map.class);
        long client = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "ESN Data", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        long contact = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Inès", "lastName", "Data", "email", "ines@data.example",
            "clientId", client), Map.class));
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Data engineer", "dailyRate", 650, "status", "CONTACT",
            "clientId", client, "techStack", "Kafka"), Map.class));
        long other = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Autre", "dailyRate", 600, "status", "CONTACT",
            "clientId", client), Map.class));
        Map<String, Object> wording = Map.of("headline", "Ingénieur streaming", "skills", List.of("Kafka"), "missions", List.of());
        long version = idOf(call(alice, HttpMethod.POST, "/projects/" + project + "/cv-versions", Map.of("label", "ESN Data", "wording", wording),
            Map.class));
        long othersVersion = idOf(call(alice, HttpMethod.POST, "/projects/" + other + "/cv-versions", Map.of("wording",
            Map.of("headline", "Titre d'une autre", "skills", List.of(), "missions", List.of())), Map.class));

        when(mailer.configured()).thenReturn(true);
        sendsOutsideTransactions("e-10");
        call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", Map.of("subject", "Candidature", "body", "Bonjour Inès,",
            "dossier", true, "language", "FR", "projectId", project, "cvVersionId", version), Map.class);
        // Another opportunity's version gives way to the dossier, as a version deleted since would.
        call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", Map.of("subject", "Encore", "body", "Bonjour Inès,",
            "dossier", true, "language", "FR", "projectId", project, "cvVersionId", othersVersion), Map.class);
        ArgumentCaptor<Email> emails = ArgumentCaptor.forClass(Email.class);
        verify(mailer, org.mockito.Mockito.times(2)).send(emails.capture());
        assertThat(pdfText(emails.getAllValues().get(0).attachments().getFirst().content())).contains("Ingénieur streaming");
        assertThat(pdfText(emails.getAllValues().get(1).attachments().getFirst().content())).doesNotContain("Titre d'une autre");
        // Each email kept with the version it carried, for what was sent with the opportunity.
        assertThat(jdbcTemplate.queryForList("SELECT cv_version_id FROM contact_interactions WHERE contact_id = ? ORDER BY id", Long.class, contact))
            .containsExactly(version, null);
        // The exchanges say which CV each email carried, by the version's label; the one drawn from the dossier says none.
        Map<String, Object> listed = call(alice, HttpMethod.GET, "/contacts/" + contact + "/interactions", null, Map.class).getBody();
        assertThat((List<Map<String, Object>>) listed.get("interactions")).extracting(exchange -> ((Map<String, Object>) exchange.get("email")).get("cv"))
            .containsExactly(null, Map.of("kind", "VERSION", "name", "ESN Data"));
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/projects/" + project + "/interactions", null, List.class).getBody())
            .extracting(exchange -> ((Map<String, Object>) exchange.get("email")).get("cv")).containsExactly(null, Map.of("kind", "VERSION", "name", "ESN Data"));
        // Which CV works best counts the version on its own line, with the opportunity it was tailored for.
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-profiles/results", null, List.class).getBody())
            .anySatisfy(result -> assertThat(result).containsEntry("name", "ESN Data").containsEntry("versionId", (int) version)
                .containsEntry("projectId", (int) project).containsEntry("profileId", null).containsEntry("sent", 1));
    }

    private static String pdfText(byte[] pdf) throws java.io.IOException {
        try (org.apache.pdfbox.pdmodel.PDDocument document = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            return new org.apache.pdfbox.text.PDFTextStripper().getText(document);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void addsTheEsnsPostingMissionsForTheProfileAndLeavesOutWhoeverAskedNotToBeContacted() {
        Map<String, Object> profile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody();
        profile.put("skills", List.of("Java", "Kafka"));
        call(alice, HttpMethod.PUT, "/users/profile", profile, Map.class);
        long hiring = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Nouvelle ESN", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        long other = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "ESN Python", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        long sam = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Sam", "lastName", "Recrute", "email", "sam@nouvelle.example",
            "clientId", hiring), Map.class));
        long noe = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Noé", "lastName", "Refuse", "email", "noe@nouvelle.example",
            "clientId", hiring, "doNotContact", true), Map.class));
        long ana = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Ana", "lastName", "Python", "email", "ana@python.example",
            "clientId", other), Map.class));
        java.time.Instant now = java.time.Instant.now();
        List<JobOffer> saved = offers.saveAll(List.of(offer("NOUVELLE-esn", List.of("Java"), now.minus(java.time.Duration.ofDays(3))),
            offer("Nouvelle ESN", List.of("Kafka", "Java"), now.minus(java.time.Duration.ofDays(20))),
            offer("Nouvelle ESN", List.of("Java"), now.minus(java.time.Duration.ofDays(80))),
            offer("ESN Python", List.of("Python"), now.minus(java.time.Duration.ofDays(2)))));
        try {
            List<Map<String, Object>> recipients = call(alice, HttpMethod.GET, "/contacts/emails/availability-recipients", null, List.class).getBody();
            // The ESN posting only Python missions has no tie: its recruiter is listed all the same, last.
            assertThat(recipients).extracting(recipient -> recipient.get("name") + " " + recipient.get("postings") + " " + recipient.get("related"))
                .containsExactly("Sam Recrute 2 true", "Ana Python 0 false");
            assertThat(recipients.getFirst()).containsEntry("mission", "Développeur Java");
            assertThat(call(alice, HttpMethod.GET, "/contacts/" + noe, null, Map.class).getBody()).containsEntry("doNotContact", true);

            Map<String, Object> contact = call(alice, HttpMethod.GET, "/contacts/" + noe, null, Map.class).getBody();
            contact.put("doNotContact", false);
            call(alice, HttpMethod.PUT, "/contacts/" + noe, contact, Map.class);
            assertThat(call(alice, HttpMethod.GET, "/contacts/emails/availability-recipients", null, List.class).getBody())
                .extracting(recipient -> ((Map<String, Object>) recipient).get("name")).containsExactly("Noé Refuse", "Sam Recrute", "Ana Python");
            assertThat(sam).isPositive();

            // Each target's closest CV profile, from what its company posted lately, all read at once.
            profile.put("skills", List.of("Java", "Kafka", "Python"));
            call(alice, HttpMethod.PUT, "/users/profile", profile, Map.class);
            long backend = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "skills", List.of("Java", "Kafka")), Map.class));
            long data = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Data", "skills", List.of("Python")), Map.class));
            assertThat(call(alice, HttpMethod.GET, "/contacts/emails/cv-profiles?contactIds=" + sam + "&contactIds=" + ana, null, List.class).getBody())
                .extracting(target -> ((Map<String, Object>) target).get("contactId") + " " + ((Map<String, Object>) target).get("id"))
                .containsExactlyInAnyOrder(sam + " " + backend, ana + " " + data);
            assertThat(call(alice, HttpMethod.GET, "/contacts/" + ana + "/emails/cv-profile", null, Map.class).getBody()).containsEntry("name", "Data");
        } finally {
            offers.deleteAll(saved);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendsThePlannedEmailsWhenTheirTimeComesUnlessTheContactWasInTouchSince() throws Exception {
        long lea = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Plan", "email", "lea@plan.example",
            "clientId", aliceClientId), Map.class));
        long tom = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Tom", "lastName", "Plan", "email", "tom@plan.example",
            "clientId", aliceClientId), Map.class));
        long ana = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Ana", "lastName", "Plan", "email", "ana@plan.example",
            "clientId", aliceClientId), Map.class));
        Map<String, Object> plan = Map.of("emails", List.of(Map.of("contactId", lea, "subject", "Disponible", "body", "Bonjour Léa"),
            Map.of("contactId", tom, "subject", "Disponible", "body", "Bonjour Tom"), Map.of("contactId", ana, "subject", "Disponible", "body", "Bonjour Ana")),
            "dossier", false, "language", "FR", "days", 2, "dailyMax", 10);

        assertThat(call(bob, HttpMethod.POST, "/contacts/emails/scheduled", plan, String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        List<Map<String, Object>> planned = call(alice, HttpMethod.POST, "/contacts/emails/scheduled", plan, List.class).getBody();
        assertThat(planned).extracting(email -> email.get("name")).containsExactly("Léa Plan", "Tom Plan", "Ana Plan");
        assertThat(call(alice, HttpMethod.GET, "/contacts/emails/scheduled", null, List.class).getBody()).hasSize(3);
        assertThat(call(bob, HttpMethod.GET, "/contacts/emails/scheduled", null, List.class).getBody()).isEmpty();
        Object anaEmail = planned.get(2).get("id");
        assertThat(call(bob, HttpMethod.DELETE, "/contacts/emails/scheduled/" + anaEmail, null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.DELETE, "/contacts/emails/scheduled/" + anaEmail, null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(alice, HttpMethod.POST, "/contacts/emails/scheduled", Map.of("emails", List.of(), "days", 2, "dailyMax", 10), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Tom answered meanwhile: his email is dropped; Léa's goes, recorded in her exchanges.
        call(alice, HttpMethod.POST, "/contacts/" + tom + "/interactions", Map.of("occurredOn", java.time.LocalDate.now().toString(),
            "channel", "PHONE", "direction", "INCOMING", "summary", "Appel"), Map.class);
        jdbcTemplate.update("UPDATE scheduled_contact_emails SET send_at = ? WHERE contact_id IN (?, ?)",
            java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60)), lea, tom);
        when(mailer.configured()).thenReturn(true);
        sendsOutsideTransactions("e-9");
        schedule.sendDue();

        ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
        verify(mailer, times(1)).send(sent.capture());
        assertThat(sent.getValue().to()).isEqualTo("lea@plan.example");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM contact_interactions WHERE contact_id = ? AND email_sent_at IS NOT NULL",
            Integer.class, lea)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM contact_interactions WHERE contact_id = ? AND email_sent_at IS NOT NULL",
            Integer.class, tom)).isZero();
        assertThat(call(alice, HttpMethod.GET, "/contacts/emails/scheduled", null, List.class).getBody()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void remindsTheContactsOfACampaignWhoDidNotAnswer() throws Exception {
        long lea = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Relance", "email", "lea@relance.example",
            "clientId", aliceClientId), Map.class));
        long tom = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Tom", "lastName", "Relance", "email", "tom@relance.example",
            "clientId", aliceClientId), Map.class));
        long ana = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Ana", "lastName", "Relance", "email", "ana@relance.example",
            "clientId", aliceClientId), Map.class));
        when(mailer.configured()).thenReturn(true);
        sendsOutsideTransactions("e-40");
        Object campaign = call(alice, HttpMethod.POST, "/contacts/emails/campaigns", Map.of("name", "Relances"), Map.class).getBody().get("id");
        for (long contact : List.of(lea, tom)) {
            call(alice, HttpMethod.POST, "/contacts/" + contact + "/emails", Map.of("subject", "Disponible", "body", "Bonjour", "campaignId", campaign),
                Map.class);
        }
        List<Map<String, Object>> reminders = call(alice, HttpMethod.POST, "/contacts/emails/reminders", Map.of("campaignId", campaign,
            "emails", List.of(Map.of("contactId", lea, "subject", "Re: Disponible", "body", "Je me permets de revenir vers vous"),
                Map.of("contactId", tom, "subject", "Re: Disponible", "body", "Relance"), Map.of("contactId", ana, "subject", "Re: Disponible",
                    "body", "Relance")), "language", "FR"), List.class).getBody();
        assertThat(reminders).hasSize(3).allSatisfy(reminder -> {
            assertThat(reminder).containsEntry("reminder", true);
            assertThat(java.time.Instant.parse((String) reminder.get("sendAt"))).isAfter(java.time.Instant.now().plus(java.time.Duration.ofDays(4)));
        });
        // Reminders are not the campaign's emails still to go.
        assertThat(((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/contacts/emails/campaigns", null, List.class).getBody()).stream()
            .filter(item -> campaign.equals(item.get("id"))).findFirst().orElseThrow()).containsEntry("sent", 2).containsEntry("waiting", 0);
        assertThat(call(bob, HttpMethod.POST, "/contacts/emails/reminders", Map.of("campaignId", campaign, "emails",
            List.of(Map.of("contactId", lea, "subject", "x", "body", "x"))), String.class).getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        // Tom answered; Ana never got the first email: only Léa is reminded.
        call(alice, HttpMethod.POST, "/contacts/" + tom + "/interactions", Map.of("occurredOn", java.time.LocalDate.now().toString(),
            "channel", "EMAIL", "direction", "INCOMING", "summary", "Intéressé"), Map.class);
        jdbcTemplate.update("UPDATE scheduled_contact_emails SET send_at = ? WHERE contact_id IN (?, ?, ?)",
            java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60)), lea, tom, ana);
        schedule.sendDue();
        ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
        verify(mailer, org.mockito.Mockito.atLeast(3)).send(sent.capture());
        assertThat(sent.getAllValues().getLast().to()).isEqualTo("lea@relance.example");
        assertThat(sent.getAllValues().stream().filter(email -> email.to().endsWith("@relance.example")).map(Email::to))
            .containsExactly("lea@relance.example", "tom@relance.example", "lea@relance.example");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM scheduled_contact_emails WHERE contact_id IN (?, ?, ?)", Integer.class,
            lea, tom, ana)).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void countsWhatCameOfACampaign() throws Exception {
        long lea = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Campagne", "email", "lea@campagne.example",
            "clientId", aliceClientId), Map.class));
        Map<String, Object> started = call(alice, HttpMethod.POST, "/contacts/emails/campaigns", Map.of("name", "Disponible en janvier"), Map.class)
            .getBody();
        Object campaign = started.get("id");
        assertThat(started).containsEntry("name", "Disponible en janvier");
        when(mailer.configured()).thenReturn(true);
        sendsOutsideTransactions("e-10");
        Map<String, Object> message = new java.util.HashMap<>(Map.of("subject", "Disponible", "body", "Bonjour Léa", "campaignId", campaign));
        assertThat(call(bob, HttpMethod.POST, "/contacts/emails/campaigns", Map.of("name", "x"), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.POST, "/contacts/" + lea + "/emails", message, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        // Waiting for nothing and sent nothing, Bob's campaign is not listed.
        assertThat(call(bob, HttpMethod.GET, "/contacts/emails/campaigns", null, List.class).getBody()).isEmpty();

        // Léa answers, then an opportunity opens with her company and is won.
        call(alice, HttpMethod.POST, "/contacts/" + lea + "/interactions", Map.of("occurredOn", java.time.LocalDate.now().toString(),
            "channel", "EMAIL", "direction", "INCOMING", "summary", "Intéressée"), Map.class);
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "status", "CONTACT",
            "clientId", aliceClientId), Map.class));
        List<Map<String, Object>> results = call(alice, HttpMethod.GET, "/contacts/emails/campaigns", null, List.class).getBody();
        assertThat(results).hasSize(1);
        assertThat(results.getFirst()).containsEntry("sent", 1).containsEntry("answered", 1).containsEntry("opportunities", 1).containsEntry("won", 0)
            .containsEntry("interviews", 0);
        // A call booked on that opportunity counts as an interview.
        call(alice, HttpMethod.POST, "/interview-steps", Map.of("title", "Appel", "status", "PLANNED", "projectId", project), Map.class);
        assertThat(((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/contacts/emails/campaigns", null, List.class).getBody()).getFirst())
            .containsEntry("interviews", 1);
        // The account export carries the campaigns and the emails waiting to go.
        tools.jackson.databind.JsonNode export = tools.jackson.databind.json.JsonMapper.builder().build().readTree(
            call(alice, HttpMethod.GET, "/users/export", null, String.class).getBody());
        assertThat(export.get("prospectionCampaigns")).anySatisfy(item -> {
            assertThat(item.get("name").asString()).isEqualTo("Disponible en janvier");
            assertThat(item.get("sent").asInt()).isEqualTo(1);
        });
        assertThat(export.has("scheduledEmails")).isTrue();
        assertThat(results.getFirst().get("contactIds")).isEqualTo(List.of((int) lea));
        Map<String, Object> opportunity = call(alice, HttpMethod.GET, "/projects/" + project, null, Map.class).getBody();
        opportunity.put("status", "WON");
        call(alice, HttpMethod.PUT, "/projects/" + project, opportunity, Map.class);
        assertThat(((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/contacts/emails/campaigns", null, List.class).getBody()).getFirst())
            .containsEntry("won", 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void letsTheContactOfACampaignObjectToBeingContactedAgain() throws Exception {
        long esn = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Objection ESN", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Java", "dailyRate", 600, "status", "WON", "clientId", esn), Map.class);
        long tom = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Tom", "lastName", "Objecte", "email", "tom@objection.example",
            "clientId", esn), Map.class));
        when(mailer.configured()).thenReturn(true);
        sendsOutsideTransactions("e-30");
        Object campaign = call(alice, HttpMethod.POST, "/contacts/emails/campaigns", Map.of("name", "Disponible"), Map.class).getBody().get("id");
        call(alice, HttpMethod.POST, "/contacts/" + tom + "/emails", Map.of("subject", "Disponible", "body", "Bonjour Tom", "campaignId", campaign),
            Map.class);
        ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
        verify(mailer, org.mockito.Mockito.atLeastOnce()).send(sent.capture());
        Email email = sent.getAllValues().getLast();
        java.util.regex.Matcher link = java.util.regex.Pattern.compile("/api/public/emails/object/([A-Za-z0-9_-]{43})").matcher(email.text());
        assertThat(link.find()).as(email.text()).isTrue();
        assertThat(email.text()).contains("Pour ne plus être contacté par");
        String token = link.group(1);

        // The link's page asks first, changing nothing; confirming marks the contact, who leaves the list of recipients.
        ResponseEntity<String> page = exchange("/public/emails/object/" + token, HttpMethod.GET, HttpEntity.EMPTY, String.class);
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody()).contains("<form method=\"post\"", "Ne plus recevoir");
        // In French, its English half marked as such for a screen reader.
        assertThat(page.getBody()).contains("<html lang=\"fr\">", "<p lang=\"en\">Stop receiving emails from", "<span lang=\"en\">Confirm</span>");
        assertThat(call(alice, HttpMethod.GET, "/contacts/" + tom, null, Map.class).getBody().get("doNotContact")).isNotEqualTo(true);
        assertThat(exchange("/public/emails/object/" + token, HttpMethod.POST, HttpEntity.EMPTY, String.class).getBody())
            .contains("Vous ne serez plus contacté");
        assertThat(call(alice, HttpMethod.GET, "/contacts/" + tom, null, Map.class).getBody()).containsEntry("doNotContact", true);
        assertThat(exchange("/public/emails/object/" + token, HttpMethod.POST, HttpEntity.EMPTY, String.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM contact_interactions WHERE contact_id = ? AND direction = 'INCOMING'",
            Integer.class, tom)).isEqualTo(1);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/contacts/emails/availability-recipients", null, List.class).getBody())
            .noneMatch(recipient -> Long.valueOf(tom).equals(((Number) recipient.get("id")).longValue()));
        assertThat(exchange("/public/emails/object/" + "x".repeat(43), HttpMethod.GET, HttpEntity.EMPTY, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange("/public/emails/object/nope", HttpMethod.POST, HttpEntity.EMPTY, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        // Once a contact objected, further emails to them are refused (GDPR DNC).
        assertThat(call(alice, HttpMethod.POST, "/contacts/" + tom + "/emails",
            Map.of("subject", "Point", "body", "Bonjour Tom"), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        // An email outside a campaign to another contact carries no objection link.
        long luc = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Luc", "lastName", "Actif",
            "email", "luc@objection.example", "clientId", esn), Map.class));
        call(alice, HttpMethod.POST, "/contacts/" + luc + "/emails", Map.of("subject", "Point", "body", "Bonjour Luc"), Map.class);
        verify(mailer, org.mockito.Mockito.atLeast(2)).send(sent.capture());
        assertThat(sent.getAllValues().getLast().text()).doesNotContain("/object/");
    }

    @Test
    @SuppressWarnings("unchecked")
    void ranksTheNextProspectionByWhatTheEarlierCampaignsGot() throws Exception {
        long silentEsn = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Silence ESN", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        long answeringEsn = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Réponse ESN", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        long plainEsn = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Neutre ESN", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        long old = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Java", "dailyRate", 600, "status", "WON", "clientId", silentEsn), Map.class));
        long older = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Java", "dailyRate", 600, "status", "WON", "clientId", plainEsn), Map.class));
        jdbcTemplate.update("UPDATE projects SET created_at = ? WHERE id IN (?, ?)", java.time.LocalDateTime.now().minusDays(100), old, older);
        long silent = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Sil", "lastName", "Rangé", "email", "sil@silence.example",
            "clientId", silentEsn), Map.class));
        long chosen = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Cho", "lastName", "Rangé", "email", "cho@reponse.example",
            "clientId", answeringEsn), Map.class));
        call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Neu", "lastName", "Rangé", "email", "neu@neutre.example", "clientId", plainEsn),
            Map.class);
        when(mailer.configured()).thenReturn(true);
        sendsOutsideTransactions("e-20");
        for (String name : List.of("Septembre", "Octobre")) {
            Object campaign = call(alice, HttpMethod.POST, "/contacts/emails/campaigns", Map.of("name", name), Map.class).getBody().get("id");
            call(alice, HttpMethod.POST, "/contacts/" + silent + "/emails", Map.of("subject", name, "body", "Bonjour", "campaignId", campaign), Map.class);
            if ("Septembre".equals(name)) {
                call(alice, HttpMethod.POST, "/contacts/" + chosen + "/emails", Map.of("subject", name, "body", "Bonjour", "campaignId", campaign),
                    Map.class);
            }
        }
        // Written two months ago; an opportunity opened since with the second ESN only.
        jdbcTemplate.update("UPDATE contact_interactions SET occurred_on = ? WHERE contact_id IN (?, ?)", java.time.LocalDate.now().minusDays(60),
            silent, chosen);
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "status", "CONTACT", "clientId", answeringEsn), Map.class);

        List<Map<String, Object>> recipients = call(alice, HttpMethod.GET, "/contacts/emails/availability-recipients", null, List.class).getBody();
        assertThat(recipients).filteredOn(recipient -> "Rangé".equals(String.valueOf(recipient.get("name")).split(" ")[1]))
            .extracting(recipient -> recipient.get("company") + " " + recipient.get("campaignOpportunities") + " " + recipient.get("silentCampaigns"))
            .containsExactly("Réponse ESN 1 1", "Neutre ESN 0 0", "Silence ESN 0 2");
        // The best daily rate each company paid on a mission won through it.
        assertThat(recipients).filteredOn(recipient -> "Rangé".equals(String.valueOf(recipient.get("name")).split(" ")[1]))
            .extracting(recipient -> recipient.get("company") + " " + recipient.get("ratePaid"))
            .containsExactly("Réponse ESN null", "Neutre ESN 600", "Silence ESN 600");
    }

    private static JobOffer offer(String company, List<String> skills, java.time.Instant publishedAt) {
        JobOffer offer = new JobOffer();
        offer.setSite(OfferSite.FREE_WORK);
        offer.setExternalId("prospect-" + java.util.UUID.randomUUID());
        offer.setUrl("https://www.free-work.com/fr/tech-it/job-mission/" + offer.getExternalId());
        offer.setTitle("Développeur " + skills.getFirst());
        offer.setCompany(company);
        offer.setSkills(skills);
        offer.setSearchText("developpeur");
        offer.setPublishedAt(publishedAt);
        offer.setDatePrecision(OfferDatePrecision.EXACT);
        offer.setFirstSeenAt(publishedAt);
        offer.setLastSeenAt(publishedAt);
        return offer;
    }
}
