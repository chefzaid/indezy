package dev.swirlit.indezy.service;

import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ReplyForwardComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InboundEmailServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");
    private static final String RAW_KEY = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private static final String SECRET = "whsec_" + RAW_KEY;
    private static final String TOKEN = "0123456789abcdef0123456789abcdef01234567";

    @Mock
    private MailProperties properties;
    @Mock
    private ResendMailer mailer;
    @Mock
    private ReplyForwardComposer composer;
    @Mock
    private ContactInteractionRepository interactions;
    @Mock
    private UserRepository users;
    @Mock
    private AnswerFollowThroughService followThrough;
    @Mock
    private InboxWatcherService watcher;
    @Mock
    private RecurringExpenseService recurringExpenses;
    @Mock
    private ProspectionSequenceService prospectionSequences;
    @Mock
    private ContactRepository contacts;

    private InboundEmailService service;

    @BeforeEach
    void setUp() {
        service = new InboundEmailService(properties, mailer, composer, interactions, users,
            Clock.fixed(NOW, ZoneOffset.UTC), Transactions.inline());
        service.setFollowThrough(followThrough);
        service.setWatcher(watcher);
        service.setRecurringExpenses(recurringExpenses);
        service.setProspectionSequences(prospectionSequences);
        service.setContacts(contacts);

        lenient().when(properties.replies()).thenReturn(true);
        lenient().when(properties.inboundSecret()).thenReturn(SECRET);
        lenient().when(properties.replyDomain()).thenReturn("replies.swirlit.dev");
    }

    private InboundEmailService.Delivery signed(String body) throws Exception {
        String id = "msg_1";
        String ts = String.valueOf(NOW.getEpochSecond());
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(RAW_KEY), "HmacSHA256"));
        String sig = "v1," + Base64.getEncoder().encodeToString(mac.doFinal((id + "." + ts + "." + body).getBytes(StandardCharsets.UTF_8)));
        return new InboundEmailService.Delivery(id, ts, sig, body);
    }

    @Test
    void refusesDisabledOrBadSignatureAndIgnoresUnknownOrDuplicateEvents() throws Exception {
        when(properties.replies()).thenReturn(false);
        assertThat(service.receive(signed("{}"))).isEqualTo(InboundEmailService.Outcome.REFUSED);

        when(properties.replies()).thenReturn(true);
        assertThat(service.receive(new InboundEmailService.Delivery("id", "0", "v1,bad", "{}")))
            .isEqualTo(InboundEmailService.Outcome.REFUSED);

        // Non-received event type & blank email_id & duplicate email_id -> IGNORED
        assertThat(service.receive(signed("{\"type\":\"email.sent\",\"data\":{\"email_id\":\"e1\"}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);
        assertThat(service.receive(signed("{\"type\":\"email.received\",\"data\":{\"email_id\":\"\"}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);
        when(interactions.existsByInboundEmailId("dup")).thenReturn(true);
        assertThat(service.receive(signed("{\"type\":\"email.received\",\"data\":{\"email_id\":\"dup\"}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);

        assertThat(InboundEmailService.address("Alice <Reply+ABC@Replies.SwirlIT.dev>"))
            .isEqualTo("reply+abc@replies.swirlit.dev");
    }

    @Test
    void recordsReplyAnswerWithFollowThroughSequenceStopAndForwardTolerance() throws Exception {
        Freelance freelance = new Freelance();
        freelance.setEmail("dev@indezy.test");
        Contact contact = new Contact();
        contact.setId(20L);
        contact.setFirstName("Alice");
        contact.setLastName("Martin");
        contact.setEmail("alice@esn.fr");
        contact.setFreelance(freelance);

        ContactInteraction orig = new ContactInteraction();
        orig.setId(10L);
        orig.setContact(contact);
        orig.setSummary("Initial outreach");

        when(interactions.existsByInboundEmailId("em-1")).thenReturn(false);
        when(interactions.findByReplyToken(TOKEN)).thenReturn(Optional.of(orig));
        when(interactions.findById(10L)).thenReturn(Optional.of(orig));
        User u = new User();
        u.setLanguagePreference("en");
        when(users.findByEmail("dev@indezy.test")).thenReturn(Optional.of(u));
        when(mailer.received("em-1")).thenReturn(new ResendMailer.Received("alice@esn.fr", "Re: Mission", "Interested!"));
        when(followThrough.sort(eq("dev@indezy.test"), eq("Re: Mission"), eq("Interested!"), any())).thenReturn(Optional.empty());
        Email fwd = new Email("dev@indezy.test", "Re: Mission", "<p>hi</p>", "hi", Map.of(), "k");
        when(composer.compose(any())).thenReturn(fwd);
        doThrow(new MailException("temp fail")).when(mailer).send(fwd);

        String body = "{\"type\":\"email.received\",\"data\":{\"email_id\":\"em-1\",\"from\":\"alice@esn.fr\"," +
            "\"to\":[\"Name <reply+" + TOKEN + "@replies.swirlit.dev>\"]}}";
        assertThat(service.receive(signed(body))).isEqualTo(InboundEmailService.Outcome.RECORDED);
        assertThat(orig.getReplied()).isTrue();
        verify(prospectionSequences).stopForContact(20L, CampaignRecipientStatus.REPLIED);
    }

    @Test
    void routesBouncedComplainedExpenseForwardAndInboxWatcher() throws Exception {
        // Bounce & Complaint webhooks
        Contact c = new Contact();
        c.setId(30L);
        c.setEmail("bounced@esn.fr");
        when(contacts.findByLowerEmailIn(List.of("bounced@esn.fr"))).thenReturn(List.of(c));

        String bounceJson = "{\"type\":\"email.bounced\",\"data\":{\"to\":[\"B <bounced@esn.fr>\"]," +
            "\"bounce\":{\"message\":\"Mailbox full\"}}}";
        assertThat(service.receive(signed(bounceJson))).isEqualTo(InboundEmailService.Outcome.RECORDED);
        assertThat(c.getEmailBouncedAt()).isNotNull();
        assertThat(c.getEmailBounceReason()).isEqualTo("Mailbox full");
        verify(prospectionSequences).stopForContacts(List.of(30L), CampaignRecipientStatus.OPTED_OUT);

        String complaintJson = "{\"type\":\"email.complained\",\"data\":{\"to\":[\"bounced@esn.fr\"]}}";
        assertThat(service.receive(signed(complaintJson))).isEqualTo(InboundEmailService.Outcome.RECORDED);
        assertThat(c.getDoNotContact()).isTrue();
        verify(prospectionSequences).stopForContacts(List.of(30L), CampaignRecipientStatus.STOPPED_DNC);

        // Forwarded expense receipt
        User owner = new User();
        owner.setId(5L);
        when(interactions.existsByInboundEmailId("exp-1")).thenReturn(false);
        when(users.findByExpenseForwardToken(TOKEN)).thenReturn(Optional.of(owner));
        when(mailer.received("exp-1")).thenReturn(new ResendMailer.Received("sncf@sncf.fr", "TGV", "80 EUR"));
        when(recurringExpenses.ingestForwardedEmail(eq(owner), eq("exp-1"), eq("sncf@sncf.fr"), any())).thenReturn(true);

        String expJson = "{\"type\":\"email.received\",\"data\":{\"email_id\":\"exp-1\",\"from\":\"sncf@sncf.fr\"," +
            "\"received_for\":[\"expenses+" + TOKEN + "@replies.swirlit.dev\"]}}";
        assertThat(service.receive(signed(expJson))).isEqualTo(InboundEmailService.Outcome.RECORDED);

        // Forwarded inbox watcher email (fresh + already seen)
        when(interactions.existsByInboundEmailId("inb-1")).thenReturn(false);
        when(users.findByInboxToken(TOKEN)).thenReturn(Optional.of(owner));
        when(watcher.seen("inb-1")).thenReturn(false);
        when(mailer.received("inb-1")).thenReturn(new ResendMailer.Received("rec@esn.fr", "Java", "TJM 700"));

        String inbJson = "{\"type\":\"email.received\",\"data\":{\"email_id\":\"inb-1\",\"from\":\"rec@esn.fr\"," +
            "\"to\":[\"inbox+" + TOKEN + "@replies.swirlit.dev\"]}}";
        assertThat(service.receive(signed(inbJson))).isEqualTo(InboundEmailService.Outcome.RECORDED);
        verify(watcher).receive(eq(owner), eq("inb-1"), eq("rec@esn.fr"), any());

        when(watcher.seen("inb-1")).thenReturn(true);
        assertThat(service.receive(signed(inbJson))).isEqualTo(InboundEmailService.Outcome.IGNORED);
    }

    @Test
    void coversOptionalDependenciesBlankSubjectsLongReasonsAndUnmatchedRouting() throws Exception {
        assertThat(new InboundEmailService.Delivery("d1", "0", "sig", "{}").toString()).isEqualTo("Delivery[d1]");
        assertThat(InboundEmailService.address("  PLAIN@Example.com ")).isEqualTo("plain@example.com");
        assertThat(InboundEmailService.address("bad<addr")).isEqualTo("bad<addr");

        // Contacts repo null -> bounce ignored
        service.setContacts(null);
        assertThat(service.receive(signed("{\"type\":\"email.bounced\",\"data\":{\"to\":[\"a@b.fr\"]}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);

        // Bounce with empty targets, blank recipient, unknown contact, long reason, null prospectionSequences
        service.setContacts(contacts);
        service.setProspectionSequences(null);
        assertThat(service.receive(signed("{\"type\":\"email.bounced\",\"data\":{}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);
        assertThat(service.receive(signed("{\"type\":\"email.bounced\",\"data\":{\"to\":[\"   \",\"nobody@x.fr\"]}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);

        Contact bounced = new Contact();
        bounced.setId(44L);
        bounced.setEmail("long@x.fr");
        when(contacts.findByLowerEmailIn(List.of("long@x.fr"))).thenReturn(List.of(bounced));
        String longMsg = "X".repeat(300);
        assertThat(service.receive(signed("{\"type\":\"email.bounced\",\"data\":{\"to\":[\"long@x.fr\"],\"bounce\":{\"message\":\"" +
            longMsg + "\"}}}")))
            .isEqualTo(InboundEmailService.Outcome.RECORDED);
        assertThat(bounced.getEmailBounceReason()).hasSize(255);

        // Reply with null followThrough, null freelance (no forward), blank subject -> falls back to long original summary
        service.setFollowThrough(null);
        Contact noFreelanceContact = new Contact();
        noFreelanceContact.setId(50L);
        noFreelanceContact.setFirstName("Bob");
        noFreelanceContact.setLastName("Zero");
        noFreelanceContact.setEmail("bob@esn.fr");
        ContactInteraction orig = new ContactInteraction();
        orig.setId(51L);
        orig.setContact(noFreelanceContact);
        orig.setSummary("S".repeat(ContactInteraction.SUMMARY_MAX + 20));
        when(interactions.existsByInboundEmailId("em-2")).thenReturn(false);
        when(interactions.findByReplyToken(TOKEN)).thenReturn(Optional.of(orig));
        when(interactions.findById(51L)).thenReturn(Optional.of(orig));
        when(mailer.received("em-2")).thenReturn(new ResendMailer.Received("bob@esn.fr", "   ", "Body"));

        String replyBody = "{\"type\":\"email.received\",\"data\":{\"email_id\":\"em-2\",\"from\":\"bob@esn.fr\"," +
            "\"to\":[\"reply+" + TOKEN + "@wrong.domain\",\"reply+" + TOKEN + "@replies.swirlit.dev\"]}}";
        assertThat(service.receive(signed(replyBody))).isEqualTo(InboundEmailService.Outcome.RECORDED);

        // Reply with blank freelancer email, French preference, and sorted followThrough applied
        service.setFollowThrough(followThrough);
        Freelance blankEmailFreelance = new Freelance();
        blankEmailFreelance.setEmail("   ");
        noFreelanceContact.setFreelance(blankEmailFreelance);
        orig.setSummary("Short");
        when(interactions.existsByInboundEmailId("em-3")).thenReturn(false);
        when(mailer.received("em-3")).thenReturn(new ResendMailer.Received("bob@esn.fr", "Re: Short", "Yes"));
        var sorted = new AnswerFollowThroughService.Sorted(null, false);
        when(followThrough.sort(eq("   "), eq("Re: Short"), eq("Yes"), any())).thenReturn(Optional.of(sorted));
        String reply3 = "{\"type\":\"email.received\",\"data\":{\"email_id\":\"em-3\",\"from\":\"bob@esn.fr\"," +
            "\"to\":[\"reply+" + TOKEN + "@replies.swirlit.dev\"]}}";
        assertThat(service.receive(signed(reply3))).isEqualTo(InboundEmailService.Outcome.RECORDED);
        verify(followThrough).apply(eq(sorted), any(), eq(orig), eq("Re: Short"), any());

        // Forwarded expense returning false, unknown token, wrong domain, and null services
        User owner = new User();
        owner.setId(7L);
        when(interactions.existsByInboundEmailId("exp-2")).thenReturn(false);
        when(users.findByExpenseForwardToken(TOKEN)).thenReturn(Optional.of(owner));
        when(mailer.received("exp-2")).thenReturn(new ResendMailer.Received("a@b.fr", "Sub", "Txt"));
        when(recurringExpenses.ingestForwardedEmail(eq(owner), eq("exp-2"), eq("a@b.fr"), any())).thenReturn(false);
        assertThat(service.receive(signed("{\"type\":\"email.received\",\"data\":{\"email_id\":\"exp-2\",\"from\":\"a@b.fr\"," +
            "\"to\":[\"expenses+" + TOKEN + "@wrong.dev\",\"expenses+" + TOKEN + "@replies.swirlit.dev\"]}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);

        // Unknown tokens for reply, expense, inbox -> IGNORED
        String otherToken = "fedcba9876543210fedcba9876543210fedcba98";
        when(interactions.existsByInboundEmailId("unk-1")).thenReturn(false);
        when(interactions.findByReplyToken(otherToken)).thenReturn(Optional.empty());
        when(users.findByExpenseForwardToken(otherToken)).thenReturn(Optional.empty());
        when(users.findByInboxToken(otherToken)).thenReturn(Optional.empty());
        assertThat(service.receive(signed("{\"type\":\"email.received\",\"data\":{\"email_id\":\"unk-1\"," +
            "\"to\":[\"reply+" + otherToken + "@replies.swirlit.dev\",\"expenses+" + otherToken + "@replies.swirlit.dev\"," +
            "\"inbox+" + otherToken + "@replies.swirlit.dev\",\"inbox+" + otherToken + "@wrong.dev\"]}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);

        // Null expense & inbox services -> IGNORED
        service.setRecurringExpenses(null);
        service.setWatcher(null);
        when(interactions.existsByInboundEmailId("unk-2")).thenReturn(false);
        assertThat(service.receive(signed("{\"type\":\"email.received\",\"data\":{\"email_id\":\"unk-2\"," +
            "\"to\":[\"expenses+" + TOKEN + "@replies.swirlit.dev\",\"inbox+" + TOKEN + "@replies.swirlit.dev\"]}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);
    }

    @Test
    void recordsFrenchOwnerReplyAndSkipsSequenceStopWhenReloadedContactIsNull() throws Exception {
        Freelance freelance = new Freelance();
        freelance.setEmail("fr@indezy.test");
        Contact contact = new Contact();
        contact.setId(21L);
        contact.setFirstName("Claire");
        contact.setLastName("Dupont");
        contact.setEmail("claire@esn.fr");
        contact.setFreelance(freelance);

        ContactInteraction orig = new ContactInteraction();
        orig.setId(60L);
        orig.setContact(contact);
        orig.setSummary("Initial");

        ContactInteraction reloadedNoContact = new ContactInteraction();
        reloadedNoContact.setId(60L);
        reloadedNoContact.setContact(null);

        User frUser = new User();
        frUser.setLanguagePreference("fr");
        when(interactions.existsByInboundEmailId("em-fr")).thenReturn(false);
        when(interactions.findByReplyToken(TOKEN)).thenReturn(Optional.of(orig));
        when(interactions.findById(60L)).thenReturn(Optional.of(reloadedNoContact));
        when(users.findByEmail("fr@indezy.test")).thenReturn(Optional.of(frUser));
        when(mailer.received("em-fr")).thenReturn(new ResendMailer.Received("claire@esn.fr", "Re: Bonjour", "Oui"));
        when(followThrough.sort(eq("fr@indezy.test"), eq("Re: Bonjour"), eq("Oui"), any())).thenReturn(Optional.empty());
        Email fwd = new Email("fr@indezy.test", "Re: Bonjour", "<p>ok</p>", "ok", Map.of(), "k-fr");
        when(composer.compose(any())).thenReturn(fwd);

        String body = "{\"type\":\"email.received\",\"data\":{\"email_id\":\"em-fr\",\"from\":\"claire@esn.fr\"," +
            "\"to\":[\"reply+" + TOKEN + "@replies.swirlit.dev\"]}}";
        assertThat(service.receive(signed(body))).isEqualTo(InboundEmailService.Outcome.RECORDED);
        verify(mailer).send(fwd);
    }

    @Test
    void ignoresForwardedExpenseAndInboxEmailsForDisabledOrOnHoldAccounts() throws Exception {
        User disabled = new User();
        disabled.setId(9L);
        disabled.setDisabledAt(java.time.LocalDateTime.of(2026, 10, 1, 10, 0));
        when(interactions.existsByInboundEmailId("exp-disabled")).thenReturn(false);
        when(users.findByExpenseForwardToken(TOKEN)).thenReturn(Optional.of(disabled));
        assertThat(service.receive(signed("{\"type\":\"email.received\",\"data\":{\"email_id\":\"exp-disabled\",\"from\":\"a@b.fr\"," +
            "\"to\":[\"expenses+" + TOKEN + "@replies.swirlit.dev\"]}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);

        User deleted = new User();
        deleted.setId(10L);
        deleted.setDeletedAt(java.time.LocalDateTime.of(2026, 10, 1, 10, 0));
        when(interactions.existsByInboundEmailId("inb-deleted")).thenReturn(false);
        when(users.findByInboxToken(TOKEN)).thenReturn(Optional.of(deleted));
        assertThat(service.receive(signed("{\"type\":\"email.received\",\"data\":{\"email_id\":\"inb-deleted\",\"from\":\"a@b.fr\"," +
            "\"to\":[\"inbox+" + TOKEN + "@replies.swirlit.dev\"]}}")))
            .isEqualTo(InboundEmailService.Outcome.IGNORED);
        verify(mailer, org.mockito.Mockito.never()).received("exp-disabled");
        verify(mailer, org.mockito.Mockito.never()).received("inb-deleted");
    }
}
