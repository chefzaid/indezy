package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkInvitationDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.NetworkInvitationEmailComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkInvitation;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkInvitationOptOutRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkInvitationServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");

    @Mock
    private NetworkService network;
    @Mock
    private NetworkInvitationRepository invitations;
    @Mock
    private NetworkInvitationOptOutRepository optOuts;
    @Mock
    private NetworkMemberRepository members;
    @Mock
    private ContactRepository contacts;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private UserRepository users;
    @Mock
    private NetworkNotificationService notices;
    @Mock
    private NetworkInvitationEmailComposer composer;
    @Mock
    private ResendMailer mailer;

    private NetworkInvitationService service;
    private User inviter;
    private Freelance freelance;
    private Contact contact;

    @BeforeEach
    void setUp() {
        service = new NetworkInvitationService(network, invitations, optOuts, members, contacts, freelances,
            users, notices, composer, mailer, Clock.fixed(NOW, ZoneOffset.UTC), Transactions.inline());
        inviter = new User();
        inviter.setId(1L);
        inviter.setEmail("me@indezy.test");
        inviter.setFirstName("Zaid");
        inviter.setLastName("Dev");
        inviter.setLanguagePreference("en");

        freelance = new Freelance();
        freelance.setId(10L);
        freelance.setEmail("me@indezy.test");

        Client client = new Client();
        client.setCompanyName("Acme");
        contact = new Contact();
        contact.setId(20L);
        contact.setFreelance(freelance);
        contact.setClient(client);
        contact.setFirstName("Alice");
        contact.setLastName("Martin");
        contact.setEmail("alice@peer.fr");

        lenient().when(users.findById(1L)).thenReturn(Optional.of(inviter));
        lenient().when(freelances.findByEmail("me@indezy.test")).thenReturn(Optional.of(freelance));
        lenient().when(contacts.findById(20L)).thenReturn(Optional.of(contact));
        lenient().when(mailer.configured()).thenReturn(true);
        lenient().when(invitations.save(any())).thenAnswer(inv -> {
            NetworkInvitation i = inv.getArgument(0);
            if (i.getId() == null) {
                i.setId(100L);
            }
            return i;
        });
    }

    @Test
    void standingCoversDncNoEmailMemberDeclinedInvitedAndInvitable() {
        contact.setDoNotContact(true);
        assertThat(service.standing(1L, 20L).standing()).isEqualTo(NetworkInvitationDtos.Standing.DO_NOT_CONTACT);

        contact.setDoNotContact(false);
        contact.setEmail("  ");
        assertThat(service.standing(1L, 20L).standing()).isEqualTo(NetworkInvitationDtos.Standing.NO_EMAIL);

        contact.setEmail("alice@peer.fr");
        User peerUser = new User();
        peerUser.setId(2L);
        NetworkMember peerMember = new NetworkMember();
        peerMember.setHandle("alice-dev");
        when(users.findByEmail("alice@peer.fr")).thenReturn(Optional.of(peerUser));
        when(members.findByUserId(2L)).thenReturn(Optional.of(peerMember));
        assertThat(service.standing(1L, 20L).standing()).isEqualTo(NetworkInvitationDtos.Standing.MEMBER);

        when(members.findByUserId(2L)).thenReturn(Optional.empty());
        String hash = NetworkInvitationService.hash("alice@peer.fr");
        when(optOuts.existsByEmailHash(hash)).thenReturn(true);
        assertThat(service.standing(1L, 20L).standing()).isEqualTo(NetworkInvitationDtos.Standing.DECLINED);

        when(optOuts.existsByEmailHash(hash)).thenReturn(false);
        NetworkInvitation inv = new NetworkInvitation();
        inv.setId(100L);
        inv.setResentAt(LocalDateTime.of(2026, 6, 10, 9, 0));
        when(invitations.findFirstByInviterIdAndEmailHash(1L, hash)).thenReturn(Optional.of(inv));
        assertThat(service.standing(1L, 20L).standing()).isEqualTo(NetworkInvitationDtos.Standing.INVITED);

        when(invitations.findFirstByInviterIdAndEmailHash(1L, hash)).thenReturn(Optional.empty());
        assertThat(service.standing(1L, 20L).standing()).isEqualTo(NetworkInvitationDtos.Standing.INVITABLE);
    }

    @Test
    void inviteResendCancelReadDeclineAndJoinedCoverSuccessAndErrorPaths() throws Exception {
        String hash = NetworkInvitationService.hash("alice@peer.fr");
        Email email = new Email("alice@peer.fr", "Invite", "<p>hi</p>", "hi", Map.of(), "k");
        when(composer.compose(eq("alice@peer.fr"), eq("Alice"), eq("Zaid Dev"), eq(DocumentLanguage.EN), any(), any()))
            .thenReturn(email);

        // Daily limit & mailer unconfigured checks
        when(invitations.countByInviterIdAndCreatedAtAfter(eq(1L), any())).thenReturn((long) NetworkInvitationService.DAILY_MAX);
        assertThatThrownBy(() -> service.invite(1L, 20L)).isInstanceOf(TooManyRequestsException.class);
        when(invitations.countByInviterIdAndCreatedAtAfter(eq(1L), any())).thenReturn(0L);
        when(mailer.configured()).thenReturn(false);
        assertThatThrownBy(() -> service.invite(1L, 20L)).isInstanceOf(InvalidStateException.class);
        when(mailer.configured()).thenReturn(true);

        // Mail failure cleans up saved invitation
        doThrow(new MailException("smtp fail")).when(mailer).send(email);
        assertThatThrownBy(() -> service.invite(1L, 20L)).isInstanceOf(InvalidStateException.class);
        verify(invitations).deleteById(100L);

        // Successful invite + list + resend + cancel
        org.mockito.Mockito.reset(mailer);
        when(mailer.configured()).thenReturn(true);
        service.invite(1L, 20L);
        verify(mailer).send(email);

        NetworkInvitation existing = new NetworkInvitation();
        existing.setId(100L);
        existing.setInviterId(1L);
        existing.setContactId(20L);
        existing.setEmailHash(hash);
        existing.setToken("tok-1");
        when(invitations.findByInviterIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(existing));
        when(contacts.findAllById(any())).thenReturn(List.of(contact));
        assertThat(service.list(1L)).hasSize(1);

        when(invitations.findByIdAndInviterId(100L, 1L)).thenReturn(Optional.of(existing));
        NetworkInvitationDtos.SentInvitation resent = service.resend(1L, 100L);
        assertThat(resent.canResend()).isTrue();

        // Read & Decline public link
        when(invitations.findByToken("tok-1")).thenReturn(Optional.of(existing));
        assertThat(service.read("tok-1").inviter()).isEqualTo("Zaid Dev");
        service.decline("tok-1");
        verify(optOuts).save(any());

        // Cancel unjoined succeeds; joined rejected
        service.cancel(1L, 100L);
        verify(invitations).delete(existing);
        existing.setJoinedAt(LocalDateTime.of(2026, 6, 15, 10, 0));
        assertThatThrownBy(() -> service.cancel(1L, 100L)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.resend(1L, 100L)).isInstanceOf(InvalidStateException.class);

        // Joined event notifies inviters in batch
        User joinedUser = new User();
        joinedUser.setId(55L);
        joinedUser.setEmail("alice@peer.fr");
        when(users.findById(55L)).thenReturn(Optional.of(joinedUser));
        NetworkInvitation pending = new NetworkInvitation();
        pending.setInviterId(1L);
        when(invitations.findByEmailHashAndJoinedAtIsNull(hash)).thenReturn(List.of(pending));
        service.joined(new NetworkMemberJoined(55L));
        verify(notices).notifyMany(List.of(1L), 55L, NetworkNotificationType.INVITE_JOINED, null, null);
        assertThat(pending.getJoinedAt()).isNotNull();

        when(invitations.findByToken("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.read("missing")).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversStandingEdgeCasesListVariationsAndResendCancelFailureGuards() throws Exception {
        // Anonymized contact & null email
        contact.setAnonymizedAt(LocalDateTime.of(2026, 5, 1, 0, 0));
        assertThat(service.standing(1L, 20L).standing()).isEqualTo(NetworkInvitationDtos.Standing.DO_NOT_CONTACT);
        assertThatThrownBy(() -> service.invite(1L, 20L)).isInstanceOf(InvalidStateException.class);
        contact.setAnonymizedAt(null);
        contact.setEmail(null);
        assertThat(service.standing(1L, 20L).standing()).isEqualTo(NetworkInvitationDtos.Standing.NO_EMAIL);

        // Invited without resentAt uses createdAt
        contact.setEmail("alice@peer.fr");
        String hash = NetworkInvitationService.hash("alice@peer.fr");
        NetworkInvitation inv = new NetworkInvitation();
        inv.setId(101L);
        inv.setInviterId(1L);
        inv.setEmailHash(hash);
        inv.setCreatedAt(LocalDateTime.of(2026, 6, 1, 8, 0));
        when(invitations.findFirstByInviterIdAndEmailHash(1L, hash)).thenReturn(Optional.of(inv));
        assertThat(service.standing(1L, 20L).invitedAt()).isEqualTo(LocalDateTime.of(2026, 6, 1, 8, 0));

        // list with null contactId and anonymized contact
        NetworkInvitation noContact = new NetworkInvitation();
        noContact.setId(102L);
        noContact.setEmailHash(hash);
        when(invitations.findByInviterIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(noContact));
        assertThat(service.list(1L).get(0).canResend()).isFalse();

        // invite InterruptedException rolls back invitation
        when(invitations.findFirstByInviterIdAndEmailHash(1L, hash)).thenReturn(Optional.empty());
        inviter.setLanguagePreference("fr");
        Email email = new Email("alice@peer.fr", "Invite", "<p>hi</p>", "hi", Map.of(), "k");
        when(composer.compose(eq("alice@peer.fr"), eq("Alice"), eq("Zaid Dev"), eq(DocumentLanguage.FR), any(), any()))
            .thenReturn(email);
        doThrow(new InterruptedException("stop")).when(mailer).send(email);
        assertThatThrownBy(() -> service.invite(1L, 20L)).isInstanceOf(InvalidStateException.class);
        assertThat(Thread.interrupted()).isTrue();
        verify(invitations).deleteById(100L);

        // resend error guards: not found, opted out, null contact, blocked, blank email, daily cap, unconfigured, mail fail
        when(invitations.findByIdAndInviterId(999L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.resend(1L, 999L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.cancel(1L, 999L)).isInstanceOf(ResourceNotFoundException.class);

        when(invitations.findByIdAndInviterId(101L, 1L)).thenReturn(Optional.of(inv));
        when(optOuts.existsByEmailHash(hash)).thenReturn(true);
        assertThatThrownBy(() -> service.resend(1L, 101L)).isInstanceOf(InvalidStateException.class);
        // idempotent decline when already opted out
        when(invitations.findByToken("tok-opt")).thenReturn(Optional.of(inv));
        assertThat(service.decline("tok-opt").declined()).isTrue();
        when(optOuts.existsByEmailHash(hash)).thenReturn(false);

        inv.setContactId(null);
        assertThatThrownBy(() -> service.resend(1L, 101L)).isInstanceOf(InvalidStateException.class);
        inv.setContactId(20L);
        contact.setDoNotContact(true);
        assertThatThrownBy(() -> service.resend(1L, 101L)).isInstanceOf(InvalidStateException.class);
        contact.setDoNotContact(false);
        contact.setEmail(" ");
        assertThatThrownBy(() -> service.resend(1L, 101L)).isInstanceOf(InvalidStateException.class);
        contact.setEmail("alice@peer.fr");

        when(invitations.countByInviterIdAndCreatedAtAfter(eq(1L), any())).thenReturn((long) NetworkInvitationService.DAILY_MAX);
        assertThatThrownBy(() -> service.resend(1L, 101L)).isInstanceOf(TooManyRequestsException.class);
        when(invitations.countByInviterIdAndCreatedAtAfter(eq(1L), any())).thenReturn(0L);
        when(mailer.configured()).thenReturn(false);
        assertThatThrownBy(() -> service.resend(1L, 101L)).isInstanceOf(InvalidStateException.class);
        when(mailer.configured()).thenReturn(true);

        when(invitations.findById(101L)).thenReturn(Optional.of(inv));
        doThrow(new MailException("down")).when(mailer).send(email);
        assertThatThrownBy(() -> service.resend(1L, 101L)).isInstanceOf(InvalidStateException.class);
        assertThat(inv.getResentAt()).isNull();

        doThrow(new InterruptedException("stop")).when(mailer).send(email);
        assertThatThrownBy(() -> service.resend(1L, 101L)).isInstanceOf(InvalidStateException.class);
        assertThat(Thread.interrupted()).isTrue();

        // contact belonging to another freelance -> not found
        Freelance other = new Freelance();
        other.setId(99L);
        contact.setFreelance(other);
        assertThatThrownBy(() -> service.standing(1L, 20L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversMixedCaseMemberEmailListStatesBlankNamesMissingContactsAndResendNullEmail() {
        // Mixed-case email fallback lookup & inactive member
        contact.setEmail("Alice@Peer.FR");
        User mixedUser = new User();
        mixedUser.setId(3L);
        NetworkMember inactive = new NetworkMember();
        inactive.setActive(false);
        when(users.findByEmail("alice@peer.fr")).thenReturn(Optional.empty());
        when(users.findByEmail("Alice@Peer.FR")).thenReturn(Optional.of(mixedUser));
        when(members.findByUserId(3L)).thenReturn(Optional.of(inactive));
        assertThat(service.standing(1L, 20L).standing()).isEqualTo(NetworkInvitationDtos.Standing.INVITABLE);

        // list: empty list, plus invitations with joined, declined, anonymized, null client, null/blank email
        when(invitations.findByInviterIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of());
        assertThat(service.list(1L)).isEmpty();

        Contact anon = new Contact();
        anon.setId(31L);
        anon.setAnonymizedAt(LocalDateTime.of(2026, 5, 1, 0, 0));
        Contact noEmail = new Contact();
        noEmail.setId(32L);
        noEmail.setEmail(null);
        Contact blankEmail = new Contact();
        blankEmail.setId(33L);
        blankEmail.setEmail("  ");
        Contact valid = new Contact();
        valid.setId(34L);
        valid.setEmail("ok@peer.fr");
        valid.setFirstName("Bob");

        NetworkInvitation iAnon = new NetworkInvitation();
        iAnon.setId(201L);
        iAnon.setContactId(31L);
        iAnon.setEmailHash("h1");
        NetworkInvitation iNoEmail = new NetworkInvitation();
        iNoEmail.setId(202L);
        iNoEmail.setContactId(32L);
        iNoEmail.setEmailHash("h2");
        NetworkInvitation iBlankEmail = new NetworkInvitation();
        iBlankEmail.setId(203L);
        iBlankEmail.setContactId(33L);
        iBlankEmail.setEmailHash("h3");
        NetworkInvitation iJoined = new NetworkInvitation();
        iJoined.setId(204L);
        iJoined.setContactId(34L);
        iJoined.setEmailHash("h4");
        iJoined.setJoinedAt(LocalDateTime.of(2026, 6, 1, 0, 0));
        NetworkInvitation iDeclined = new NetworkInvitation();
        iDeclined.setId(205L);
        iDeclined.setContactId(34L);
        iDeclined.setEmailHash("h5");

        when(invitations.findByInviterIdOrderByCreatedAtDescIdDesc(1L))
            .thenReturn(List.of(iAnon, iNoEmail, iBlankEmail, iJoined, iDeclined));
        when(contacts.findAllById(any())).thenReturn(List.of(anon, noEmail, blankEmail, valid));
        when(optOuts.findEmailHashesByEmailHashIn(any())).thenReturn(java.util.Set.of("h5"));
        List<NetworkInvitationDtos.SentInvitation> listed = service.list(1L);
        assertThat(listed).hasSize(5).allSatisfy(s -> assertThat(s.canResend()).isFalse());
        assertThat(listed.getFirst().contactName()).isNull();

        // resend with null contact email throws; read with missing inviter returns ""
        contact.setEmail(null);
        NetworkInvitation resendNullEmail = new NetworkInvitation();
        resendNullEmail.setId(206L);
        resendNullEmail.setContactId(20L);
        resendNullEmail.setEmailHash("h6");
        when(invitations.findByIdAndInviterId(206L, 1L)).thenReturn(Optional.of(resendNullEmail));
        assertThatThrownBy(() -> service.resend(1L, 206L)).isInstanceOf(InvalidStateException.class);

        resendNullEmail.setInviterId(999L);
        when(invitations.findByToken("t-ghost")).thenReturn(Optional.of(resendNullEmail));
        when(users.findById(999L)).thenReturn(Optional.empty());
        assertThat(service.read("t-ghost").inviter()).isEmpty();

        // name() with null/blank parts; contact() with null freelance and missing contact
        inviter.setFirstName("  ");
        inviter.setLastName(null);
        resendNullEmail.setInviterId(1L);
        assertThat(service.read("t-ghost").inviter()).isEmpty();

        contact.setFreelance(null);
        assertThatThrownBy(() -> service.standing(1L, 20L)).isInstanceOf(ResourceNotFoundException.class);
        when(contacts.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.standing(1L, 404L)).isInstanceOf(ResourceNotFoundException.class);
        when(users.findById(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.standing(1L, 20L)).isInstanceOf(ResourceNotFoundException.class);
    }
}
