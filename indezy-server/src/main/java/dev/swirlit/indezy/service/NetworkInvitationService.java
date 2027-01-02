package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.NetworkInvitationDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.NetworkInvitationEmailComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.NetworkInvitation;
import dev.swirlit.indezy.model.NetworkInvitationOptOut;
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
import dev.swirlit.indezy.util.Tokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Invitations to the member network (see docs/features.md#member-network): a member emails one of their contacts, once,
 * never one who declined every invitation; the address is kept only as its hash, matched when the person joins, and the
 * member who invited them is then told. The contact is suggested to them as **In your contacts** once a member.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NetworkInvitationService {

    static final String NOT_FOUND = "No such invitation";
    /** How many contacts a member invites a day at most. */
    static final int DAILY_MAX = 20;

    private final NetworkService network;
    private final NetworkInvitationRepository invitations;
    private final NetworkInvitationOptOutRepository optOuts;
    private final NetworkMemberRepository members;
    private final ContactRepository contacts;
    private final FreelanceRepository freelances;
    private final UserRepository users;
    private final NetworkNotificationService notices;
    private final NetworkInvitationEmailComposer composer;
    private final ResendMailer mailer;
    private final Clock clock;
    private final Transactions transactions;
    private NetworkLimits limits;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLimits(NetworkLimits networkLimits) {
        this.limits = networkLimits;
    }

    /** Where one of the reader's contacts stands toward the network: a member, invited, declined, or invitable. */
    @Transactional(readOnly = true)
    public NetworkInvitationDtos.ContactStanding standing(Long userId, Long contactId) {
        network.requireMember(userId);
        return standing(userId, contact(userId, contactId));
    }

    /**
     * Emails the contact an invitation to the network, once, if they are invitable; {@value #DAILY_MAX} a day at most. The
     * invitation is saved, then emailed outside any transaction, and dropped again when the email cannot go.
     */
    public NetworkInvitationDtos.ContactStanding invite(Long userId, Long contactId) {
        record Invitation(Long id, String token, String email, String firstName, String inviter, DocumentLanguage language) {

            @Override
            public String toString() {
                return "Invitation[id=" + id + "]";
            }
        }
        Invitation invitation = transactions.write(() -> {
            network.requireMember(userId);
            if (limits != null) {
                limits.notSuspended(userId);
            }
            Contact contact = contact(userId, contactId);
            if (standing(userId, contact).standing() != NetworkInvitationDtos.Standing.INVITABLE) {
                throw new InvalidStateException("This contact cannot be invited");
            }
            if (dailyCount(userId) >= DAILY_MAX) {
                throw new TooManyRequestsException("A member invites " + DAILY_MAX + " contacts a day at most", Duration.ofDays(1));
            }
            if (!mailer.configured()) {
                throw new InvalidStateException("Email is not set up: no invitation can go");
            }
            NetworkInvitation saved = new NetworkInvitation();
            saved.setInviterId(userId);
            saved.setContactId(contactId);
            saved.setEmailHash(hash(contact.getEmail()));
            saved.setToken(Tokens.random());
            invitations.save(saved);
            User inviter = users.findById(userId).orElseThrow();
            DocumentLanguage language = "en".equalsIgnoreCase(inviter.getLanguagePreference()) ? DocumentLanguage.EN : DocumentLanguage.FR;
            return new Invitation(saved.getId(), saved.getToken(), contact.getEmail().strip(), contact.getFirstName(), name(inviter), language);
        });
        try {
            mailer.send(composer.compose(invitation.email(), invitation.firstName(), invitation.inviter(), invitation.language(),
                invitation.token(), "network-invitation-" + invitation.id()));
        } catch (MailException e) {
            // The mail provider's own words stay in the log: they may name its account or its limits.
            log.warn("The invitation of contact {} could not be emailed: {}", contactId, e.getMessage());
            transactions.run(() -> invitations.deleteById(invitation.id()));
            throw new InvalidStateException("The invitation could not be emailed: try again in a moment");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            transactions.run(() -> invitations.deleteById(invitation.id()));
            throw new InvalidStateException("The invitation could not be emailed");
        }
        log.info("Member {} invited contact {} to the network", userId, contactId);
        return transactions.read(() -> standing(userId, contact(userId, contactId)));
    }

    /** Lists all invitations sent by the member, newest first. */
    @Transactional(readOnly = true)
    public java.util.List<NetworkInvitationDtos.SentInvitation> list(Long userId) {
        network.requireMember(userId);
        java.util.List<NetworkInvitation> sent = invitations.findByInviterIdOrderByCreatedAtDescIdDesc(userId);
        java.util.Set<Long> contactIds = sent.stream().map(NetworkInvitation::getContactId).filter(Objects::nonNull).collect(Collectors.toSet());
        Long freelanceId = users.findById(userId).flatMap(user -> freelances.findByEmail(user.getEmail()))
            .map(freelance -> freelance.getId()).orElse(null);
        java.util.List<Contact> loadedContacts = contactIds.isEmpty() ? java.util.List.of() :
            (freelanceId != null ? contacts.findWithClientByIdInAndFreelanceId(contactIds, freelanceId) : contacts.findAllById(contactIds));
        if (loadedContacts.isEmpty() && !contactIds.isEmpty() && freelanceId != null) {
            loadedContacts = contacts.findAllById(contactIds);
        }
        java.util.Map<Long, Contact> byContact = loadedContacts.stream()
            .collect(Collectors.toMap(Contact::getId, contact -> contact, (first, second) -> first));
        java.util.Set<String> hashes = sent.stream().map(NetworkInvitation::getEmailHash).filter(Objects::nonNull).collect(Collectors.toSet());
        java.util.Set<String> optedOut = hashes.isEmpty() ? java.util.Set.of() : optOuts.findEmailHashesByEmailHashIn(hashes);
        return sent.stream().map(inv -> toSentDto(inv, inv.getContactId() == null ? null : byContact.get(inv.getContactId()),
            optedOut.contains(inv.getEmailHash()))).toList();
    }

    /** Re-sends an unjoined invitation if the contact still has an email, is not DNC/anonymized, and has not opted out. */
    public NetworkInvitationDtos.SentInvitation resend(Long userId, Long invitationId) {
        return resend(userId, invitationId, null);
    }

    /** Re-sends an unjoined invitation, enforcing an optional optimistic-lock version. */
    public NetworkInvitationDtos.SentInvitation resend(Long userId, Long invitationId, Long version) {
        record Resend(Long id, String token, String email, String firstName, String inviter, DocumentLanguage language, LocalDateTime previousResentAt) {

            @Override
            public String toString() {
                return "Resend[id=" + id + "]";
            }
        }
        Resend prepared = transactions.write(() -> {
            network.requireMember(userId);
            if (limits != null) {
                limits.notSuspended(userId);
            }
            NetworkInvitation existing = invitations.findByIdAndInviterId(invitationId, userId)
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
            OptimisticLocks.check(NetworkInvitation.class, invitationId, version, existing.getVersion());
            if (existing.getJoinedAt() != null) {
                throw new InvalidStateException("This contact already joined the network");
            }
            if (optOuts.existsByEmailHash(existing.getEmailHash())) {
                throw new InvalidStateException("This contact declined network invitations");
            }
            if (existing.getContactId() == null) {
                throw new InvalidStateException("The linked contact is no longer available");
            }
            Contact contact = contact(userId, existing.getContactId());
            if (isBlocked(contact)) {
                throw new InvalidStateException("This contact cannot be invited");
            }
            String email = contact.getEmail() == null ? "" : contact.getEmail().strip();
            if (email.isEmpty()) {
                throw new InvalidStateException("This contact has no email address");
            }
            if (dailyCount(userId) >= DAILY_MAX) {
                throw new TooManyRequestsException("A member invites " + DAILY_MAX + " contacts a day at most", Duration.ofDays(1));
            }
            if (!mailer.configured()) {
                throw new InvalidStateException("Email is not set up: no invitation can go");
            }
            LocalDateTime previousResentAt = existing.getResentAt();
            existing.setToken(Tokens.random());
            existing.setResentAt(LocalDateTime.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)));
            invitations.saveAndFlush(existing);
            User inviter = users.findById(userId).orElseThrow();
            DocumentLanguage language = "en".equalsIgnoreCase(inviter.getLanguagePreference()) ? DocumentLanguage.EN : DocumentLanguage.FR;
            return new Resend(existing.getId(), existing.getToken(), email, contact.getFirstName(), name(inviter), language, previousResentAt);
        });
        try {
            mailer.send(composer.compose(prepared.email(), prepared.firstName(), prepared.inviter(), prepared.language(),
                prepared.token(), "network-invitation-" + prepared.id() + "-resend-" + clock.millis()));
        } catch (MailException e) {
            log.warn("The resent invitation {} could not be emailed: {}", invitationId, e.getMessage());
            transactions.run(() -> invitations.findById(prepared.id()).ifPresent(inv -> inv.setResentAt(prepared.previousResentAt())));
            throw new InvalidStateException("The invitation could not be emailed: try again in a moment");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            transactions.run(() -> invitations.findById(prepared.id()).ifPresent(inv -> inv.setResentAt(prepared.previousResentAt())));
            throw new InvalidStateException("The invitation could not be emailed");
        }
        return transactions.read(() -> {
            NetworkInvitation updated = invitations.findByIdAndInviterId(invitationId, userId)
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
            Contact contact = updated.getContactId() == null ? null : contacts.findById(updated.getContactId()).orElse(null);
            return toSentDto(updated, contact);
        });
    }

    /** Cancels an unjoined invitation owned by the member so the contact can be left uninvited or invited later. */
    @Transactional
    public void cancel(Long userId, Long invitationId) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        NetworkInvitation existing = invitations.findByIdAndInviterId(invitationId, userId)
            .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        if (existing.getJoinedAt() != null) {
            throw new InvalidStateException("A joined invitation cannot be cancelled");
        }
        invitations.delete(existing);
    }

    /** An invitation as the person invited reads it from its link. */
    @Transactional(readOnly = true)
    public NetworkInvitationDtos.PublicInvitation read(String token) {
        NetworkInvitation invitation = invitations.findByToken(token).orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        String inviter = users.findById(invitation.getInviterId()).map(NetworkInvitationService::name).orElse("");
        return new NetworkInvitationDtos.PublicInvitation(inviter, optOuts.existsByEmailHash(invitation.getEmailHash()));
    }

    /** The person invited declines every invitation to the network: no member invites the address again. */
    @RetriedOnRace
    @Transactional
    public NetworkInvitationDtos.PublicInvitation decline(String token) {
        NetworkInvitation invitation = invitations.findByToken(token).orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        if (!optOuts.existsByEmailHash(invitation.getEmailHash())) {
            NetworkInvitationOptOut optOut = new NetworkInvitationOptOut();
            optOut.setEmailHash(invitation.getEmailHash());
            optOuts.save(optOut);
            log.info("An address declined the network's invitations");
        }
        return read(token);
    }

    /** A new member was invited: each member who invited them is told. */
    @EventListener
    public void joined(NetworkMemberJoined joined) {
        users.findById(joined.userId()).map(User::getEmail).map(NetworkInvitationService::hash).ifPresent(hash -> {
            List<NetworkInvitation> pending = invitations.findByEmailHashAndJoinedAtIsNull(hash);
            if (pending.isEmpty()) {
                return;
            }
            LocalDateTime now = LocalDateTime.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS));
            pending.forEach(invitation -> invitation.setJoinedAt(now));
            List<Long> inviterIds = pending.stream().map(NetworkInvitation::getInviterId).toList();
            notices.notifyMany(inviterIds, joined.userId(), NetworkNotificationType.INVITE_JOINED, null, null);
        });
    }

    private NetworkInvitationDtos.ContactStanding standing(Long userId, Contact contact) {
        if (isBlocked(contact)) {
            return new NetworkInvitationDtos.ContactStanding(NetworkInvitationDtos.Standing.DO_NOT_CONTACT, null, null, null);
        }
        String email = contact.getEmail() == null ? "" : contact.getEmail().strip();
        if (email.isEmpty()) {
            return new NetworkInvitationDtos.ContactStanding(NetworkInvitationDtos.Standing.NO_EMAIL, null, null, null);
        }
        Optional<String> handle = users.findByEmail(email.toLowerCase(Locale.ROOT)).or(() -> users.findByEmail(email))
            .flatMap(user -> members.findByUserId(user.getId())).filter(NetworkMember::isActive).map(NetworkMember::getHandle);
        if (handle.isPresent()) {
            return new NetworkInvitationDtos.ContactStanding(NetworkInvitationDtos.Standing.MEMBER, null, handle.get(), null);
        }
        String hash = hash(email);
        if (optOuts.existsByEmailHash(hash)) {
            return new NetworkInvitationDtos.ContactStanding(NetworkInvitationDtos.Standing.DECLINED, null, null, null);
        }
        return invitations.findFirstByInviterIdAndEmailHash(userId, hash)
            .map(invitation -> new NetworkInvitationDtos.ContactStanding(NetworkInvitationDtos.Standing.INVITED,
                invitation.getResentAt() != null ? invitation.getResentAt() : invitation.getCreatedAt(), null, invitation.getId(),
                invitation.getVersion()))
            .orElseGet(() -> new NetworkInvitationDtos.ContactStanding(NetworkInvitationDtos.Standing.INVITABLE, null, null, null));
    }

    private long dailyCount(Long userId) {
        LocalDateTime since = LocalDateTime.now(clock.withZone(java.time.ZoneId.systemDefault())).minusDays(1);
        return invitations.countByInviterIdAndCreatedAtAfter(userId, since) + invitations.countByInviterIdAndResentAtAfter(userId, since);
    }

    private static boolean isBlocked(Contact contact) {
        return Boolean.TRUE.equals(contact.getDoNotContact()) || contact.getAnonymizedAt() != null;
    }

    private NetworkInvitationDtos.SentInvitation toSentDto(NetworkInvitation invitation, Contact contact) {
        return toSentDto(invitation, contact, optOuts.existsByEmailHash(invitation.getEmailHash()));
    }

    private NetworkInvitationDtos.SentInvitation toSentDto(NetworkInvitation invitation, Contact contact, boolean declined) {
        String contactName = contact != null && contact.getAnonymizedAt() == null ? contact.getFullName() : null;
        String companyName = contact != null && contact.getClient() != null ? contact.getClient().getCompanyName() : null;
        boolean canResend = invitation.getJoinedAt() == null && !declined && contact != null &&
            !isBlocked(contact) && contact.getEmail() != null && !contact.getEmail().isBlank();
        return new NetworkInvitationDtos.SentInvitation(invitation.getId(), invitation.getContactId(), contactName,
            companyName, invitation.getCreatedAt(), invitation.getResentAt(), invitation.getJoinedAt(), declined, canResend,
            invitation.getVersion());
    }

    /** One of the reader's workspace contacts; not found otherwise. */
    private Contact contact(Long userId, Long contactId) {
        Long freelanceId = users.findById(userId).flatMap(user -> freelances.findByEmail(user.getEmail())).map(freelance -> freelance.getId())
            .orElseThrow(() -> new ResourceNotFoundException("No such contact"));
        return contacts.findById(contactId).filter(contact -> contact.getFreelance() != null && freelanceId.equals(contact.getFreelance().getId()))
            .orElseThrow(() -> new ResourceNotFoundException("No such contact"));
    }

    private static String name(User user) {
        return Stream.of(user.getFirstName(), user.getLastName()).filter(Objects::nonNull).map(String::strip).filter(part -> !part.isEmpty())
            .collect(Collectors.joining(" "));
    }

    /** The SHA-256 of an address, lower-case, in hexadecimal. */
    public static String hash(String email) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(email.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
