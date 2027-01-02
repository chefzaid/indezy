package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.NetworkMessageEmailComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkMessageEmailServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");

    @Mock private NetworkService network;
    @Mock private NetworkConversations shared;
    @Mock private NetworkConversationMemberRepository participants;
    @Mock private NetworkConversationRepository conversations;
    @Mock private NetworkMessageRepository messages;
    @Mock private UserRepository users;
    @Mock private NetworkMessageEmailComposer composer;
    @Mock private FeatureFlagService flags;
    @Mock private ResendMailer mailer;
    @Mock private TransactionTemplate transactions;
    @Mock private EmailUnsubscribeService unsubscribeAllService;

    private NetworkMessageEmailService service;

    @BeforeEach
    void setUp() {
        service = new NetworkMessageEmailService(network, shared, participants, conversations, messages,
            users, composer, flags, mailer, transactions, Clock.fixed(NOW, ZoneOffset.UTC));
        lenient().when(transactions.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(mock(TransactionStatus.class));
        });
        lenient().doAnswer(inv -> {
            Consumer<TransactionStatus> cb = inv.getArgument(0);
            cb.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
    }

    private static User activeUser(Long id, String lang) {
        User u = new User();
        u.setId(id);
        u.setFirstName("Alice");
        u.setEmail("alice@example.test");
        u.setEmailVerified(true);
        u.setMessageEmails(true);
        u.setLanguagePreference(lang);
        return u;
    }

    @Test
    void describeUnsubscribeAndUnsubscribeAllCoverTokenValidationLanguagesAndFallback() {
        assertThatThrownBy(() -> service.describe(null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.describe("   ")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.describe("x".repeat(65))).isInstanceOf(ResourceNotFoundException.class);
        when(users.findByMessageEmailToken("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.describe("missing")).isInstanceOf(ResourceNotFoundException.class);

        User en = activeUser(1L, "en");
        en.setMessageEmails(true);
        when(users.findByMessageEmailToken("tok-en")).thenReturn(Optional.of(en));
        assertThat(service.describe(" tok-en ")).isEqualTo(new NetworkMessageEmailService.UnsubscribeStatus(true, DocumentLanguage.EN));
        assertThat(service.unsubscribe("tok-en")).isEqualTo(new NetworkMessageEmailService.UnsubscribeStatus(false, DocumentLanguage.EN));
        assertThat(en.getMessageEmails()).isFalse();

        User fr = activeUser(2L, "fr");
        fr.setMessageEmails(false);
        when(users.findByMessageEmailToken("tok-fr")).thenReturn(Optional.of(fr));
        assertThat(service.describe("tok-fr")).isEqualTo(new NetworkMessageEmailService.UnsubscribeStatus(false, DocumentLanguage.FR));
        assertThat(service.unsubscribe("tok-fr")).isEqualTo(new NetworkMessageEmailService.UnsubscribeStatus(false, DocumentLanguage.FR));

        // unsubscribeAll without injected EmailUnsubscribeService vs with it
        fr.setMessageEmails(true);
        assertThat(service.unsubscribeAll("tok-fr")).isEqualTo(new NetworkMessageEmailService.UnsubscribeStatus(false, DocumentLanguage.FR));
        assertThat(fr.getMessageEmails()).isFalse();

        service.setUnsubscribeAllService(unsubscribeAllService);
        assertThat(service.unsubscribeAll("tok-en")).isEqualTo(new NetworkMessageEmailService.UnsubscribeStatus(false, DocumentLanguage.EN));
        verify(unsubscribeAllService).unsubscribeAll(1L);
    }

    @Test
    void sendDueGuardsMailerFlagEligibilityFailuresOptimisticLockAndLaterTimestamps() throws Exception {
        // Mailer off or feature flag off -> 0
        when(mailer.configured()).thenReturn(false);
        assertThat(service.sendDue()).isZero();
        when(mailer.configured()).thenReturn(true);
        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(false);
        assertThat(service.sendDue()).isZero();

        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(true);

        // User eligibility skips: missing, inactive, unverified, opted-out, non-member, sent < 3h ago
        User inactive = activeUser(2L, "fr");
        inactive.setDisabledAt(LocalDateTime.of(2026, 11, 1, 10, 0));
        User unverified = activeUser(3L, "fr");
        unverified.setEmailVerified(false);
        User optedOut = activeUser(4L, "fr");
        optedOut.setMessageEmails(false);
        User nonMember = activeUser(5L, "fr");
        User tooRecent = activeUser(6L, "fr");
        tooRecent.setMessageEmailSentAt(NOW.minusSeconds(3600));

        when(participants.withUnemailedMessages(any())).thenReturn(List.of(1L, 2L, 3L, 4L, 5L, 6L));
        when(users.findById(1L)).thenReturn(Optional.empty());
        when(users.findById(2L)).thenReturn(Optional.of(inactive));
        when(users.findById(3L)).thenReturn(Optional.of(unverified));
        when(users.findById(4L)).thenReturn(Optional.of(optedOut));
        when(users.findById(5L)).thenReturn(Optional.of(nonMember));
        when(users.findById(6L)).thenReturn(Optional.of(tooRecent));
        when(network.isMember(5L)).thenReturn(false);
        when(network.isMember(6L)).thenReturn(true);
        assertThat(service.sendDue()).isZero();

        // Eligible user with muted, zero-count, and unseen participants -> waiting empty -> 0
        User eligible = activeUser(10L, "en");
        eligible.setMessageEmailSentAt(NOW.minusSeconds(4 * 3600L));
        eligible.setMessageEmailToken("existing-token");
        NetworkConversationMember muted = new NetworkConversationMember();
        muted.setId(101L);
        muted.setConversationId(201L);
        muted.setMuted(true);
        NetworkConversationMember zero = new NetworkConversationMember();
        zero.setId(102L);
        zero.setConversationId(202L);
        zero.setLastReadAt(LocalDateTime.of(2026, 11, 10, 8, 0));
        zero.setEmailedUntil(LocalDateTime.of(2026, 11, 10, 9, 0));
        NetworkConversationMember active = new NetworkConversationMember();
        active.setId(103L);
        active.setConversationId(203L);
        active.setLastReadAt(LocalDateTime.of(2026, 11, 10, 10, 0));
        active.setEmailedUntil(LocalDateTime.of(2026, 11, 10, 8, 0));
        NetworkConversationMember nullUntil = new NetworkConversationMember();
        nullUntil.setId(104L);
        nullUntil.setConversationId(204L);
        nullUntil.setLastReadAt(LocalDateTime.of(2026, 11, 10, 9, 0));

        when(participants.withUnemailedMessages(any())).thenReturn(List.of(10L));
        when(users.findById(10L)).thenReturn(Optional.of(eligible));
        when(network.isMember(10L)).thenReturn(true);
        when(participants.findByUserId(10L)).thenReturn(List.of(muted, zero));
        when(messages.waitingSummary(eq(List.of(202L)), eq(10L), any(), any())).thenReturn(List.of());
        assertThat(service.sendDue()).isZero();

        // MailException rolls back claim via giveBack; then happy path generates token & sends
        eligible.setMessageEmailToken(null);
        NetworkConversation conv = new NetworkConversation();
        conv.setId(203L);
        NetworkConversation conv2 = new NetworkConversation();
        conv2.setId(204L);
        when(participants.findByUserId(10L)).thenReturn(List.of(active, nullUntil));
        when(messages.waitingSummary(eq(List.of(203L, 204L)), eq(10L), any(), any())).thenReturn(List.of(
            new Object[]{203L, 2L, LocalDateTime.of(2026, 11, 10, 10, 30)},
            new Object[]{204L, 1L, LocalDateTime.of(2026, 11, 10, 10, 45)}));
        when(conversations.findAllById(any())).thenReturn(List.of(conv, conv2));
        NetworkConversations.Listing listing = new NetworkConversations.Listing(
            10L, java.util.Set.of(), java.util.Map.of(), java.util.Map.of(),
            java.util.Map.of(), java.util.Set.of(), java.util.Map.of());
        when(shared.listing(eq(10L), any())).thenReturn(listing);
        when(shared.seen(listing, conv)).thenReturn(Optional.of(new NetworkConversations.Seen(conv, 2L, null, null)));
        when(shared.seen(listing, conv2)).thenReturn(Optional.of(new NetworkConversations.Seen(conv2, 3L, null, null)));
        Email mail = new Email("alice@example.test", "Sub", "<p>Hi</p>", "Hi", java.util.Map.of(), "key");
        when(composer.compose(any())).thenReturn(mail);
        when(participants.findAllById(any())).thenReturn(List.of(active, nullUntil));
        when(mailer.send(mail)).thenThrow(new MailException("boom"));

        assertThat(service.sendDue()).isZero();
        assertThat(eligible.getMessageEmailSentAt()).isEqualTo(NOW.minusSeconds(4 * 3600L));
        assertThat(eligible.getMessageEmailToken()).isNotBlank();

        // Successful send (FR language)
        eligible.setLanguagePreference("fr");
        org.mockito.Mockito.doReturn("msg-1").when(mailer).send(mail);
        assertThat(service.sendDue()).isEqualTo(1);

        // OptimisticLockingFailureException swallowed gracefully
        doAnswer(inv -> {
            throw new OptimisticLockingFailureException("race");
        }).when(transactions).execute(any());
        assertThat(service.sendDue()).isZero();
    }
}
