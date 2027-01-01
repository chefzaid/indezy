package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkInvitation;
import dev.swirlit.indezy.model.NetworkPageView;
import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.Webhook;
import dev.swirlit.indezy.model.WebhookDelivery;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.model.enums.WebhookDeliveryStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.NetworkPageViewRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import dev.swirlit.indezy.repository.WebhookDeliveryRepository;
import dev.swirlit.indezy.repository.WebhookRepository;
import dev.swirlit.indezy.service.NetworkInvitationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 17 HTTP integration suite verifying GDPR name-matched testimonial export & erasure, email-only network
 * invitation export, booking {@code cancelToken}/{@code contactId} scrubbing & {@code phone} export, interaction
 * token clearing, Art. 20 export of viewer {@code network_page_views}, {@code conversationMemberships}, and
 * {@code webhookDeliveries}, Pass 17 {@code @Version} 409 conflicts, and {@code @Size}/{@code OrderRequest} bounds.
 */
class Pass17FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private TestimonialRepository testimonials;

    @Autowired
    private NetworkInvitationRepository invitations;

    @Autowired
    private BookingRepository bookings;

    @Autowired
    private ContactRepository contacts;

    @Autowired
    private ContactInteractionRepository interactions;

    @Autowired
    private NetworkPageViewRepository pageViews;

    @Autowired
    private NetworkConversationRepository conversations;

    @Autowired
    private NetworkConversationMemberRepository conversationMembers;

    @Autowired
    private WebhookRepository webhooks;

    @Autowired
    private WebhookDeliveryRepository webhookDeliveries;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void gdprCoversNameMatchedTestimonialsEmailOnlyInvitationsBookingTokensAndInteractionTokens() {
        ResponseEntity<Map> aliceProfile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class);
        long aliceUserId = ((Number) aliceProfile.getBody().get("id")).longValue();

        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Pass17 GDPR Co", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        ResponseEntity<Map> contactRes = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Claire", "lastName", "Dupont17", "email", "claire.dupont17@gdpr.test",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long contactId = idOf(contactRes);

        // Two unlinked testimonials matched only by recipientName and authorName
        Testimonial byRecipient = new Testimonial();
        byRecipient.setFreelanceId(alice.freelanceId());
        byRecipient.setRecipientName("Claire Dupont17");
        byRecipient.setExpiresAt(Instant.now().plusSeconds(3600));
        byRecipient.setStatus(TestimonialStatus.REQUESTED);
        Testimonial savedRecip = testimonials.saveAndFlush(byRecipient);

        Testimonial byAuthor = new Testimonial();
        byAuthor.setFreelanceId(alice.freelanceId());
        byAuthor.setRecipientName("External Recip");
        byAuthor.setAuthorName("claire dupont17");
        byAuthor.setText("Great consultant!");
        byAuthor.setExpiresAt(Instant.now().plusSeconds(3600));
        byAuthor.setStatus(TestimonialStatus.APPROVED);
        Testimonial savedAuthor = testimonials.saveAndFlush(byAuthor);

        // Email-only network invitation (contactId == null)
        NetworkInvitation invite = new NetworkInvitation();
        invite.setInviterId(aliceUserId);
        invite.setEmailHash(NetworkInvitationService.hash("claire.dupont17@gdpr.test"));
        invite.setToken("tok-hash-p17-" + System.nanoTime());
        invitations.saveAndFlush(invite);

        // Booked call with phone and cancelToken
        Booking booking = new Booking();
        booking.setFreelanceId(alice.freelanceId());
        booking.setContactId(contactId);
        booking.setName("Claire Dupont17");
        booking.setEmail("claire.dupont17@gdpr.test");
        booking.setPhone("+33611223344");
        booking.setStartsAt(Instant.now().plusSeconds(7200));
        booking.setEndsAt(Instant.now().plusSeconds(9000));
        booking.setCancelToken("cancel-secret-p17");
        Booking savedBooking = bookings.saveAndFlush(booking);

        // 1) Art. 15 export surfaces name-matched testimonials, email-only invitation, and booking phone
        ResponseEntity<Map> exported = call(alice, HttpMethod.GET, "/contacts/" + contactId + "/personal-data", null, Map.class);
        assertThat(exported.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) exported.getBody().get("testimonials")).hasSize(2);
        assertThat(exported.getBody().get("invitedToNetwork")).isEqualTo(Boolean.TRUE);
        List<Map<String, Object>> calls = (List<Map<String, Object>>) exported.getBody().get("bookings");
        assertThat(calls).hasSize(1);
        assertThat(calls.getFirst().get("phone")).isEqualTo("+33611223344");

        // 2) Art. 17 erasure deletes name-matched testimonials & clears booking cancelToken/contactId
        ResponseEntity<Void> erased = call(alice, HttpMethod.POST, "/contacts/" + contactId + "/erase", null, Void.class);
        assertThat(erased.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(testimonials.findById(savedRecip.getId())).isEmpty();
        assertThat(testimonials.findById(savedAuthor.getId())).isEmpty();
        Booking scrubbedBooking = bookings.findById(savedBooking.getId()).orElseThrow();
        assertThat(scrubbedBooking.getCancelToken()).isNull();
        assertThat(scrubbedBooking.getContactId()).isNull();
        assertThat(scrubbedBooking.getPhone()).isNull();

        // 3) ContactRepository.clearExchangeSummaries clears email/objection/reply/inbound tokens
        ResponseEntity<Map> dormantRes = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Dormant", "lastName", "Tokens17", "email", "dormant.tok17@gdpr.test",
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long dormantId = idOf(dormantRes);
        Contact dormant = contacts.findById(dormantId).orElseThrow();
        ContactInteraction ex = new ContactInteraction();
        ex.setContact(dormant);
        ex.setChannel(InteractionChannel.EMAIL);
        ex.setDirection(InteractionDirection.OUTGOING);
        ex.setOccurredOn(LocalDate.now());
        ex.setSummary("Private summary");
        ex.setEmailToken("em-tok-p17-" + System.nanoTime());
        ex.setObjectionToken("obj-tok-p17-" + System.nanoTime());
        ex.setReplyToken("rep-tok-p17-" + System.nanoTime());
        ex.setInboundEmailId("inb-p17-" + System.nanoTime());
        ContactInteraction savedEx = interactions.saveAndFlush(ex);

        transactionTemplate.execute(status -> {
            contacts.clearExchangeSummaries(List.of(dormantId));
            return null;
        });
        ContactInteraction cleared = interactions.findById(savedEx.getId()).orElseThrow();
        assertThat(cleared.getEmailToken()).isNull();
        assertThat(cleared.getObjectionToken()).isNull();
        assertThat(cleared.getReplyToken()).isNull();
        assertThat(cleared.getInboundEmailId()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void accountExportIncludesViewerPageViewsConversationMembershipsAndWebhookDeliveries() {
        ResponseEntity<Map> aliceProfile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class);
        long aliceUserId = ((Number) aliceProfile.getBody().get("id")).longValue();
        ResponseEntity<Map> bobProfile = call(bob, HttpMethod.GET, "/users/profile", null, Map.class);
        long bobUserId = ((Number) bobProfile.getBody().get("id")).longValue();

        Map<String, Object> fields = Map.of("photo", true, "headline", true, "stack", true, "location", true,
            "availability", true, "languages", true, "remote", false);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership", Map.of("handle", "alice_p17_exp", "fields", fields), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.PUT, "/network/membership", Map.of("handle", "bob_p17_exp", "fields", fields), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);

        NetworkPageView pv = new NetworkPageView();
        pv.setMemberId(bobUserId);
        pv.setViewerId(aliceUserId);
        pv.setViewedOn(LocalDate.now());
        pv.setViewedAt(java.time.LocalDateTime.now());
        pageViews.saveAndFlush(pv);

        NetworkConversation conv = new NetworkConversation();
        conv.setTitle("Pass 17 Export Group");
        conv.setCreatedBy(aliceUserId);
        NetworkConversation savedConv = conversations.saveAndFlush(conv);

        NetworkConversationMember mem = new NetworkConversationMember();
        mem.setConversationId(savedConv.getId());
        mem.setUserId(aliceUserId);
        mem.setMuted(true);
        conversationMembers.saveAndFlush(mem);

        Webhook hook = new Webhook();
        hook.setFreelanceId(alice.freelanceId());
        hook.setUrl("https://hooks.example.test/p17");
        hook.setSecret("secret-p17");
        hook.setEvents(Set.of(WebhookEvent.INVOICE_PAID));
        Webhook savedHook = webhooks.saveAndFlush(hook);

        WebhookDelivery delivery = new WebhookDelivery();
        delivery.setWebhookId(savedHook.getId());
        delivery.setEvent(WebhookEvent.INVOICE_PAID);
        delivery.setPayload("{\"id\":1}");
        delivery.setStatus(WebhookDeliveryStatus.DELIVERED);
        delivery.setAttempts(1);
        delivery.setNextAttemptAt(Instant.now());
        delivery.setResponseStatus(200);
        webhookDeliveries.saveAndFlush(delivery);

        ResponseEntity<String> exportRes = call(alice, HttpMethod.GET, "/users/export", null, String.class);
        assertThat(exportRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> body = tools.jackson.databind.json.JsonMapper.builder().build()
            .readValue(exportRes.getBody(), Map.class);

        List<Map<String, Object>> whDeliveries = (List<Map<String, Object>>) body.get("webhookDeliveries");
        assertThat(whDeliveries).anySatisfy(d -> assertThat(d.get("event")).isEqualTo("INVOICE_PAID"));

        Map<String, Object> network = (Map<String, Object>) body.get("networkOtherActivity");
        assertThat(network).isNotNull();
        List<Map<String, Object>> pagesViewed = (List<Map<String, Object>>) network.get("pagesViewed");
        assertThat(pagesViewed).anySatisfy(v -> assertThat(v.get("memberHandle")).isEqualTo("bob_p17_exp"));
        List<Map<String, Object>> convMemberships = (List<Map<String, Object>>) network.get("conversationMemberships");
        assertThat(convMemberships).anySatisfy(cm -> {
            assertThat(cm.get("groupTitle")).isEqualTo("Pass 17 Export Group");
            assertThat(cm.get("muted")).isEqualTo(Boolean.TRUE);
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void pass17VersionLocksAndValidationBoundsReturn409And400() {
        // 1) BookingPage renewLink stale version -> 409
        ResponseEntity<Map> pageSave = call(alice, HttpMethod.PUT, "/users/booking-page",
            Map.of("enabled", true, "title", "Intro Call", "durationMinutes", 30, "bufferMinutes", 0, "minNoticeHours", 2,
                "maxDaysAhead", 30, "windows", List.of(Map.of("dayOfWeek", "MONDAY", "start", "09:00", "end", "17:00"))),
            Map.class);
        assertThat(pageSave.getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> staleRenew = call(alice, HttpMethod.POST, "/users/booking-page/new-link?version=999", null, Map.class);
        assertThat(staleRenew.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 2) Network post & comment optimistic locking -> 409
        Map<String, Object> fields = Map.of("photo", true, "headline", true, "stack", true, "location", true,
            "availability", true, "languages", true, "remote", false);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership", Map.of("handle", "alice_p17_lock", "fields", fields), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> postRes = call(alice, HttpMethod.POST, "/network/posts",
            Map.of("kind", "QUESTION", "text", "Pass 17 locking question body",
                "poll", Map.of("choices", List.of("Option A", "Option B"), "days", 3)),
            Map.class);
        assertThat(postRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long postId = idOf(postRes);

        ResponseEntity<Map> commentRes = call(alice, HttpMethod.POST, "/network/posts/" + postId + "/comments",
            Map.of("text", "Pass 17 comment body"), Map.class);
        assertThat(commentRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long commentId = idOf(commentRes);

        assertThat(call(alice, HttpMethod.PUT, "/network/posts/" + postId + "/reposts-off?off=true&version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/network/posts/" + postId + "/comments-closed?closed=true&version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/network/posts/" + postId + "/pinned-comment?commentId=" + commentId + "&version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/network/posts/" + postId + "/answer?commentId=" + commentId + "&version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/network/comments/" + commentId + "/hidden?hidden=true&version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/network/posts/" + postId + "/poll/close?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 3) Bounded @RequestParam String inputs & OrderRequest null ids -> 400
        String tooLong201 = "a".repeat(201);
        assertThat(call(alice, HttpMethod.GET, "/companies/search?q=" + tooLong201, null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.PUT, "/users/cv-profiles/order", Map.of(), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
