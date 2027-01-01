package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.CompliancePack;
import dev.swirlit.indezy.model.CvShare;
import dev.swirlit.indezy.model.NetworkInvitation;
import dev.swirlit.indezy.model.SupportRequest;
import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.CompliancePackRepository;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.SupportRequestRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import dev.swirlit.indezy.service.ContactRetentionService;
import dev.swirlit.indezy.service.account.AccountPurge;
import dev.swirlit.indezy.util.Tokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 15 HTTP integration suite verifying GDPR contact export/erasure across {@code compliance_packs.recipient},
 * {@code cv_shares.recipient}, and unlinked {@code network_invitations.email_hash}, visitor {@code support_requests}
 * purge in {@link AccountPurge}, optimistic locking on {@code Invoice.creditNote}, {@code Quote.{invoice,deposit}},
 * {@code ActivityReport.renewLink}, {@code Testimonial.renew}, {@code CompliancePack.revoke}, {@code CvShare.revoke},
 * and {@code Booking.cancel}, and Pass 15 Bean Validation bounds.
 */
class Pass15FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private CompliancePackRepository compliancePacks;

    @Autowired
    private CvShareRepository cvShares;

    @Autowired
    private NetworkInvitationRepository invitations;

    @Autowired
    private TestimonialRepository testimonials;

    @Autowired
    private BookingRepository bookings;

    @Autowired
    private SupportRequestRepository supportRequests;

    @Autowired
    private AccountPurge accountPurge;

    private static long versionOf(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Object v = response.getBody().get("version");
        assertThat(v).isInstanceOf(Number.class);
        return ((Number) v).longValue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void gdprExportAndErasureScrubCompliancePackCvShareAndUnlinkedInvitationAndPurgeVisitorSupport() {
        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Recipient Client", "city", "Lyon", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        String email = "Claire.Recipient@gdpr15.test";
        ResponseEntity<Map> contact = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Claire", "lastName", "Recipient", "email", email,
                "clientId", clientId, "freelanceId", alice.freelanceId()), Map.class);
        long contactId = idOf(contact);

        ResponseEntity<Map> profile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class);
        long aliceUserId = ((Number) profile.getBody().get("id")).longValue();

        // CompliancePack addressed by full name (case-insensitive)
        CompliancePack pack = new CompliancePack();
        pack.setFreelanceId(alice.freelanceId());
        pack.setRecipient("claire recipient");
        pack.setTokenHash(Tokens.sha256Hex("p15-pack-token-1"));
        pack.setExpiresAt(Instant.now().plusSeconds(86400));
        pack.setDocumentIds(Set.of());
        CompliancePack savedPack = compliancePacks.saveAndFlush(pack);

        // CvShare addressed by email (case-insensitive)
        CvShare share = new CvShare();
        share.setFreelanceId(alice.freelanceId());
        share.setUserId(aliceUserId);
        share.setRecipient("CLAIRE.RECIPIENT@GDPR15.TEST");
        share.setLayout(DossierLayout.NAMED);
        share.setTokenHash(Tokens.sha256Hex("p15-share-token-1"));
        share.setExpiresAt(Instant.now().plusSeconds(86400));
        CvShare savedShare = cvShares.saveAndFlush(share);

        // Previously unlinked NetworkInvitation holding SHA-256 of contact's email
        NetworkInvitation inv = new NetworkInvitation();
        inv.setInviterId(aliceUserId);
        inv.setContactId(null);
        inv.setEmailHash(Tokens.sha256Hex(email.toLowerCase()));
        inv.setToken("p15-unlinked-inv-token-1");
        NetworkInvitation savedInv = invitations.saveAndFlush(inv);

        // 1) GDPR personal-data export surfaces compliancePacks & cvShares
        ResponseEntity<Map> exported = call(alice, HttpMethod.GET, "/contacts/" + contactId + "/personal-data", null, Map.class);
        assertThat(exported.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) exported.getBody().get("compliancePacks")).hasSize(1);
        assertThat((List<?>) exported.getBody().get("cvShares")).hasSize(1);

        // 2) GDPR erase scrubs recipients to placeholder and deletes the unlinked invitation hash
        ResponseEntity<Void> erased = call(alice, HttpMethod.POST, "/contacts/" + contactId + "/erase", null, Void.class);
        assertThat(erased.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(compliancePacks.findById(savedPack.getId()).orElseThrow().getRecipient())
            .isEqualTo(ContactRetentionService.PLACEHOLDER);
        assertThat(cvShares.findById(savedShare.getId()).orElseThrow().getRecipient())
            .isEqualTo(ContactRetentionService.PLACEHOLDER);
        assertThat(invitations.findById(savedInv.getId())).isEmpty();

        // 3) Visitor support request with Bob's email is purged by AccountPurge
        ResponseEntity<Map> bobProfile = call(bob, HttpMethod.GET, "/users/profile", null, Map.class);
        long bobUserId = ((Number) bobProfile.getBody().get("id")).longValue();
        String bobEmail = String.valueOf(bobProfile.getBody().get("email"));
        SupportRequest visitor = new SupportRequest();
        visitor.setUserId(null);
        visitor.setVisitorEmail(bobEmail.toUpperCase());
        visitor.setKind(SupportRequest.Kind.QUESTION);
        visitor.setSubject("Pre-signup question");
        visitor.setDescription("Asking before creating account");
        SupportRequest savedVisitor = supportRequests.saveAndFlush(visitor);

        assertThat(accountPurge.purge(bobUserId)).isGreaterThan(0);
        assertThat(supportRequests.findById(savedVisitor.getId())).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void pass15OptimisticLocksReturn409AndValidationBoundsReturn400() {
        Map<String, Object> billing = Map.ofEntries(
            Map.entry("legalName", "Alice P15 SASU"),
            Map.entry("legalForm", "SASU"),
            Map.entry("siret", "73282932000074"),
            Map.entry("vatExempt", true),
            Map.entry("address", "10 rue de la Paix, 75001 Paris"),
            Map.entry("iban", "FR7630006000011234567890189"),
            Map.entry("bic", "BNPAFRPPXXX"),
            Map.entry("paymentTermDays", 30)
        );
        assertThat(call(alice, HttpMethod.PUT, "/users/billing", billing, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> client = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Locks Client", "city", "Paris", "address", "1 avenue Victor Hugo, 75016 Paris",
                "siren", "732829320", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        long clientId = idOf(client);
        ResponseEntity<Map> project = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Lead Architect", "dailyRate", 750, "status", "WON",
                "clientId", clientId, "freelanceId", alice.freelanceId(), "startDate", "2026-01-05"), Map.class);
        long projectId = idOf(project);

        // 1) Invoice creditNote stale version -> 409, fresh version -> 201
        ResponseEntity<Map> invResp = call(alice, HttpMethod.POST, "/invoices",
            Map.of("clientId", clientId, "projectId", projectId, "language", "FR",
                "lines", List.of(Map.of("description", "Sprint", "quantity", 5, "unitPrice", 750, "vatRate", 0))), Map.class);
        long invId = idOf(invResp);
        ResponseEntity<Map> issued = call(alice, HttpMethod.POST, "/invoices/" + invId + "/issue",
            Map.of("version", versionOf(invResp)), Map.class);
        long issuedVer = versionOf(issued);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + invId + "/credit-note?version=" + (issuedVer + 99),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + invId + "/credit-note?version=" + issuedVer,
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // 2) Quote deposit & invoice stale version -> 409, fresh version -> 201
        ResponseEntity<Map> quoteResp = call(alice, HttpMethod.POST, "/quotes",
            Map.of("clientId", clientId, "projectId", projectId, "validityDays", 30, "depositPercent", 30,
                "lines", List.of(Map.of("description", "Phase 1", "quantity", 10, "unitPrice", 750, "vatRate", 0))), Map.class);
        long quoteId = idOf(quoteResp);
        ResponseEntity<Map> sentQuote = call(alice, HttpMethod.POST, "/quotes/" + quoteId + "/send",
            Map.of("version", versionOf(quoteResp)), Map.class);
        ResponseEntity<Map> accepted = call(alice, HttpMethod.PUT, "/quotes/" + quoteId + "/decision",
            Map.of("accepted", true, "version", versionOf(sentQuote)), Map.class);
        long acceptedVer = versionOf(accepted);
        assertThat(call(alice, HttpMethod.POST, "/quotes/" + quoteId + "/deposit?version=" + (acceptedVer + 99),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> depositInv = call(alice, HttpMethod.POST, "/quotes/" + quoteId + "/deposit?version=" + acceptedVer,
            null, Map.class);
        assertThat(depositInv.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + idOf(depositInv) + "/issue",
            Map.of("version", versionOf(depositInv)), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.POST, "/quotes/" + quoteId + "/invoice?version=" + (acceptedVer + 99),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/quotes/" + quoteId + "/invoice?version=" + acceptedVer,
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // 3) ActivityReport renewLink stale version -> 409, fresh version -> 200
        ResponseEntity<Map> draftCra = call(alice, HttpMethod.PUT, "/projects/" + projectId + "/activity-reports/2026/4",
            Map.of("days", List.of(Map.of("date", "2026-04-06", "type", "REMOTE", "halfDay", false))), Map.class);
        ResponseEntity<Map> submitted = call(alice, HttpMethod.POST, "/projects/" + projectId + "/activity-reports/2026/4/submit",
            Map.of("version", versionOf(draftCra)), Map.class);
        long submittedVer = ((Number) ((Map<String, Object>) submitted.getBody().get("report")).get("version")).longValue();
        assertThat(call(alice, HttpMethod.POST, "/projects/" + projectId + "/activity-reports/2026/4/link?version=" + (submittedVer + 99),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/projects/" + projectId + "/activity-reports/2026/4/link?version=" + submittedVer,
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 4) Testimonial renew stale version -> 409, fresh version -> 200
        Testimonial t = new Testimonial();
        t.setFreelanceId(alice.freelanceId());
        t.setRecipientName("Paul");
        t.setStatus(TestimonialStatus.REQUESTED);
        t.setTokenHash(Tokens.sha256Hex("p15-testi-tok"));
        t.setExpiresAt(Instant.now().plusSeconds(3600));
        Testimonial savedTesti = testimonials.saveAndFlush(t);
        assertThat(call(alice, HttpMethod.POST, "/testimonials/" + savedTesti.getId() + "/renew?version=" + (savedTesti.getVersion() + 99),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/testimonials/" + savedTesti.getId() + "/renew?version=" + savedTesti.getVersion(),
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 5) CompliancePack revoke stale version -> 409, fresh version -> 200
        CompliancePack pack = new CompliancePack();
        pack.setFreelanceId(alice.freelanceId());
        pack.setRecipient("ESN Alpha");
        pack.setTokenHash(Tokens.sha256Hex("p15-pack-revoke"));
        pack.setExpiresAt(Instant.now().plusSeconds(3600));
        pack.setDocumentIds(Set.of());
        CompliancePack savedPack = compliancePacks.saveAndFlush(pack);
        assertThat(call(alice, HttpMethod.POST, "/compliance-packs/" + savedPack.getId() + "/revoke?version=" + (savedPack.getVersion() + 99),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> revokedPack = call(alice, HttpMethod.POST,
            "/compliance-packs/" + savedPack.getId() + "/revoke?version=" + savedPack.getVersion(), null, Map.class);
        assertThat(revokedPack.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(revokedPack.getBody().get("version")).isNotNull();

        // 6) CvShare revoke stale version -> 409, fresh version -> 200
        ResponseEntity<Map> aliceProfile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class);
        long aliceUserId = ((Number) aliceProfile.getBody().get("id")).longValue();
        CvShare share = new CvShare();
        share.setFreelanceId(alice.freelanceId());
        share.setUserId(aliceUserId);
        share.setRecipient("ESN Beta");
        share.setLayout(DossierLayout.NAMED);
        share.setTokenHash(Tokens.sha256Hex("p15-share-revoke"));
        share.setExpiresAt(Instant.now().plusSeconds(3600));
        CvShare savedShare = cvShares.saveAndFlush(share);
        assertThat(call(alice, HttpMethod.PUT, "/users/cv-shares/" + savedShare.getId() + "/revoke?version=" + (savedShare.getVersion() + 99),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> revokedShare = call(alice, HttpMethod.PUT,
            "/users/cv-shares/" + savedShare.getId() + "/revoke?version=" + savedShare.getVersion(), null, Map.class);
        assertThat(revokedShare.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(revokedShare.getBody().get("version")).isNotNull();

        // 7) Booking cancel stale version -> 409, fresh version -> 200
        Booking booking = new Booking();
        booking.setFreelanceId(alice.freelanceId());
        booking.setStartsAt(Instant.now().plusSeconds(7200));
        booking.setEndsAt(Instant.now().plusSeconds(10800));
        booking.setName("Marc");
        booking.setEmail("marc@booking15.test");
        Booking savedBooking = bookings.saveAndFlush(booking);
        assertThat(call(alice, HttpMethod.POST, "/bookings/" + savedBooking.getId() + "/cancel?version=" + (savedBooking.getVersion() + 99),
            null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> cancelledBooking = call(alice, HttpMethod.POST,
            "/bookings/" + savedBooking.getId() + "/cancel?version=" + savedBooking.getVersion(), null, Map.class);
        assertThat(cancelledBooking.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelledBooking.getBody().get("version")).isNotNull();

        // 8) Bean Validation bounds: null element in weeklyDigestSections & PushController @Validated map null value -> 400
        Map<String, Object> badNotif = new HashMap<>();
        badNotif.put("weeklyDigestSections", java.util.Arrays.asList("FOLLOW_UPS", null));
        assertThat(call(alice, HttpMethod.PUT, "/users/notifications", badNotif, String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        Map<String, Object> badPush = new HashMap<>();
        badPush.put("INTERVIEWS", null);
        assertThat(call(alice, HttpMethod.PUT, "/push/events", badPush, String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
