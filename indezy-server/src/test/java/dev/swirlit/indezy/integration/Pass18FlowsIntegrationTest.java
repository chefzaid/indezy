package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.InboxEmail;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.enums.InboxEmailAction;
import dev.swirlit.indezy.model.enums.InboxEmailKind;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import dev.swirlit.indezy.service.ContactRetentionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 18 HTTP integration suite verifying name-matched {@link Booking} GDPR export/erasure (with {@code name}/{@code email}),
 * dormant anonymization clearing {@code Testimonial.tokenHash}/{@code contactId}, {@code InboxEmail.contactId}, and
 * {@code Project} CRA validators, Pass 18 {@code @Version} 409 conflicts and {@code NetworkDtos.Comment.version}, and
 * {@code @Validated}/{@code @Size} 400 bounds on controllers.
 */
class Pass18FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private BookingRepository bookings;

    @Autowired
    private TestimonialRepository testimonials;

    @Autowired
    private InboxEmailRepository inboxEmails;

    @Autowired
    private ContactRepository contacts;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void gdprCoversNameMatchedBookingsTestimonialTokensInboxContactIdAndProjectValidators() {
        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Pass18 GDPR Co", "city", "Lyon", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        ResponseEntity<Map> contactRes = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Marc", "lastName", "Moreau18", "email", "marc.moreau18@gdpr.test",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long contactId = idOf(contactRes);

        // Unlinked booking matched ONLY by visitor name (different email)
        Booking nameOnlyBooking = new Booking();
        nameOnlyBooking.setFreelanceId(alice.freelanceId());
        nameOnlyBooking.setName("Marc Moreau18");
        nameOnlyBooking.setEmail("different-address@other.test");
        nameOnlyBooking.setPhone("+33699887766");
        nameOnlyBooking.setCompany("Pass18 GDPR Co");
        nameOnlyBooking.setCancelToken("cancel-p18-" + System.nanoTime());
        nameOnlyBooking.setStartsAt(Instant.now().plusSeconds(3600));
        nameOnlyBooking.setEndsAt(Instant.now().plusSeconds(5400));
        Booking savedBooking = bookings.saveAndFlush(nameOnlyBooking);

        // Art. 15 personal-data export must include name-matched booking with name, email, and phone
        ResponseEntity<Map> personalData = call(alice, HttpMethod.GET, "/contacts/" + contactId + "/personal-data", null, Map.class);
        assertThat(personalData.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> exportedBookings = (List<Map<String, Object>>) personalData.getBody().get("bookings");
        assertThat(exportedBookings).hasSize(1);
        assertThat(exportedBookings.getFirst().get("name")).isEqualTo("Marc Moreau18");
        assertThat(exportedBookings.getFirst().get("email")).isEqualTo("different-address@other.test");
        assertThat(exportedBookings.getFirst().get("phone")).isEqualTo("+33699887766");

        // Linked testimonial with pending tokenHash & inbox email matched by sender
        Testimonial testimonial = new Testimonial();
        testimonial.setFreelanceId(alice.freelanceId());
        testimonial.setContactId(contactId);
        testimonial.setRecipientName("Marc Moreau18");
        testimonial.setRecipientEmail("marc.moreau18@gdpr.test");
        testimonial.setTokenHash("hash-p18-" + System.nanoTime());
        testimonial.setExpiresAt(Instant.now().plusSeconds(3600));
        testimonial.setStatus(TestimonialStatus.REQUESTED);
        Testimonial savedTestimonial = testimonials.saveAndFlush(testimonial);

        InboxEmail inbox = new InboxEmail();
        inbox.setFreelanceId(alice.freelanceId());
        inbox.setContactId(contactId);
        inbox.setEmailId("inbox-p18-" + System.nanoTime());
        inbox.setSender("marc.moreau18@gdpr.test");
        inbox.setSubject("Follow-up");
        inbox.setKind(InboxEmailKind.OTHER);
        inbox.setAction(InboxEmailAction.NONE);
        InboxEmail savedInbox = inboxEmails.saveAndFlush(inbox);

        // Dormant anonymization queries must clear Testimonial.tokenHash + contactId and InboxEmail.contactId
        transactionTemplate.executeWithoutResult(status -> {
            testimonials.anonymizeContacts(List.of(contactId), ContactRetentionService.PLACEHOLDER);
            inboxEmails.anonymizeBySenders(alice.freelanceId(), List.of("marc.moreau18@gdpr.test"));
        });
        Testimonial anonymizedTestimonial = testimonials.findById(savedTestimonial.getId()).orElseThrow();
        assertThat(anonymizedTestimonial.getTokenHash()).isNull();
        assertThat(anonymizedTestimonial.getContactId()).isNull();
        assertThat(anonymizedTestimonial.getStatus()).isEqualTo(TestimonialStatus.HIDDEN);

        InboxEmail anonymizedInbox = inboxEmails.findById(savedInbox.getId()).orElseThrow();
        assertThat(anonymizedInbox.getContactId()).isNull();
        assertThat(anonymizedInbox.getSender()).isNull();

        // Project CRA validator cleanup query works cleanly for dormant contact list
        ResponseEntity<Map> projectRes = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Pass18 Validator Mission", "status", "WON", "dailyRate", 650,
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long projectId = idOf(projectRes);
        transactionTemplate.executeWithoutResult(status -> {
            Project p = projects.findById(projectId).orElseThrow();
            Contact c = contacts.findById(contactId).orElseThrow();
            p.setActivityValidator(c);
            p.setSecondaryActivityValidator(c);
            projects.saveAndFlush(p);
            projects.clearActivityValidator(List.of(contactId));
            projects.clearSecondaryActivityValidator(List.of(contactId));
        });
        Project clearedProject = projects.findById(projectId).orElseThrow();
        assertThat(clearedProject.getActivityValidator()).isNull();
        assertThat(clearedProject.getSecondaryActivityValidator()).isNull();

        // Art. 17 erase scrubs the name-matched booking including cancelToken
        ResponseEntity<Void> erased = call(alice, HttpMethod.POST, "/contacts/" + contactId + "/erase", null, Void.class);
        assertThat(erased.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        Booking scrubbed = bookings.findById(savedBooking.getId()).orElseThrow();
        assertThat(scrubbed.getName()).isEqualTo(ContactRetentionService.PLACEHOLDER);
        assertThat(scrubbed.getEmail()).isEmpty();
        assertThat(scrubbed.getCancelToken()).isNull();
        assertThat(scrubbed.getPhone()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void pass18VersionedEndpointsRejectStaleVersionsAndExposeCommentVersion() {
        Map<String, Object> fields = Map.of(
            "photo", true, "headline", true, "stack", true, "location", true,
            "availability", true, "languages", true, "remote", true);
        ResponseEntity<Map> joined = call(alice, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "alicep18", "fields", fields), Map.class);
        assertThat(joined.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> postRes = call(alice, HttpMethod.POST, "/network/posts",
            Map.of("text", "Pass 18 versioned post check"), Map.class);
        assertThat(postRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long postId = idOf(postRes);

        // Stale version on pin post, dismiss preview, and setPrivate returns 409
        ResponseEntity<Map> stalePin = call(alice, HttpMethod.PUT, "/network/posts/" + postId + "/pin?version=999", null, Map.class);
        assertThat(stalePin.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Map> staleDismiss = call(alice, HttpMethod.DELETE, "/network/posts/" + postId + "/preview?version=999", null, Map.class);
        assertThat(staleDismiss.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Map> stalePrivate = call(alice, HttpMethod.PUT, "/network/membership/private?private=true&version=999", null, Map.class);
        assertThat(stalePrivate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Create a comment and verify NetworkDtos.Comment exposes version
        ResponseEntity<Map> commentRes = call(alice, HttpMethod.POST, "/network/posts/" + postId + "/comments",
            Map.of("text", "Pass 18 versioned comment"), Map.class);
        assertThat(commentRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(commentRes.getBody().get("version")).isNotNull();

        // Create a community and verify stale pinPost returns 409
        ResponseEntity<Map> commRes = call(alice, HttpMethod.POST, "/network/communities",
            Map.of("name", "Pass18 Community", "description", "Testing optimistic locks"), Map.class);
        assertThat(commRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String slug = (String) commRes.getBody().get("slug");
        ResponseEntity<Map> staleCommPin = call(alice, HttpMethod.PUT,
            "/network/communities/" + slug + "/pin/" + postId + "?version=999", null, Map.class);
        assertThat(staleCommPin.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void pass18ValidationBoundsRejectOversizedPathAndQueryParameters() {
        String tooLong200 = "x".repeat(200);
        String tooLong60 = "s".repeat(60);

        ResponseEntity<Map> profileRes = call(alice, HttpMethod.GET, "/public/profiles/" + tooLong200, null, Map.class);
        assertThat(profileRes.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Map> bookingRes = call(alice, HttpMethod.GET, "/public/booking/" + tooLong200, null, Map.class);
        assertThat(bookingRes.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Map> portalRes = call(alice, HttpMethod.GET, "/public/mission-portal/" + tooLong200, null, Map.class);
        assertThat(portalRes.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Map> benchRes = call(alice, HttpMethod.DELETE,
            "/clients/1/external-benchmarks/snapshot?source=" + tooLong60, null, Map.class);
        assertThat(benchRes.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Map> tagSortRes = call(alice, HttpMethod.GET,
            "/network/tags/java?sort=" + tooLong60, null, Map.class);
        assertThat(tagSortRes.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
