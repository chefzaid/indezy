package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.ContactRetentionService;
import dev.swirlit.indezy.service.account.AccountPurge;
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

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Pass 11 HTTP integration suite verifying GDPR booking PII anonymization on contact erase,
 * unreferenced billing logo blob reclamation, optimistic locking on {@code Project.updateStatus},
 * {@code CvProfile}, {@code PublicProfile}, and {@code UserPreferences}, flushed {@code @Version}
 * on {@code NetworkPoll.closeEarly}, and group ownership transfer during {@code AccountPurge}.
 */
@TestPropertySource(properties = {
    "indezy.mail.resend-api-key=re_test_pass11",
    "indezy.mail.from=noreply@indezy.test"
})
class Pass11FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    private static final NetworkDtos.Fields ALL_FIELDS = new NetworkDtos.Fields(true, true, true, true, true, true, false);

    @MockitoBean
    private ResendMailer mailer;

    @Autowired
    private BookingRepository bookings;

    @Autowired
    private DocumentLogoRepository logos;

    @Autowired
    private NetworkConversationRepository conversations;

    @Autowired
    private UserRepository users;

    @Autowired
    private AccountPurge accountPurge;

    @BeforeEach
    void configureMailer() throws Exception {
        when(mailer.configured()).thenReturn(true);
        when(mailer.send(any())).thenReturn("resend-id-pass11");
    }

    private String joinNetwork(Account account, String prefix) {
        String handle = prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ResponseEntity<Map> resp = call(account, HttpMethod.PUT, "/network/membership",
            new NetworkDtos.Join(handle, ALL_FIELDS, null), Map.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return handle;
    }

    private static long versionOf(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Object v = response.getBody().get("version");
        assertThat(v).isInstanceOf(Number.class);
        return ((Number) v).longValue();
    }

    private static byte[] samplePng() throws Exception {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @Test
    @SuppressWarnings("unchecked")
    void gdprContactEraseAnonymizesLinkedBookingsAndBillingLogoReclaimsOrphanBlobs() throws Exception {
        // 1) GDPR right-to-erasure anonymizes booking PII before detaching contact_id
        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "GDPR Corp", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        ResponseEntity<Map> contact = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Claire", "lastName", "Dupont", "email", "claire@gdpr.test",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long contactId = idOf(contact);

        Booking booking = new Booking();
        booking.setFreelanceId(alice.freelanceId());
        booking.setContactId(contactId);
        booking.setName("Claire Dupont");
        booking.setEmail("claire@gdpr.test");
        booking.setPhone("+33601020304");
        booking.setCompany("GDPR Corp");
        booking.setMessage("Secret interview details");
        booking.setStartsAt(Instant.now().plus(2, ChronoUnit.DAYS));
        booking.setEndsAt(Instant.now().plus(2, ChronoUnit.DAYS).plus(30, ChronoUnit.MINUTES));
        Booking savedBooking = bookings.saveAndFlush(booking);

        ResponseEntity<Void> erased = call(alice, HttpMethod.POST, "/contacts/" + contactId + "/erase", null, Void.class);
        assertThat(erased.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        Booking afterErase = bookings.findById(savedBooking.getId()).orElseThrow();
        assertThat(afterErase.getContactId()).isNull();
        assertThat(afterErase.getName()).isEqualTo(ContactRetentionService.PLACEHOLDER);
        assertThat(afterErase.getEmail()).isEmpty();
        assertThat(afterErase.getPhone()).isNull();
        assertThat(afterErase.getCompany()).isNull();
        assertThat(afterErase.getMessage()).isNull();

        // 2) Replacing & removing an unreferenced billing logo reclaims the orphan blob row
        byte[] png = samplePng();
        Long firstLogoId = uploadLogo(alice, png);
        assertThat(logos.findById(firstLogoId)).isPresent();
        Long secondLogoId = uploadLogo(alice, png);
        assertThat(secondLogoId).isNotEqualTo(firstLogoId);
        assertThat(logos.findById(firstLogoId)).isEmpty();
        assertThat(logos.findById(secondLogoId)).isPresent();

        ResponseEntity<Map> removed = call(alice, HttpMethod.DELETE, "/users/billing/logo", null, Map.class);
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(logos.findById(secondLogoId)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void projectStatusCvProfileUserPreferencesPollCloseAndPurgeGroupOwnership() {
        // 1) PATCH /projects/{id}/status enforces optional @Version
        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Lock Client", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        ResponseEntity<Map> createdProject = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Principal Java", "status", "CONTACT", "dailyRate", 750,
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long projectId = idOf(createdProject);
        long projV0 = versionOf(createdProject);

        ResponseEntity<Map> moved = call(alice, HttpMethod.PATCH,
            "/projects/" + projectId + "/status?status=INTERVIEW&version=" + projV0, null, Map.class);
        assertThat(moved.getStatusCode()).isEqualTo(HttpStatus.OK);
        long projV1 = versionOf(moved);
        assertThat(projV1).isGreaterThan(projV0);

        ResponseEntity<Map> staleMove = call(alice, HttpMethod.PATCH,
            "/projects/" + projectId + "/status?status=OFFER&version=" + projV0, null, Map.class);
        assertThat(staleMove.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 2) CvProfile archive enforces optional @Version
        ResponseEntity<Map> cv1 = call(alice, HttpMethod.POST, "/users/cv-profiles",
            Map.of("name", "Backend Java", "language", "FR"), Map.class);
        long cv1Id = idOf(cv1);
        long cv1V0 = versionOf(cv1);
        ResponseEntity<Map> archived = call(alice, HttpMethod.PUT, "/users/cv-profiles/" + cv1Id + "/archived",
            Map.of("archived", true, "version", cv1V0), Map.class);
        assertThat(archived.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(versionOf(archived)).isGreaterThan(cv1V0);
        ResponseEntity<Map> staleUnarchive = call(alice, HttpMethod.PUT, "/users/cv-profiles/" + cv1Id + "/archived",
            Map.of("archived", false, "version", cv1V0), Map.class);
        assertThat(staleUnarchive.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 3) UserPreferences & PublicProfile expose & enforce @Version
        ResponseEntity<Map> prefs0 = call(alice, HttpMethod.GET, "/users/preferences", null, Map.class);
        long userV0 = versionOf(prefs0);
        ResponseEntity<Map> prefs1 = call(alice, HttpMethod.PUT, "/users/preferences",
            Map.of("theme", "dark", "version", userV0), Map.class);
        assertThat(prefs1.getStatusCode()).isEqualTo(HttpStatus.OK);
        long userV1 = versionOf(prefs1);
        assertThat(userV1).isGreaterThan(userV0);
        ResponseEntity<Map> stalePrefs = call(alice, HttpMethod.PUT, "/users/preferences",
            Map.of("theme", "light", "version", userV0), Map.class);
        assertThat(stalePrefs.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 4) NetworkPoll closeEarly flushes @Version before returning DTO
        joinNetwork(alice, "p11a");
        String bobHandle = joinNetwork(bob, "p11b");
        String charlieEmail = "p11c-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
        Account charlie = registerAs(charlieEmail);
        String charlieHandle = joinNetwork(charlie, "p11c");
        long bobUserId = users.findByEmail(bobEmail).orElseThrow().getId();
        long charlieUserId = users.findByEmail(charlieEmail).orElseThrow().getId();
        assertThat(call(bob, HttpMethod.PUT, "/network/members/" + charlieHandle + "/follow", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> poll = call(alice, HttpMethod.POST, "/network/posts",
            Map.of("text", "Best framework?", "kind", "POLL",
                "poll", Map.of("choices", List.of("Spring", "Quarkus"), "days", 3)), Map.class);
        assertThat(poll.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long pollId = idOf(poll);
        long pollV0 = versionOf(poll);
        ResponseEntity<Map> closedPoll = call(alice, HttpMethod.POST, "/network/posts/" + pollId + "/poll/close", null, Map.class);
        assertThat(closedPoll.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(versionOf(closedPoll)).isGreaterThan(pollV0);

        // 5) AccountPurge transfers surviving group conversation ownership to earliest remaining member
        ResponseEntity<Map> group = call(charlie, HttpMethod.POST, "/network/groups",
            Map.of("title", "Pass11 Survivors", "handles", List.of(bobHandle)), Map.class);
        assertThat(group.getStatusCode().is2xxSuccessful()).isTrue();
        long groupId = ((Number) group.getBody().get("id")).longValue();
        assertThat(conversations.findById(groupId).orElseThrow().getCreatedBy()).isEqualTo(charlieUserId);

        accountPurge.purge(charlieUserId);
        assertThat(conversations.findById(groupId).orElseThrow().getCreatedBy()).isEqualTo(bobUserId);
    }

    @SuppressWarnings("unchecked")
    private Long uploadLogo(Account account, byte[] png) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(account.token());
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(png) {
            @Override
            public String getFilename() {
                return "logo.png";
            }
        });
        ResponseEntity<Map> response = exchange(
            "/users/billing/logo", HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return ((Number) response.getBody().get("logoId")).longValue();
    }
}
