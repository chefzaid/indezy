package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.ServiceUnavailableException;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.NetworkAvailability;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The member network (see docs/features.md#member-network): joining is each account's choice, with a handle unique among
 * members and a member card built from the profile, each field shown or hidden. Leaving hides the card at once; the
 * handle stays the account's for its return. Only members see members.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NetworkService {

    static final String NOT_FOUND = "No member with this handle";
    static final String BANNED = "The moderators ended this account's membership";
    /** Handles that would pass for Indezy itself, or for a page. */
    static final Set<String> RESERVED = Set.of("admin", "administrator", "indezy", "support", "help", "moderator", "moderation",
        "network", "settings", "system", "root", "null", "undefined", "me", "you", "team", "staff", "official");
    private static final java.util.regex.Pattern HANDLE = java.util.regex.Pattern.compile(NetworkDtos.HANDLE);
    private static final NetworkDtos.Fields ALL_SHOWN = new NetworkDtos.Fields(true, true, true, true, true, true, false);
    private static final NetworkDtos.Availability AUTO = new NetworkDtos.Availability(NetworkAvailability.AUTO, null);

    private final NetworkMemberRepository members;
    private final UserRepository users;
    private final FreelanceRepository freelances;
    private final ProjectRepository projects;
    private final CompanyDirectory directory;
    private final Clock clock;
    private final ApplicationEventPublisher publisher;
    private final Transactions transactions;

    @Transactional(readOnly = true)
    public NetworkDtos.Membership membership(Long userId) {
        User user = user(userId);
        // Read once: a member who left keeps their settings for when they come back.
        Optional<NetworkMember> found = members.findByUserId(userId);
        return found.filter(NetworkMember::isActive).map(member -> membership(member, user))
            .orElseGet(() -> new NetworkDtos.Membership(false, found.map(NetworkMember::getHandle)
                .orElseGet(() -> NetworkCardBuilder.suggestion(user, candidate -> available(user.getId(), candidate))),
                found.map(NetworkCardBuilder::fields).orElse(ALL_SHOWN),
                found.map(NetworkCardBuilder::availability).orElse(AUTO), null,
                found.map(NetworkMember::isPrivate).orElse(false),
                found.map(NetworkMember::isEsnSuggestions).orElse(false),
                found.map(NetworkMember::isContactSuggestions).orElse(true),
                found.map(NetworkMember::getVersion).orElse(null)));
    }

    /** Joins with the handle and the fields chosen, or changes them; a handle another member holds is refused. */
    @dev.swirlit.indezy.config.RetriedOnRace
    @Transactional
    public NetworkDtos.Membership join(Long userId, NetworkDtos.Join request) {
        User user = user(userId);
        String handle = request.handle();
        if (!available(userId, handle)) {
            throw new InvalidStateException("The handle @" + handle + " is already taken");
        }
        NetworkMember member = members.findByUserId(userId).orElseGet(NetworkMember::new);
        if (member.getBannedAt() != null) {
            throw new InvalidStateException(BANNED);
        }
        notSuspended(member);
        boolean first = member.getId() == null;
        if (!first) {
            OptimisticLocks.check(NetworkMember.class, member.getId(), request.version(), member.getVersion());
        }
        if (first || !member.isActive()) {
            member.setJoinedAt(clock.instant());
            log.info("Account {} joined the network", userId);
        }
        member.setUserId(userId);
        member.setHandle(handle);
        member.setActive(true);
        NetworkDtos.Fields fields = request.fields();
        member.setShowPhoto(fields.photo());
        member.setShowHeadline(fields.headline());
        member.setShowStack(fields.stack());
        member.setShowLocation(fields.location());
        member.setShowAvailability(fields.availability());
        member.setShowLanguages(fields.languages());
        member.setRemote(fields.remote());
        NetworkDtos.Availability availability = Objects.requireNonNullElse(request.availability(), AUTO);
        member.setAvailabilityMode(availability.mode());
        boolean dated = availability.mode() == NetworkAvailability.AVAILABLE || availability.mode() == NetworkAvailability.ON_MISSION;
        member.setAvailabilityDate(dated ? availability.date() : null);
        NetworkMember saved = members.saveAndFlush(member);
        if (first) {
            publisher.publishEvent(new NetworkMemberJoined(userId));
        }
        return membership(saved, user);
    }

    /** Leaves: the card is no longer shown to anyone. */
    @Transactional
    public void leave(Long userId) {
        leave(userId, null);
    }

    /** Leaves the network, enforcing an optional optimistic-lock version on the member row. */
    @Transactional
    public void leave(Long userId, Long version) {
        members.findByUserId(userId).filter(NetworkMember::isActive).ifPresent(member -> {
            OptimisticLocks.check(NetworkMember.class, member.getId(), version, member.getVersion());
            member.setActive(false);
            members.saveAndFlush(member);
            log.info("Account {} left the network", userId);
        });
    }

    /** Whether the account can take the handle: well formed, not reserved, and no other member's. */
    @Transactional(readOnly = true)
    public NetworkDtos.HandleAvailability availability(Long userId, String handle) {
        String normalized = handle == null ? "" : handle.strip().toLowerCase(Locale.ROOT);
        return new NetworkDtos.HandleAvailability(normalized, available(userId, normalized));
    }

    /** A member's card, for members only; a former member, like an unknown handle, is not found. */
    @Transactional(readOnly = true)
    public NetworkDtos.MemberCard card(Long viewerId, String handle) {
        requireMember(viewerId);
        return card(activeMember(handle));
    }

    /** The viewer's own membership, refused until the account joins and while active: only active members see members. */
    NetworkMember requireMember(Long userId) {
        return members.findActiveMember(userId)
            .orElseThrow(() -> new InvalidStateException("Join the network to see its members"));
    }

    private void notSuspended(NetworkMember member) {
        if (member.getSuspendedUntil() != null && member.getSuspendedUntil().isAfter(clock.instant())) {
            throw new InvalidStateException("The moderators suspended this account's membership");
        }
    }

    /** Turns on or off the suggestions of members who went through the same ESNs, both ways. */
    @Transactional
    public NetworkDtos.Membership setEsnSuggestions(Long userId, boolean on) {
        return setEsnSuggestions(userId, on, null);
    }

    /** Turns on or off the suggestions of members who went through the same ESNs, enforcing an optional optimistic-lock version. */
    @Transactional
    public NetworkDtos.Membership setEsnSuggestions(Long userId, boolean on, Long version) {
        NetworkMember member = requireMember(userId);
        notSuspended(member);
        OptimisticLocks.check(NetworkMember.class, member.getId(), version, member.getVersion());
        member.setEsnSuggestions(on);
        members.saveAndFlush(member);
        return membership(member, user(userId));
    }

    /** Turns on or off the suggestions by workspace contacts (matched on the sign-in address), both ways. */
    @Transactional
    public NetworkDtos.Membership setContactSuggestions(Long userId, boolean on) {
        return setContactSuggestions(userId, on, null);
    }

    /** Turns on or off the suggestions by workspace contacts, enforcing an optional optimistic-lock version. */
    @Transactional
    public NetworkDtos.Membership setContactSuggestions(Long userId, boolean on, Long version) {
        NetworkMember member = requireMember(userId);
        notSuspended(member);
        OptimisticLocks.check(NetworkMember.class, member.getId(), version, member.getVersion());
        member.setContactSuggestions(on);
        members.saveAndFlush(member);
        return membership(member, user(userId));
    }

    /**
     * **Open to work** in one click: the card says available now (its badge shown wherever members show), or goes back to
     * the availability the won missions tell.
     */
    @Transactional
    public NetworkDtos.Membership setOpenToWork(Long userId, boolean on) {
        return setOpenToWork(userId, on, null);
    }

    /** Turns Open to work on or off, enforcing an optional optimistic-lock version. */
    @Transactional
    public NetworkDtos.Membership setOpenToWork(Long userId, boolean on, Long version) {
        NetworkMember member = requireMember(userId);
        notSuspended(member);
        OptimisticLocks.check(NetworkMember.class, member.getId(), version, member.getVersion());
        member.setAvailabilityMode(on ? NetworkAvailability.AVAILABLE : NetworkAvailability.AUTO);
        member.setAvailabilityDate(null);
        member.setShowAvailability(member.isShowAvailability() || on);
        members.saveAndFlush(member);
        return membership(member, user(userId));
    }

    /** Whether the account is active and in the network. */
    boolean isMember(Long userId) {
        return members.findActiveMember(userId).isPresent();
    }

    /** The account's handle, if it ever joined. */
    Optional<String> handle(Long userId) {
        return members.findByUserId(userId).map(NetworkMember::getHandle);
    }

    /** Handles of many accounts, by user id, read together. */
    Map<Long, String> handles(java.util.Collection<Long> userIds) {
        List<Long> distinct = userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> found = new HashMap<>();
        members.findByUserIdIn(distinct).forEach(member -> found.put(member.getUserId(), member.getHandle()));
        return found;
    }

    /** Active members with active accounts matching the given lower-case handles, keyed by handle. */
    Map<String, NetworkMember> activeMembersByHandle(java.util.Collection<String> handles) {
        List<String> distinct = handles.stream().filter(Objects::nonNull).map(h -> h.toLowerCase(Locale.ROOT)).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        List<NetworkMember> active = members.findByHandleInAndActiveTrue(distinct);
        if (active.isEmpty()) {
            return Map.of();
        }
        Set<Long> activeUsers = new HashSet<>();
        users.findAllById(active.stream().map(NetworkMember::getUserId).distinct().toList()).stream()
            .filter(User::isActive).forEach(u -> activeUsers.add(u.getId()));
        Map<String, NetworkMember> result = new HashMap<>();
        for (NetworkMember member : active) {
            if (activeUsers.contains(member.getUserId())) {
                result.put(member.getHandle(), member);
            }
        }
        return result;
    }

    /** The member holding the handle, still in the network and with an active account; not found otherwise. */
    NetworkMember activeMember(String handle) {
        if (handle == null || handle.isBlank()) {
            throw new ResourceNotFoundException(NOT_FOUND);
        }
        return members.findByHandle(handle.toLowerCase(Locale.ROOT)).filter(NetworkMember::isActive)
            .filter(member -> users.findById(member.getUserId()).filter(User::isActive).isPresent())
            .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
    }

    /** The member's card as members see it. */
    NetworkDtos.MemberCard card(NetworkMember member) {
        return card(member, user(member.getUserId()));
    }

    /** The member's card, unless the account is gone, deleted or disabled. */
    Optional<NetworkDtos.MemberCard> liveCard(NetworkMember member) {
        return users.findById(member.getUserId()).filter(User::isActive).map(owner -> card(member, owner));
    }

    /**
     * As {@link #liveCard} for many members, by user id, the members whose account is gone, deleted or disabled left out:
     * the accounts, the workspaces and the missions won read once for them all rather than member by member.
     */
    Map<Long, NetworkDtos.MemberCard> liveCards(java.util.Collection<NetworkMember> many) {
        return NetworkCardBuilder.liveCards(many, new NetworkCardBuilder.BatchDeps(users, freelances, projects, clock));
    }

    /** The cards of these accounts' active memberships, by user id, read together; an account without one left out. */
    Map<Long, NetworkDtos.MemberCard> activeCards(java.util.Collection<Long> userIds) {
        List<Long> distinct = userIds.stream().filter(Objects::nonNull).distinct().toList();
        return distinct.isEmpty() ? Map.of() : liveCards(members.findByUserIdInAndActiveTrue(distinct));
    }

    /** The live cards of these members, in their order, read together; a member whose account is gone left out. */
    List<NetworkDtos.MemberCard> liveCardsOf(List<NetworkMember> listed) {
        Map<Long, NetworkDtos.MemberCard> cards = liveCards(listed);
        return listed.stream().map(member -> cards.get(member.getUserId())).filter(Objects::nonNull).toList();
    }

    /** The workspace and missions of one account, read when asked. */
    private final NetworkCardBuilder.Workspace oneByOne = new NetworkCardBuilder.Workspace() {
        @Override
        public Optional<Freelance> of(User user) {
            return freelances.findByEmail(user.getEmail());
        }

        @Override
        public List<Project> won(Freelance freelance) {
            return projects.findByFreelanceIdAndStatus(freelance.getId(), ProjectStatus.WON);
        }
    };

    private boolean available(Long userId, String handle) {
        return handle != null && HANDLE.matcher(handle).matches() && !RESERVED.contains(handle) &&
            members.findByHandle(handle).filter(holder -> !holder.getUserId().equals(userId)).isEmpty();
    }

    private NetworkDtos.Membership membership(NetworkMember member, User user) {
        return new NetworkDtos.Membership(true, member.getHandle(), NetworkCardBuilder.fields(member),
            NetworkCardBuilder.availability(member), card(member, user),
            member.isPrivate(), member.isEsnSuggestions(), member.isContactSuggestions(), member.getVersion());
    }

    private NetworkDtos.MemberCard card(NetworkMember member, User user) {
        return NetworkCardBuilder.card(member, user, oneByOne, clock);
    }

    /** The SIRET of the account's billing identity, if it set one. */
    Optional<String> siret(User user) {
        return freelances.findByEmail(user.getEmail()).map(Freelance::getBilling).map(BillingIdentity::getSiret);
    }

    /**
     * Verifies the member against the public registry: their billing SIRET must be an active establishment whose legal
     * unit names them (the entrepreneur of an EI, an executive of a company), first and last name, accents and case aside.
     * The registry is asked outside any transaction: it can take seconds.
     */
    public NetworkDtos.Membership verify(Long userId) {
        return verify(userId, null);
    }

    /** Verifies the member's billing SIRET against the public registry, enforcing an optional optimistic-lock version. */
    public NetworkDtos.Membership verify(Long userId, Long version) {
        Claim claim = transactions.read(() -> {
            NetworkMember member = requireMember(userId);
            notSuspended(member);
            OptimisticLocks.check(NetworkMember.class, member.getId(), version, member.getVersion());
            User user = user(userId);
            String siret = siret(user).orElseThrow(() -> new InvalidStateException("Add your SIRET in Profile → Billing to be verified"));
            return new Claim(siret, NetworkCardBuilder.upper(user.getFirstName()), NetworkCardBuilder.upper(user.getLastName()));
        });
        String siret = claim.siret();
        CompanyDirectory.Registration registration;
        try {
            registration = directory.registration(siret)
                .filter(found -> found.active() && found.establishmentActive())
                .orElseThrow(() -> new InvalidStateException("The registry has no active establishment with this SIRET"));
        } catch (CompanyDirectory.UnavailableException e) {
            throw new ServiceUnavailableException(e.getMessage(), e);
        }
        String first = claim.first();
        String last = claim.last();
        if (last.isEmpty() || registration.people().stream().map(NetworkCardBuilder::upper)
                .noneMatch(person -> person.contains(last) && (first.isEmpty() || person.contains(first)))) {
            throw new InvalidStateException("The registry names someone else for this SIRET");
        }
        return transactions.write(() -> {
            NetworkMember member = requireMember(userId);
            notSuspended(member);
            OptimisticLocks.check(NetworkMember.class, member.getId(), version, member.getVersion());
            User user = user(userId);
            // The SIRET verified is the one the registry was asked about, though the billing may have changed meanwhile.
            member.setVerifiedSiret(siret);
            member.setVerifiedAt(clock.instant());
            members.saveAndFlush(member);
            log.info("Account {} verified its SIRET for the network", userId);
            return membership(member, user);
        });
    }

    /** Who the member says they are: their billing SIRET and their names as the registry writes them. */
    private record Claim(String siret, String first, String last) {

        @Override
        public String toString() {
            return "Claim[…]";
        }
    }

    private User user(Long userId) {
        return users.findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
    }
}
