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

import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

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
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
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
                .orElseGet(() -> suggestion(user)), found.map(NetworkService::fields).orElse(ALL_SHOWN),
                found.map(NetworkService::availability).orElse(AUTO), null,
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
        members.findByUserId(userId).filter(NetworkMember::isActive).ifPresent(member -> {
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
        Map<Long, User> owners = new HashMap<>();
        users.findAllById(many.stream().map(NetworkMember::getUserId).distinct().toList()).stream()
            .filter(User::isActive).forEach(owner -> owners.put(owner.getId(), owner));
        Set<String> emails = new HashSet<>();
        many.stream().filter(member -> owners.containsKey(member.getUserId()) && (member.getVerifiedSiret() != null || member.isShowAvailability()))
            .map(member -> owners.get(member.getUserId()).getEmail()).filter(Objects::nonNull).forEach(emails::add);
        Map<String, Freelance> workspaces = new HashMap<>();
        if (!emails.isEmpty()) {
            freelances.findByEmailIn(emails).forEach(freelance -> workspaces.putIfAbsent(freelance.getEmail(), freelance));
        }
        Map<Long, List<Project>> won = new HashMap<>();
        if (!workspaces.isEmpty()) {
            projects.findByFreelanceIdInAndStatus(workspaces.values().stream().map(Freelance::getId).toList(), ProjectStatus.WON)
                .forEach(project -> won.computeIfAbsent(project.getFreelance().getId(), key -> new ArrayList<>()).add(project));
        }
        Workspace preloaded = new Workspace() {
            @Override
            public Optional<Freelance> of(User user) {
                return Optional.ofNullable(workspaces.get(user.getEmail()));
            }

            @Override
            public List<Project> won(Freelance freelance) {
                return won.getOrDefault(freelance.getId(), List.of());
            }
        };
        Map<Long, NetworkDtos.MemberCard> cards = new java.util.LinkedHashMap<>();
        many.forEach(member -> {
            User owner = owners.get(member.getUserId());
            if (owner != null) {
                cards.put(member.getUserId(), card(member, owner, preloaded));
            }
        });
        return cards;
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

    /** How a card reads its owner's workspace and missions won: one account at a time, or read beforehand for many. */
    private interface Workspace {
        Optional<Freelance> of(User user);

        List<Project> won(Freelance freelance);
    }

    /** The workspace and missions of one account, read when asked. */
    private final Workspace oneByOne = new Workspace() {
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

    /** The first name as a handle, then with the last name's initial or a number until one is free, a long name cut to make room. */
    private String suggestion(User user) {
        String first = plain(user.getFirstName());
        String base = first.length() >= 3 && Character.isLetter(first.charAt(0)) ? first : "member" + first;
        String last = plain(user.getLastName());
        return Stream.concat(Stream.of(fit(base, ""), fit(base, last.isEmpty() ? "" : "_" + last.charAt(0))),
                Stream.iterate(2, number -> number + 1).limit(98).map(number -> fit(base, String.valueOf(number))))
            .filter(candidate -> available(user.getId(), candidate)).findFirst().orElse("member" + user.getId());
    }

    /** The stem cut so that, with its suffix, it holds in a handle. */
    private static String fit(String stem, String suffix) {
        return stem.substring(0, Math.min(stem.length(), NetworkMember.HANDLE_MAX - suffix.length())) + suffix;
    }

    /** Lower-case letters and digits alone, accents dropped ({@code Léa-Marie} reads {@code leamarie}). */
    private static String plain(String name) {
        String stripped = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return stripped.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private NetworkDtos.Membership membership(NetworkMember member, User user) {
        return new NetworkDtos.Membership(true, member.getHandle(), fields(member), availability(member), card(member, user),
            member.isPrivate(), member.isEsnSuggestions(), member.isContactSuggestions(), member.getVersion());
    }

    private static NetworkDtos.Availability availability(NetworkMember member) {
        return new NetworkDtos.Availability(Objects.requireNonNullElse(member.getAvailabilityMode(), NetworkAvailability.AUTO),
            member.getAvailabilityDate());
    }

    private static NetworkDtos.Fields fields(NetworkMember member) {
        return new NetworkDtos.Fields(member.isShowPhoto(), member.isShowHeadline(), member.isShowStack(), member.isShowLocation(),
            member.isShowAvailability(), member.isShowLanguages(), member.isRemote());
    }

    private NetworkDtos.MemberCard card(NetworkMember member, User user) {
        return card(member, user, oneByOne);
    }

    private NetworkDtos.MemberCard card(NetworkMember member, User user, Workspace workspace) {
        NetworkDtos.Availability shown = member.isShowAvailability() ? shownAvailability(member, user, workspace) : null;
        String avatar = user.getAvatarImage() != null ? user.getAvatarImage() : PublicProfileService.webLink(user.getAvatar());
        return new NetworkDtos.MemberCard(member.getHandle(), user.getFirstName(), user.getLastName(), member.isShowPhoto() ? avatar : null,
            member.isShowHeadline() ? user.getPosition() : null, member.isShowStack() ? user.getSkills() : List.of(),
            member.isShowLocation() ? user.getCity() : null, member.isRemote(), shown == null ? null : shown.mode(),
            shown == null ? null : shown.date(), member.isShowLanguages() ? user.getLanguages() : List.of(),
            member.getVerifiedSiret() != null && member.getVerifiedSiret().equals(workspace.of(user).map(Freelance::getBilling)
                .map(BillingIdentity::getSiret).orElse(null)));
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
        Claim claim = transactions.read(() -> {
            notSuspended(requireMember(userId));
            User user = user(userId);
            String siret = siret(user).orElseThrow(() -> new InvalidStateException("Add your SIRET in Profile → Billing to be verified"));
            return new Claim(siret, upper(user.getFirstName()), upper(user.getLastName()));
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
        if (last.isEmpty() || registration.people().stream().map(NetworkService::upper)
                .noneMatch(person -> person.contains(last) && (first.isEmpty() || person.contains(first)))) {
            throw new InvalidStateException("The registry names someone else for this SIRET");
        }
        return transactions.write(() -> {
            NetworkMember member = requireMember(userId);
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
    }

    /** Upper-case letters and single spaces, accents dropped, to compare names as the registry writes them. */
    private static String upper(String name) {
        String stripped = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return stripped.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]+", " ").strip();
    }

    /**
     * The availability the card tells: as set, an availability day past reading as now; or, automatic, on the won mission
     * running today until its last day (none said for an open-ended one), else available from the profile's day, else none.
     */
    private NetworkDtos.Availability shownAvailability(NetworkMember member, User user, Workspace workspace) {
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        NetworkAvailability mode = Objects.requireNonNullElse(member.getAvailabilityMode(), NetworkAvailability.AUTO);
        if (mode == NetworkAvailability.AVAILABLE) {
            LocalDate from = member.getAvailabilityDate();
            return new NetworkDtos.Availability(mode, from == null || !from.isAfter(today) ? null : from);
        }
        if (mode != NetworkAvailability.AUTO) {
            return new NetworkDtos.Availability(mode, member.getAvailabilityDate());
        }
        Optional<Freelance> freelance = workspace.of(user);
        List<Project> running = freelance.map(workspace::won).orElse(List.of()).stream()
            .filter(project -> project.getStatus() == ProjectStatus.WON && project.getStartDate() != null && !project.getStartDate().isAfter(today))
            .filter(project -> project.lastDay() == null || !project.lastDay().isBefore(today)).toList();
        if (!running.isEmpty()) {
            LocalDate until = running.stream().anyMatch(project -> project.lastDay() == null) ? null :
                running.stream().map(Project::lastDay).max(Comparator.naturalOrder()).orElseThrow();
            return new NetworkDtos.Availability(NetworkAvailability.ON_MISSION, until);
        }
        LocalDate from = freelance.map(Freelance::getAvailabilityDate).orElse(null);
        return from == null ? null : new NetworkDtos.Availability(NetworkAvailability.AVAILABLE, from.isAfter(today) ? from : null);
    }

    private User user(Long userId) {
        return users.findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
    }
}
