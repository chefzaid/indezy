package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Pass 9 HTTP integration suite closing all 24 remaining zero-HTTP-coverage endpoints across
 * Invoices/Quotes/Expenses, Pipeline/Attachments/Notes/Templates/Sources/Bookings, Network Communities/
 * Invitations/Polls/Previews, Account Security/Scheduled Bulk-Cancel/Inbox Watcher/Push Subscriptions,
 * Public Browser-Header Email Unsubscribe endpoints, and Admin AI Spend & Offer Sites payload/RBAC.
 */
@TestPropertySource(properties = {
    "indezy.admin.emails=" + Pass9FlowsIntegrationTest.ADMIN_EMAIL,
    "indezy.mail.resend-api-key=re_test_pass9",
    "indezy.mail.from=noreply@indezy.test",
    "indezy.mail.reply-domain=inbound.indezy.test",
    "indezy.mail.inbound-secret=whsec_pass9_test",
    "indezy.push.vapid-public-key=BEl62iUYgUivxIkv69yViEuiBIa-Ib9-SkvMeAtA3LFgDzkrxZJjSgSnfckjBJuBkr3qBUYIHBQFLXYp5Nksh8U",
    "indezy.push.vapid-private-key=UUxI4O8-FbRouAevSmBQ6o18hgE4nSG3qwvJTfKc-ls"
})
class Pass9FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    static final String ADMIN_EMAIL = "pass9.admin@example.com";
    private static final NetworkDtos.Fields ALL_FIELDS = new NetworkDtos.Fields(true, true, true, true, true, true, false);
    private static final byte[] TINY_PNG = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");

    @MockitoBean
    private ResendMailer mailer;

    @Autowired
    private UserRepository users;

    @BeforeEach
    void configureMailer() throws Exception {
        when(mailer.configured()).thenReturn(true);
        when(mailer.send(any())).thenReturn("resend-id-pass9");
    }

    private long createClient(Account account, String name) {
        return idOf(call(account, HttpMethod.POST, "/clients", Map.of(
            "companyName", name,
            "freelanceId", account.freelanceId(),
            "address", "1 Rue de Rivoli",
            "city", "Paris",
            "isFinal", true
        ), Map.class));
    }

    private long createContact(Account account, long clientId, String email) {
        return idOf(call(account, HttpMethod.POST, "/contacts", Map.of(
            "firstName", "Claire",
            "lastName", "Dupont",
            "email", email,
            "freelanceId", account.freelanceId(),
            "clientId", clientId
        ), Map.class));
    }

    private long createProject(Account account, long clientId, String role) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("role", role);
        body.put("dailyRate", 700);
        body.put("freelanceId", account.freelanceId());
        body.put("clientId", clientId);
        return idOf(call(account, HttpMethod.POST, "/projects", body, Map.class));
    }

    private void joinNetwork(Account account, String prefix) {
        String handle = prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ResponseEntity<Map> resp = call(account, HttpMethod.PUT, "/network/membership",
            new NetworkDtos.Join(handle, ALL_FIELDS, null), Map.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @SuppressWarnings("unchecked")
    void commercialDocumentEmailsQuoteExtendAndExpenseCsv() {
        // Configure minimal seller billing identity so invoice/quote issue & PDF render succeed
        ResponseEntity<Map> billing = call(alice, HttpMethod.PUT, "/users/billing", Map.of(
            "companyName", "Alice Conseil SASU",
            "legalForm", "SASU",
            "siret", "55210055400013",
            "address", "10 Rue de la Paix",
            "city", "Paris",
            "postalCode", "75002",
            "vatExempt", false,
            "vatNumber", "FR40552100554",
            "iban", "FR7630006000011234567890189",
            "bic", "AGRIFRPP"
        ), Map.class);
        assertThat(billing.getStatusCode()).isEqualTo(HttpStatus.OK);

        long clientId = createClient(alice, "Client Facturation");
        long contactId = createContact(alice, clientId, "claire.facture@example.com");

        // Create & issue invoice, then POST /invoices/{id}/email
        long invoiceId = idOf(call(alice, HttpMethod.POST, "/invoices", Map.of(
            "clientId", clientId,
            "title", "Prestation Java",
            "paymentTermDays", 30,
            "vatRate", 20,
            "language", "FR",
            "lines", List.of(Map.of("description", "Jours de développement", "quantity", 5, "unitPrice", 700, "vatRate", 20))
        ), Map.class));
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + invoiceId + "/issue", Map.of(), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);

        Map<String, Object> emailBody = Map.of(
            "contactId", contactId,
            "subject", "Facture du mois",
            "body", "Bonjour, veuillez trouver votre facture ci-jointe.",
            "copy", false
        );
        ResponseEntity<Map> invoiceEmail = call(alice, HttpMethod.POST, "/invoices/" + invoiceId + "/email", emailBody, Map.class);
        assertThat(invoiceEmail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(invoiceEmail.getBody()).containsKey("id");
        assertThat(call(bob, HttpMethod.POST, "/invoices/" + invoiceId + "/email", emailBody, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        // Create & send quote, then POST /quotes/{id}/email and POST /quotes/{id}/extend
        long quoteId = idOf(call(alice, HttpMethod.POST, "/quotes", Map.of(
            "clientId", clientId,
            "title", "Devis Architecture",
            "validityDays", 30,
            "vatRate", 20,
            "language", "FR",
            "lines", List.of(Map.of("description", "Audit", "quantity", 3, "unitPrice", 800, "vatRate", 20))
        ), Map.class));
        assertThat(call(alice, HttpMethod.POST, "/quotes/" + quoteId + "/send", Map.of(), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> quoteEmail = call(alice, HttpMethod.POST, "/quotes/" + quoteId + "/email", emailBody, Map.class);
        assertThat(quoteEmail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.POST, "/quotes/" + quoteId + "/email", emailBody, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<Map> extended = call(alice, HttpMethod.POST, "/quotes/" + quoteId + "/extend?validityDays=45", null, Map.class);
        assertThat(extended.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(extended.getBody().get("validUntil")).isNotNull();
        assertThat(call(bob, HttpMethod.POST, "/quotes/" + quoteId + "/extend?validityDays=45", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        // Configure vehicle horsepower for mileage expense & export CSV via GET /expenses/export/csv
        assertThat(call(alice, HttpMethod.PUT, "/users/preferences", Map.of("vehicleHorsepower", 5), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> expense = call(alice, HttpMethod.POST, "/expenses", Map.of(
            "spentOn", "2026-03-15",
            "category", "MILEAGE",
            "distanceKm", 42,
            "notes", "=SUM(A1:A2) Client visit"
        ), Map.class);
        assertThat(expense.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<byte[]> csv = call(alice, HttpMethod.GET, "/expenses/export/csv?year=2026&month=3&language=FR", null, byte[].class);
        assertThat(csv.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(csv.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE)).contains("text/csv");
        String csvText = new String(csv.getBody(), StandardCharsets.UTF_8);
        assertThat(csvText).contains("'=SUM(A1:A2)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void pipelineCrudAttachmentsNotesTemplatesSourcesAndBookingIcs() {
        long clientId = createClient(alice, "Acme Pipeline");
        long projectId = createProject(alice, clientId, "Architecte Cloud");

        // DELETE /interview-steps/{id}
        long stepId = idOf(call(alice, HttpMethod.POST, "/interview-steps", Map.of(
            "title", "Screening",
            "date", "2026-11-10T10:00:00",
            "status", "PLANNED",
            "projectId", projectId
        ), Map.class));
        assertThat(call(bob, HttpMethod.DELETE, "/interview-steps/" + stepId, null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.DELETE, "/interview-steps/" + stepId, null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);

        // PATCH /projects/attachments/{id}
        MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
        multipart.add("file", new ByteArrayResource(TINY_PNG) {
            @Override
            public String getFilename() {
                return "initial.png";
            }
        });
        HttpHeaders uploadHeaders = new HttpHeaders();
        uploadHeaders.setBearerAuth(alice.token());
        uploadHeaders.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<Map> uploaded = exchange("/projects/" + projectId + "/attachments", HttpMethod.POST,
            new HttpEntity<>(multipart, uploadHeaders), Map.class);
        assertThat(uploaded.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long attId = idOf(uploaded);

        ResponseEntity<Map> renamed = call(alice, HttpMethod.PATCH, "/projects/attachments/" + attId,
            Map.of("fileName", "renamed.png"), Map.class);
        assertThat(renamed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(renamed.getBody().get("fileName")).isEqualTo("renamed.png");
        assertThat(call(bob, HttpMethod.PATCH, "/projects/attachments/" + attId,
            Map.of("fileName", "stolen.png"), Map.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // PUT /projects/{projectId}/notes/{noteId} (+ 409 stale version check)
        ResponseEntity<Map> createdNote = call(alice, HttpMethod.POST, "/projects/" + projectId + "/notes",
            Map.of("content", "Initial journal entry"), Map.class);
        assertThat(createdNote.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long noteId = idOf(createdNote);
        Number noteVersion = (Number) createdNote.getBody().get("version");

        ResponseEntity<Map> updatedNote = call(alice, HttpMethod.PUT, "/projects/" + projectId + "/notes/" + noteId,
            Map.of("content", "Updated journal entry", "version", noteVersion), Map.class);
        assertThat(updatedNote.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updatedNote.getBody().get("content")).isEqualTo("Updated journal entry");

        ResponseEntity<Map> staleNote = call(alice, HttpMethod.PUT, "/projects/" + projectId + "/notes/" + noteId,
            Map.of("content", "Stale edit", "version", noteVersion), Map.class);
        assertThat(staleNote.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(bob, HttpMethod.PUT, "/projects/" + projectId + "/notes/" + noteId,
            Map.of("content", "Hijack"), Map.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // PUT /pipeline-templates/{id}
        long templateId = idOf(call(alice, HttpMethod.POST, "/pipeline-templates/steps", Map.of(
            "name", "Standard Tech",
            "steps", List.of(Map.of("title", "RH"), Map.of("title", "Tech"))
        ), Map.class));
        ResponseEntity<Map> updatedTpl = call(alice, HttpMethod.PUT, "/pipeline-templates/" + templateId, Map.of(
            "name", "Extended Tech",
            "steps", List.of(Map.of("title", "RH"), Map.of("title", "Tech"), Map.of("title", "CTO"))
        ), Map.class);
        assertThat(updatedTpl.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updatedTpl.getBody().get("name")).isEqualTo("Extended Tech");
        assertThat(call(bob, HttpMethod.PUT, "/pipeline-templates/" + templateId, Map.of(
            "name", "Hijack",
            "steps", List.of(Map.of("title", "X"))
        ), Map.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // PUT /sources/{id}
        long sourceId = idOf(call(alice, HttpMethod.POST, "/sources", Map.of(
            "name", "Source A",
            "type", "JOB_BOARD",
            "freelanceId", alice.freelanceId()
        ), Map.class));
        ResponseEntity<Map> updatedSource = call(alice, HttpMethod.PUT, "/sources/" + sourceId, Map.of(
            "name", "Source A Updated",
            "type", "REFERRAL",
            "freelanceId", alice.freelanceId()
        ), Map.class);
        assertThat(updatedSource.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updatedSource.getBody().get("name")).isEqualTo("Source A Updated");
        assertThat(call(bob, HttpMethod.PUT, "/sources/" + sourceId, Map.of(
            "name", "Hijack",
            "type", "JOB_BOARD",
            "freelanceId", bob.freelanceId()
        ), Map.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // GET /bookings/{id}/ics
        ResponseEntity<Map> bookingPage = call(alice, HttpMethod.PUT, "/users/booking-page", Map.of(
            "enabled", true,
            "title", "Appel découverte",
            "durationMinutes", 30,
            "bufferMinutes", 0,
            "minNoticeHours", 1,
            "maxDaysAhead", 30,
            "windows", List.of(Map.of("dayOfWeek", "MONDAY", "start", "09:00:00", "end", "18:00:00"))
        ), Map.class);
        assertThat(bookingPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        String slug = (String) bookingPage.getBody().get("slug");

        LocalDate nextMonday = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        ResponseEntity<Map> booked = exchange("/public/booking/" + slug, HttpMethod.POST, new HttpEntity<>(Map.of(
            "start", nextMonday + "T09:00:00Z",
            "name", "Jean Recruteur",
            "email", "jean@client.test",
            "company", "Client Test"
        )), Map.class);
        assertThat(booked.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<List> listedBookings = call(alice, HttpMethod.GET, "/bookings", null, List.class);
        long bookingId = ((Number) ((Map<String, Object>) listedBookings.getBody().getFirst()).get("id")).longValue();

        ResponseEntity<String> ics = call(alice, HttpMethod.GET, "/bookings/" + bookingId + "/ics", null, String.class);
        assertThat(ics.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ics.getBody()).contains("BEGIN:VCALENDAR", "BEGIN:VEVENT");
        assertThat(call(bob, HttpMethod.GET, "/bookings/" + bookingId + "/ics", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @SuppressWarnings("unchecked")
    void networkCommunityPinInvitationsListCancelPollRetractAndPreviewRefresh() {
        joinNetwork(alice, "p9a");
        joinNetwork(bob, "p9b");

        // Community pin & unpin
        ResponseEntity<Map> community = call(alice, HttpMethod.POST, "/network/communities", Map.of(
            "name", "Java France " + UUID.randomUUID().toString().substring(0, 5),
            "description", "Communauté Java",
            "privateCommunity", false
        ), Map.class);
        assertThat(community.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String slug = (String) community.getBody().get("slug");

        ResponseEntity<Map> commPost = call(alice, HttpMethod.POST, "/network/communities/" + slug + "/posts",
            new NetworkDtos.NewPost("Bienvenue dans la communauté Java"), Map.class);
        assertThat(commPost.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long commPostId = idOf(commPost);

        ResponseEntity<Map> pinned = call(alice, HttpMethod.PUT, "/network/communities/" + slug + "/pin/" + commPostId, null, Map.class);
        assertThat(pinned.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) pinned.getBody().get("pinnedPostId")).longValue()).isEqualTo(commPostId);
        assertThat(call(bob, HttpMethod.PUT, "/network/communities/" + slug + "/pin/" + commPostId, null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<Map> unpinned = call(alice, HttpMethod.DELETE, "/network/communities/" + slug + "/pin", null, Map.class);
        assertThat(unpinned.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(unpinned.getBody().get("pinnedPostId")).isNull();

        // Invitations list & cancel
        long clientId = createClient(alice, "Partner ESN");
        long contactId = createContact(alice, clientId, "peer.invite@example.com");
        ResponseEntity<Map> invited = call(alice, HttpMethod.POST, "/network/invitations/contacts/" + contactId, null, Map.class);
        assertThat(invited.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<List> invitations = call(alice, HttpMethod.GET, "/network/invitations", null, List.class);
        assertThat(invitations.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(invitations.getBody()).isNotEmpty();
        long inviteId = ((Number) ((Map<String, Object>) invitations.getBody().getFirst()).get("id")).longValue();

        assertThat(call(bob, HttpMethod.DELETE, "/network/invitations/" + inviteId, null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.DELETE, "/network/invitations/" + inviteId, null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);

        // Poll vote & retract (DELETE /network/posts/{id}/vote)
        NetworkDtos.NewPost pollReq = new NetworkDtos.NewPost(
            "Quel framework ?", NetworkPostKind.POLL, null, new NetworkDtos.NewPoll(List.of("Spring", "Quarkus"), 3), null);
        long pollPostId = idOf(call(alice, HttpMethod.POST, "/network/posts", pollReq, Map.class));
        assertThat(call(bob, HttpMethod.PUT, "/network/posts/" + pollPostId + "/vote?choice=0", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> retracted = call(bob, HttpMethod.DELETE, "/network/posts/" + pollPostId + "/vote", null, Map.class);
        assertThat(retracted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map<String, Object>) retracted.getBody().get("poll")).get("myChoice")).isNull();

        // Preview refresh (POST /network/posts/{id}/preview/refresh)
        long plainPostId = idOf(call(alice, HttpMethod.POST, "/network/posts",
            new NetworkDtos.NewPost("Post sans lien externe"), Map.class));
        ResponseEntity<Map> refreshed = call(alice, HttpMethod.POST, "/network/posts/" + plainPostId + "/preview/refresh", null, Map.class);
        assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.POST, "/network/posts/" + plainPostId + "/preview/refresh", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @SuppressWarnings("unchecked")
    void securitySettingsBulkCancelScheduledInboxDisableAndPushSubscriptions() {
        // GET /users/security
        ResponseEntity<Map> security = call(alice, HttpMethod.GET, "/users/security", null, Map.class);
        assertThat(security.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(security.getBody()).containsKey("twoFactorEnabled");

        // DELETE /contacts/emails/scheduled (bulk cancel)
        long clientId = createClient(alice, "Bulk Client");
        long contactId = createContact(alice, clientId, "bulk.contact@example.com");
        ResponseEntity<List> scheduled = call(alice, HttpMethod.POST, "/contacts/emails/scheduled", Map.of(
            "emails", List.of(Map.of(
                "contactId", contactId,
                "subject", "Disponibilité",
                "body", "Bonjour, je suis disponible bientôt."
            )),
            "dossier", false,
            "language", "FR",
            "days", 3,
            "dailyMax", 5
        ), List.class);
        assertThat(scheduled.getStatusCode()).isEqualTo(HttpStatus.OK);
        long scheduledId = ((Number) ((Map<String, Object>) scheduled.getBody().getFirst()).get("id")).longValue();

        ResponseEntity<Map> bobBulk = call(bob, HttpMethod.DELETE, "/contacts/emails/scheduled?ids=" + scheduledId, null, Map.class);
        assertThat(bobBulk.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bobBulk.getBody().get("cancelled")).isEqualTo(0);

        ResponseEntity<Map> aliceBulk = call(alice, HttpMethod.DELETE, "/contacts/emails/scheduled?ids=" + scheduledId, null, Map.class);
        assertThat(aliceBulk.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(aliceBulk.getBody().get("cancelled")).isEqualTo(1);

        // DELETE /ai/inbox-watcher/address
        ResponseEntity<Map> renewed = call(alice, HttpMethod.POST, "/ai/inbox-watcher/address", null, Map.class);
        assertThat(renewed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(renewed.getBody().get("address")).isNotNull();
        ResponseEntity<Map> disabled = call(alice, HttpMethod.DELETE, "/ai/inbox-watcher/address", null, Map.class);
        assertThat(disabled.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(disabled.getBody().get("address")).isNull();

        // GET /push/subscriptions & DELETE /push/subscriptions/{id}
        String endpoint = "https://fcm.googleapis.com/fcm/send/pass9-" + UUID.randomUUID();
        ResponseEntity<Void> subscribed = call(alice, HttpMethod.POST, "/push/subscriptions", Map.of(
            "endpoint", endpoint,
            "keys", Map.of(
                "p256dh", "BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA_0QTpQtUbVlUls0VJXg7A8u-Ts1XbjhazAkj7I99e8QcYP7DkM",
                "auth", "tBHItJI5svbpez7KI4CCXg"
            )
        ), Void.class);
        assertThat(subscribed.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<List> subs = call(alice, HttpMethod.GET, "/push/subscriptions", null, List.class);
        assertThat(subs.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(subs.getBody()).isNotEmpty();
        long subId = ((Number) ((Map<String, Object>) subs.getBody().getFirst()).get("id")).longValue();

        assertThat(call(bob, HttpMethod.DELETE, "/push/subscriptions/" + subId, null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.DELETE, "/push/subscriptions/" + subId, null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void publicBrowserHeaderUnsubscribeEndpoints() {
        User aliceUser = users.findByEmail(aliceEmail).orElseThrow();
        String msgToken = "p9-msg-" + UUID.randomUUID();
        String digestToken = "p9-dig-" + UUID.randomUUID();
        aliceUser.setMessageEmailToken(msgToken);
        aliceUser.setWeeklyDigestToken(digestToken);
        users.saveAndFlush(aliceUser);

        assertUnsubscribed("/public/network-messages/unsubscribe", "/public/network-messages/status", msgToken);
        assertUnsubscribed("/public/network-notifications/unsubscribe", "/public/network-notifications/status", msgToken);
        assertUnsubscribed("/public/weekly-digest/unsubscribe", "/public/weekly-digest/status", digestToken);

        // Unknown token returns 404 cleanly
        HttpHeaders badHeaders = new HttpHeaders();
        badHeaders.set("X-Email-Token", "unknown-token-pass9");
        assertThat(exchange("/public/weekly-digest/unsubscribe", HttpMethod.POST, new HttpEntity<>(badHeaders), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @SuppressWarnings("unchecked")
    private void assertUnsubscribed(String unsubscribePath, String statusPath, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Email-Token", token);
        ResponseEntity<Map> resp = exchange(unsubscribePath, HttpMethod.POST, new HttpEntity<>(headers), Map.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getBody()).containsEntry("subscribed", false);
        ResponseEntity<Map> status = exchange(statusPath, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        assertThat(status.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(status.getBody()).containsEntry("subscribed", false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminAiSpendAndOfferSitesWithRbac() {
        // Non-admin rejected with 403
        assertThat(call(alice, HttpMethod.GET, "/admin/ai-spend", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(alice, HttpMethod.GET, "/admin/offer-sites", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);

        // Configured admin receives structured payloads
        Account admin = registerAs(ADMIN_EMAIL);
        ResponseEntity<Map> aiSpend = call(admin, HttpMethod.GET, "/admin/ai-spend", null, Map.class);
        assertThat(aiSpend.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(aiSpend.getBody()).containsKeys("month", "totalCostMicros", "byFeature");

        ResponseEntity<Map> offerSites = call(admin, HttpMethod.GET, "/admin/offer-sites", null, Map.class);
        assertThat(offerSites.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(offerSites.getBody()).isNotNull();
    }
}
