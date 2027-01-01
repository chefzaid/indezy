package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.model.AccountSession;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.NetworkInvitation;
import dev.swirlit.indezy.model.ProjectReferral;
import dev.swirlit.indezy.model.ProjectSubcontractor;
import dev.swirlit.indezy.model.ScheduledContactEmail;
import dev.swirlit.indezy.model.SupportRequest;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.Webhook;
import dev.swirlit.indezy.model.WebhookDelivery;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ReferralDirection;
import dev.swirlit.indezy.model.enums.ReferralStatus;
import dev.swirlit.indezy.model.enums.SignInMethod;
import dev.swirlit.indezy.model.enums.WebhookDeliveryStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.AccountSessionRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.ProjectReferralRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.SupportRequestRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.repository.WebhookDeliveryRepository;
import dev.swirlit.indezy.repository.WebhookRepository;
import dev.swirlit.indezy.service.ContactRetentionService;
import dev.swirlit.indezy.service.NetworkInvitationService;
import dev.swirlit.indezy.service.account.AccountPurge;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pass 16 HTTP integration suite verifying GDPR referrals/unlinked-subcontractors/bounce-diagnostics scrubbing,
 * user data export completeness (visitor support requests, retained revoked sessions, scheduled email bodies),
 * invitee {@code network_invitations.email_hash} purge in {@link AccountPurge}, optimistic locking across all 7
 * newly versioned Pass 16 mutations, and Pass 16 compact-constructor Bean Validation bounds.
 */
class Pass16FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private ProjectReferralRepository referrals;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ProjectSubcontractorRepository subcontractors;

    @Autowired
    private ContactRepository contacts;

    @Autowired
    private SupportRequestRepository supportRequests;

    @Autowired
    private AccountSessionRepository sessions;

    @Autowired
    private ScheduledContactEmailRepository scheduledEmails;

    @Autowired
    private NetworkInvitationRepository invitations;

    @Autowired
    private BookingRepository bookings;

    @Autowired
    private WebhookRepository webhooks;

    @Autowired
    private WebhookDeliveryRepository deliveries;

    @Autowired
    private UserRepository users;

    @Autowired
    private AccountPurge accountPurge;

    @Autowired
    private AdminService adminService;

    @Autowired
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    private static long versionOf(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Object v = response.getBody().get("version");
        assertThat(v).isInstanceOf(Number.class);
        return ((Number) v).longValue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void gdprExportErasureAndRetentionCoverReferralsUnlinkedSubcontractorsAndBounceDiagnostics() {
        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Referral Client", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        ResponseEntity<Map> project = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Referral Mission", "status", "WON", "dailyRate", 750, "clientId", clientId, "freelanceId", alice.freelanceId()),
            Map.class);
        long projectId = idOf(project);

        ResponseEntity<Map> contactRes = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Nadia", "lastName", "Referrer", "email", "nadia.referrer@gdpr16.test",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long contactId = idOf(contactRes);

        ProjectReferral referral = new ProjectReferral();
        referral.setProjectId(projectId);
        referral.setReferrer("Nadia Referrer");
        referral.setDirection(ReferralDirection.I_RECEIVE);
        referral.setStatus(ReferralStatus.PROMISED);
        referral.setNote("Introduced by Nadia");
        ProjectReferral savedReferral = referrals.saveAndFlush(referral);

        // Unlinked subcontractor (contactId == null) matched solely by partnerName
        ProjectSubcontractor sub = new ProjectSubcontractor();
        sub.setProject(projects.findById(projectId).orElseThrow());
        sub.setFreelanceId(alice.freelanceId());
        sub.setPartnerName("nadia referrer");
        sub.setRole("Partner Dev");
        sub.setNotes("Direct subcontracting note");
        ProjectSubcontractor savedSub = subcontractors.saveAndFlush(sub);

        // 1) GDPR export surfaces both referral and unlinked subcontractor
        ResponseEntity<Map> exported = call(alice, HttpMethod.GET, "/contacts/" + contactId + "/personal-data", null, Map.class);
        assertThat(exported.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) exported.getBody().get("referrals")).hasSize(1);
        assertThat((List<?>) exported.getBody().get("subcontracting")).hasSize(1);

        // 2) GDPR erasure scrubs referral & unlinked subcontractor
        ResponseEntity<Void> erased = call(alice, HttpMethod.POST, "/contacts/" + contactId + "/erase", null, Void.class);
        assertThat(erased.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        ProjectReferral reloadedRef = referrals.findById(savedReferral.getId()).orElseThrow();
        assertThat(reloadedRef.getReferrer()).isEqualTo(ContactRetentionService.PLACEHOLDER);
        assertThat(reloadedRef.getNote()).isNull();
        ProjectSubcontractor reloadedSub = subcontractors.findById(savedSub.getId()).orElseThrow();
        assertThat(reloadedSub.getPartnerName()).isEqualTo(ContactRetentionService.PLACEHOLDER);
        assertThat(reloadedSub.getNotes()).isNull();

        // 3) ContactRepository.anonymize clears email bounce diagnostics
        ResponseEntity<Map> bounceContactRes = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Bounced", "lastName", "User", "email", "bounced@gdpr16.test",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long bounceContactId = idOf(bounceContactRes);
        Contact bounceContact = contacts.findById(bounceContactId).orElseThrow();
        bounceContact.setEmailBounceReason("550 User bounced@gdpr16.test unknown");
        bounceContact.setEmailBouncedAt(LocalDateTime.now());
        bounceContact.setEmailComplainedAt(LocalDateTime.now());
        contacts.saveAndFlush(bounceContact);

        transactionTemplate.execute(status -> {
            contacts.anonymize(List.of(bounceContactId), ContactRetentionService.PLACEHOLDER, LocalDateTime.now());
            return null;
        });
        Contact anonymized = contacts.findById(bounceContactId).orElseThrow();
        assertThat(anonymized.getEmailBounceReason()).isNull();
        assertThat(anonymized.getEmailBouncedAt()).isNull();
        assertThat(anonymized.getEmailComplainedAt()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void accountExportIncludesVisitorSupportRetainedSessionsAndScheduledBodyAndPurgeRemovesInviteeHash() {
        Account temp = registerAs("temp.p16@example.test");
        ResponseEntity<Map> profile = call(temp, HttpMethod.GET, "/users/profile", null, Map.class);
        long tempUserId = ((Number) profile.getBody().get("id")).longValue();

        // Anonymous visitor support ticket filed with temp's email
        SupportRequest visitor = new SupportRequest();
        visitor.setUserId(null);
        visitor.setVisitorEmail("TEMP.P16@EXAMPLE.TEST");
        visitor.setVisitorLanguage(DocumentLanguage.EN);
        visitor.setKind(SupportRequest.Kind.QUESTION);
        visitor.setSubject("Pre-signup question");
        visitor.setDescription("Visitor body");
        supportRequests.saveAndFlush(visitor);

        // Revoked session retained for 30 days
        AccountSession revoked = new AccountSession();
        revoked.setUserId(tempUserId);
        revoked.setSessionKey(UUID.randomUUID().toString());
        revoked.setMethod(SignInMethod.PASSWORD);
        revoked.setDevice("Old Laptop");
        revoked.setLastSeenAt(LocalDateTime.now().minusDays(2));
        revoked.setExpiresAt(LocalDateTime.now().plusDays(1));
        revoked.setRevokedAt(LocalDateTime.now().minusDays(1));
        sessions.saveAndFlush(revoked);

        // Scheduled email with body text
        ResponseEntity<Map> client = call(temp, HttpMethod.POST, "/clients",
            Map.of("companyName", "Export Co", "city", "Paris", "isFinal", true, "freelanceId", temp.freelanceId()), Map.class);
        ResponseEntity<Map> contact = call(temp, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Sam", "lastName", "Export", "email", "sam@export.test",
                "clientId", idOf(client), "freelanceId", temp.freelanceId()), Map.class);
        ScheduledContactEmail scheduled = new ScheduledContactEmail();
        scheduled.setFreelanceId(temp.freelanceId());
        scheduled.setUserId(tempUserId);
        scheduled.setContact(contacts.findById(idOf(contact)).orElseThrow());
        scheduled.setSubject("Scheduled Export Subject");
        scheduled.setBody("Full authored email body text");
        scheduled.setDossier(false);
        scheduled.setLanguage(DocumentLanguage.EN);
        scheduled.setSendAt(Instant.now().plusSeconds(3600));
        scheduledEmails.saveAndFlush(scheduled);

        // Export includes visitor ticket, revoked session, and scheduled email body
        ResponseEntity<String> exportRes = call(temp, HttpMethod.GET, "/users/export", null, String.class);
        assertThat(exportRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> exportBody = tools.jackson.databind.json.JsonMapper.builder().build()
            .readValue(exportRes.getBody(), Map.class);
        List<Map<String, Object>> supportList = (List<Map<String, Object>>) exportBody.get("supportRequests");
        assertThat(supportList).anySatisfy(r -> assertThat(r.get("subject")).isEqualTo("Pre-signup question"));
        List<Map<String, Object>> sessionList = (List<Map<String, Object>>) exportBody.get("sessions");
        assertThat(sessionList).anySatisfy(s -> {
            assertThat(s.get("device")).isEqualTo("Old Laptop");
            assertThat(s.get("revokedAt")).isNotNull();
        });
        List<Map<String, Object>> schedList = (List<Map<String, Object>>) exportBody.get("scheduledEmails");
        assertThat(schedList).anySatisfy(e -> assertThat(e.get("body")).isEqualTo("Full authored email body text"));

        // Invitee NetworkInvitation created by another user (alice) pointing to temp's email hash
        ResponseEntity<Map> aliceProfile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class);
        long aliceUserId = ((Number) aliceProfile.getBody().get("id")).longValue();
        NetworkInvitation invite = new NetworkInvitation();
        invite.setInviterId(aliceUserId);
        invite.setEmailHash(NetworkInvitationService.hash("temp.p16@example.test"));
        invite.setToken("p16-invitee-tok-1");
        NetworkInvitation savedInvite = invitations.saveAndFlush(invite);

        accountPurge.purge(tempUserId);
        assertThat(invitations.findById(savedInvite.getId())).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void pass16VersionedEndpointsAndCompactConstructorValidationEnforce409And400() {
        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Lock16 Co", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        ResponseEntity<Map> contact = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Val", "lastName", "Idator", "email", "val@lock16.test",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long contactId = idOf(contact);
        ResponseEntity<Map> project = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Lock16 Mission", "status", "WON", "dailyRate", 800, "clientId", clientId, "freelanceId", alice.freelanceId()),
            Map.class);
        long projectId = idOf(project);
        long projectVersion = versionOf(project);

        // 1) ActivityReport.setValidator: stale version -> 409, matching version -> 200
        Map<String, Object> staleVal = new HashMap<>();
        staleVal.put("contactId", contactId);
        staleVal.put("version", projectVersion + 99);
        assertThat(call(alice, HttpMethod.PUT, "/projects/" + projectId + "/activity-reports/2026/10/validator", staleVal, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        staleVal.put("version", projectVersion);
        assertThat(call(alice, HttpMethod.PUT, "/projects/" + projectId + "/activity-reports/2026/10/validator", staleVal, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);

        // 2) ContactInteraction.sortAnswer: stale version -> 409, matching version -> 200
        ResponseEntity<Map> interaction = call(alice, HttpMethod.POST, "/contacts/" + contactId + "/interactions",
            Map.of("occurredOn", LocalDate.of(2026, 10, 5).toString(), "channel", "EMAIL", "direction", "INCOMING", "summary", "Not now"),
            Map.class);
        long interactionId = idOf(interaction);
        long interactionVersion = versionOf(interaction);
        assertThat(call(alice, HttpMethod.PUT, "/contacts/" + contactId + "/interactions/" + interactionId + "/answer",
            Map.of("replyKind", "NOT_NOW", "version", interactionVersion + 99), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/contacts/" + contactId + "/interactions/" + interactionId + "/answer",
            Map.of("replyKind", "NOT_NOW", "version", interactionVersion), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);

        // 3) Booking.convertToCrm: stale version -> 409, matching version -> 200
        Booking booking = new Booking();
        booking.setFreelanceId(alice.freelanceId());
        booking.setStartsAt(Instant.now().plusSeconds(7200));
        booking.setEndsAt(Instant.now().plusSeconds(9000));
        booking.setName("Recruiter Lock16");
        booking.setEmail("recruiter@lock16.test");
        booking.setCompany("RecruitCo");
        Booking savedBooking = bookings.saveAndFlush(booking);
        assertThat(call(alice, HttpMethod.POST, "/bookings/" + savedBooking.getId() + "/convert",
            Map.of("createProject", false, "version", savedBooking.getVersion() + 99), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/bookings/" + savedBooking.getId() + "/convert",
            Map.of("createProject", false, "version", savedBooking.getVersion()), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);

        // 4) ContactEmailSchedule.retryFailed: stale version -> 409, matching version -> 200
        ResponseEntity<Map> aliceProfile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class);
        long aliceUserId = ((Number) aliceProfile.getBody().get("id")).longValue();
        ScheduledContactEmail failedEmail = new ScheduledContactEmail();
        failedEmail.setFreelanceId(alice.freelanceId());
        failedEmail.setUserId(aliceUserId);
        failedEmail.setContact(contacts.findById(contactId).orElseThrow());
        failedEmail.setSubject("Failed Email");
        failedEmail.setBody("Body");
        failedEmail.setDossier(false);
        failedEmail.setLanguage(DocumentLanguage.EN);
        failedEmail.setSendAt(Instant.now().minusSeconds(60));
        failedEmail.setFailedAt(Instant.now());
        failedEmail.setLastError("SMTP error");
        ScheduledContactEmail savedFailed = scheduledEmails.saveAndFlush(failedEmail);
        assertThat(call(alice, HttpMethod.POST,
            "/contacts/emails/scheduled/" + savedFailed.getId() + "/retry?version=" + (savedFailed.getVersion() + 99),
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST,
            "/contacts/emails/scheduled/" + savedFailed.getId() + "/retry?version=" + savedFailed.getVersion(),
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 5) Webhook.retryDelivery: stale version -> 409, matching version -> 202
        Webhook hook = new Webhook();
        hook.setFreelanceId(alice.freelanceId());
        hook.setUrl("https://hooks.example.com/p16");
        hook.setSecret("secret16");
        hook.setEvents(Set.of(WebhookEvent.INVOICE_PAID));
        Webhook savedHook = webhooks.saveAndFlush(hook);
        WebhookDelivery delivery = new WebhookDelivery();
        delivery.setWebhookId(savedHook.getId());
        delivery.setEvent(WebhookEvent.INVOICE_PAID);
        delivery.setStatus(WebhookDeliveryStatus.FAILED);
        delivery.setAttempts(3);
        delivery.setNextAttemptAt(Instant.now());
        delivery.setPayload("{}");
        WebhookDelivery savedDelivery = deliveries.saveAndFlush(delivery);
        assertThat(call(alice, HttpMethod.POST,
            "/users/webhooks/" + savedHook.getId() + "/deliveries/" + savedDelivery.getId() + "/retry?version=" + (savedDelivery.getVersion() + 99),
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST,
            "/users/webhooks/" + savedHook.getId() + "/deliveries/" + savedDelivery.getId() + "/retry?version=" + savedDelivery.getVersion(),
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        // 6) AdminService optimistic lock check on User.@Version
        User bobUser = users.findByEmail(bobEmail).orElseThrow();
        assertThatThrownBy(() -> adminService.forceSignOut(aliceUserId, bobUser.getId(), bobUser.getVersion() + 99))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(adminService.forceSignOut(aliceUserId, bobUser.getId(), bobUser.getVersion()).version())
            .isEqualTo(bobUser.getVersion());

        // 7) Bean Validation on compact-constructor records with [null] returns clean 400 (not 500 NPE)
        Map<String, Object> nullScopeToken = new HashMap<>();
        nullScopeToken.put("name", "Bad Token");
        nullScopeToken.put("scopes", java.util.Arrays.asList((Object) null));
        assertThat(call(alice, HttpMethod.POST, "/users/api-tokens", nullScopeToken, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
