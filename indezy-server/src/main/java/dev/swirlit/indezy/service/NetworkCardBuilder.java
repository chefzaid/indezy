package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.NetworkAvailability;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;

import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Member-card building, batch workspace/mission preloading, availability derivation and handle suggestion helpers
 * extracted from {@link NetworkService}.
 */
final class NetworkCardBuilder {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private NetworkCardBuilder() {
    }

    /** How a card reads its owner's workspace and missions won: one account at a time, or read beforehand for many. */
    interface Workspace {
        Optional<Freelance> of(User user);

        List<Project> won(Freelance freelance);
    }

    /** Dependencies for batch preloading live member cards. */
    record BatchDeps(UserRepository users, FreelanceRepository freelances, ProjectRepository projects, Clock clock) {
    }

    static Map<Long, NetworkDtos.MemberCard> liveCards(Collection<NetworkMember> many, BatchDeps deps) {
        Map<Long, User> owners = new HashMap<>();
        deps.users().findAllById(many.stream().map(NetworkMember::getUserId).distinct().toList()).stream()
            .filter(User::isActive).forEach(owner -> owners.put(owner.getId(), owner));
        Set<String> emails = new HashSet<>();
        many.stream().filter(member -> owners.containsKey(member.getUserId()) && (member.getVerifiedSiret() != null || member.isShowAvailability()))
            .map(member -> owners.get(member.getUserId()).getEmail()).filter(Objects::nonNull).forEach(emails::add);
        Map<String, Freelance> workspaces = new HashMap<>();
        if (!emails.isEmpty()) {
            deps.freelances().findByEmailIn(emails).forEach(freelance -> workspaces.putIfAbsent(freelance.getEmail(), freelance));
        }
        Map<Long, List<Project>> won = new HashMap<>();
        if (!workspaces.isEmpty()) {
            deps.projects().findByFreelanceIdInAndStatus(workspaces.values().stream().map(Freelance::getId).toList(), ProjectStatus.WON)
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
        Map<Long, NetworkDtos.MemberCard> cards = new LinkedHashMap<>();
        many.forEach(member -> {
            User owner = owners.get(member.getUserId());
            if (owner != null) {
                cards.put(member.getUserId(), card(member, owner, preloaded, deps.clock()));
            }
        });
        return cards;
    }

    static NetworkDtos.MemberCard card(NetworkMember member, User user, Workspace workspace, Clock clock) {
        NetworkDtos.Availability shown = member.isShowAvailability() ? shownAvailability(member, user, workspace, clock) : null;
        String avatar = user.getAvatarImage() != null ? user.getAvatarImage() : PublicProfileService.webLink(user.getAvatar());
        return new NetworkDtos.MemberCard(member.getHandle(), user.getFirstName(), user.getLastName(), member.isShowPhoto() ? avatar : null,
            member.isShowHeadline() ? user.getPosition() : null, member.isShowStack() ? user.getSkills() : List.of(),
            member.isShowLocation() ? user.getCity() : null, member.isRemote(), shown == null ? null : shown.mode(),
            shown == null ? null : shown.date(), member.isShowLanguages() ? user.getLanguages() : List.of(),
            member.getVerifiedSiret() != null && member.getVerifiedSiret().equals(workspace.of(user).map(Freelance::getBilling)
                .map(BillingIdentity::getSiret).orElse(null)));
    }

    static NetworkDtos.Availability availability(NetworkMember member) {
        return new NetworkDtos.Availability(Objects.requireNonNullElse(member.getAvailabilityMode(), NetworkAvailability.AUTO),
            member.getAvailabilityDate());
    }

    static NetworkDtos.Fields fields(NetworkMember member) {
        return new NetworkDtos.Fields(member.isShowPhoto(), member.isShowHeadline(), member.isShowStack(), member.isShowLocation(),
            member.isShowAvailability(), member.isShowLanguages(), member.isRemote());
    }

    /**
     * The availability the card tells: as set, an availability day past reading as now; or, automatic, on the won mission
     * running today until its last day (none said for an open-ended one), else available from the profile's day, else none.
     */
    static NetworkDtos.Availability shownAvailability(NetworkMember member, User user, Workspace workspace, Clock clock) {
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

    /** The first name as a handle, then with the last name's initial or a number until one is free, a long name cut to make room. */
    static String suggestion(User user, Predicate<String> available) {
        String first = plain(user.getFirstName());
        String base = first.length() >= 3 && Character.isLetter(first.charAt(0)) ? first : "member" + first;
        String last = plain(user.getLastName());
        return Stream.concat(Stream.of(fit(base, ""), fit(base, last.isEmpty() ? "" : "_" + last.charAt(0))),
                Stream.iterate(2, number -> number + 1).limit(98).map(number -> fit(base, String.valueOf(number))))
            .filter(available).findFirst().orElse("member" + user.getId());
    }

    /** The stem cut so that, with its suffix, it holds in a handle. */
    static String fit(String stem, String suffix) {
        return stem.substring(0, Math.min(stem.length(), NetworkMember.HANDLE_MAX - suffix.length())) + suffix;
    }

    /** Lower-case letters and digits alone, accents dropped ({@code Léa-Marie} reads {@code leamarie}). */
    static String plain(String name) {
        String stripped = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return stripped.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Upper-case letters and single spaces, accents dropped, to compare names as the registry writes them. */
    static String upper(String name) {
        String stripped = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return stripped.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]+", " ").strip();
    }
}
