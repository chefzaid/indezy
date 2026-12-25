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

        // Joined event notifies inviter
        User joinedUser = new User();
        joinedUser.setId(55L);
        joinedUser.setEmail("alice@peer.fr");
        when(users.findById(55L)).thenReturn(Optional.of(joinedUser));
        NetworkInvitation pending = new NetworkInvitation();
        pending.setInviterId(1L);
        when(invitations.findByEmailHashAndJoinedAtIsNull(hash)).thenReturn(List.of(pending));
        service.joined(new NetworkMemberJoined(55L));
        verify(notices).notify(1L, 55L, NetworkNotificationType.INVITE_JOINED, null);

        when(invitations.findByToken("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.read("missing")).isInstanceOf(ResourceNotFoundException.class);
    }
}
