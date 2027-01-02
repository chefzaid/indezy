package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkMeetupDtos;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMeetupAttendee;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkMeetupAttendance;
import dev.swirlit.indezy.repository.NetworkMeetupAttendeeRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Listing, validation, and DTO projection helpers extracted from {@link NetworkMeetupService}.
 */
final class NetworkMeetupQueryAndViewHelper {

    private static final Pattern TAG = Pattern.compile("[\\p{L}\\p{N}_]{1,30}");

    private NetworkMeetupQueryAndViewHelper() {
    }

    record Dependencies(NetworkService network, NetworkMeetupRepository meetups,
                        NetworkMeetupAttendeeRepository attendees, NetworkRestrictionRepository restrictions,
                        AdminService admin) {
    }

    record ListQuery(Long userId, NetworkMeetupService.Scope scope, String tag, String typed, int page,
                     LocalDateTime now) {
    }

    static NetworkMeetupDtos.Meetups list(Dependencies deps, ListQuery listQuery) {
        Long userId = listQuery.userId();
        NetworkMeetupService.Scope scope = listQuery.scope();
        LocalDateTime now = listQuery.now();
        Set<Long> blocked = Set.copyOf(deps.restrictions().blockedEitherWay(userId));
        Map<Long, NetworkMeetupAttendee> mine = deps.attendees().findByUserId(userId).stream()
            .collect(Collectors.toMap(NetworkMeetupAttendee::getMeetupId, attendee -> attendee, (first, second) -> first));
        List<NetworkMeetup> candidates = switch (scope) {
            case ORGANIZED -> deps.meetups().findTop200ByOrganizerIdOrderByStartsAtDescIdDesc(userId);
            case PAST -> deps.meetups().findTop200ByStartsAtBeforeOrderByStartsAtDescIdDesc(now);
            default -> deps.meetups().findTop1000ByStartsAtAfterOrderByStartsAtAscIdAsc(now.minusHours(12));
        };
        String wanted = listQuery.tag() == null || listQuery.tag().isBlank() ? null : listQuery.tag().strip().toLowerCase(Locale.ROOT);
        String query = Optional.ofNullable(NetworkPost.fold(listQuery.typed())).orElse("").strip();
        List<NetworkMeetup> found = candidates.stream()
            .filter(meetup -> switch (scope) {
                case ORGANIZED -> true;
                case PAST -> !meetup.isCancelled() && !meetup.endsOrDefault().isAfter(now);
                default -> !meetup.isCancelled() && meetup.endsOrDefault().isAfter(now);
            })
            .filter(meetup -> scope != NetworkMeetupService.Scope.ATTENDING || mine.containsKey(meetup.getId()))
            .filter(meetup -> !blocked.contains(meetup.getOrganizerId()))
            .filter(meetup -> wanted == null || meetup.tagList().contains(wanted))
            .filter(meetup -> query.isEmpty() || NetworkPost.fold(meetup.getTitle() + " " +
                Optional.ofNullable(meetup.getDescription()).orElse("") + " " +
                Optional.ofNullable(meetup.getPlace()).orElse("") + " " + String.join(" ", meetup.tagList())).contains(query))
            .toList();
        List<Long> organizerIds = found.stream().map(NetworkMeetup::getOrganizerId).distinct().toList();
        Map<Long, NetworkDtos.MemberCard> organizers = organizerIds.isEmpty() ? Map.of() : deps.network().activeCards(organizerIds);
        List<NetworkMeetup> live = found.stream().filter(meetup -> organizers.containsKey(meetup.getOrganizerId())).toList();
        int from = (int) Math.min((long) Math.max(listQuery.page(), 0) * NetworkMeetupService.PAGE_SIZE, live.size());
        int to = Math.min(from + NetworkMeetupService.PAGE_SIZE, live.size());
        List<NetworkMeetup> slice = live.subList(from, to);
        Map<Long, long[]> counts = countsFor(deps.attendees(), slice.stream().map(NetworkMeetup::getId).toList());
        boolean administrator = deps.admin().isAdmin(userId);
        List<NetworkMeetupDtos.Meetup> shown = slice.stream().map(meetup -> view(meetup, organizers.get(meetup.getOrganizerId()),
            counts.getOrDefault(meetup.getId(), new long[2]),
            Optional.ofNullable(mine.get(meetup.getId())).map(NetworkMeetupAttendee::getStatus).orElse(null),
            userId, administrator, now)).toList();
        return new NetworkMeetupDtos.Meetups(shown, Math.max(listQuery.page(), 0), to < live.size());
    }

    static void fill(NetworkMeetup meetup, NetworkMeetupDtos.NewMeetup request, LocalDateTime now) {
        LocalDateTime startsAt = request.startsAt().withSecond(0).withNano(0);
        LocalDateTime endsAt = request.endsAt() == null ? null : request.endsAt().withSecond(0).withNano(0);
        if (!startsAt.isAfter(now)) {
            throw new IllegalArgumentException("An event starts in the future");
        }
        if (endsAt != null && !endsAt.isAfter(startsAt)) {
            throw new IllegalArgumentException("An event ends after it starts");
        }
        String place = blankToNull(request.place());
        String link = blankToNull(request.link());
        if (link != null && !web(link)) {
            throw new IllegalArgumentException("An event's link is a web address");
        }
        if (request.online() ? link == null : place == null) {
            throw new IllegalArgumentException(request.online() ? "An online event needs its link" : "An event in a place needs its address");
        }
        Set<String> tags = new LinkedHashSet<>();
        for (String tag : request.tags()) {
            String clean = tag.strip().replaceFirst("^#", "").toLowerCase(Locale.ROOT);
            if (TAG.matcher(clean).matches()) {
                tags.add(clean);
            }
        }
        meetup.setTitle(request.title().strip());
        meetup.setDescription(blankToNull(request.description()));
        meetup.setStartsAt(startsAt);
        meetup.setEndsAt(endsAt);
        meetup.setOnline(request.online());
        meetup.setPlace(request.online() ? null : place);
        meetup.setLink(link);
        meetup.setTags(tags.isEmpty() ? null : String.join(",", tags));
    }

    static List<NetworkDtos.MemberCard> cards(NetworkService network, List<NetworkMeetupAttendee> all, NetworkMeetupAttendance status) {
        List<Long> answered = all.stream().filter(attendee -> attendee.getStatus() == status)
            .map(NetworkMeetupAttendee::getUserId).toList();
        Map<Long, NetworkDtos.MemberCard> cards = network.activeCards(answered);
        return answered.stream().map(cards::get).filter(Objects::nonNull).toList();
    }

    static Map<Long, long[]> countsFor(NetworkMeetupAttendeeRepository attendees, List<Long> meetupIds) {
        if (meetupIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, long[]> counts = new HashMap<>();
        for (Object[] row : attendees.countsIn(meetupIds)) {
            long[] pair = counts.computeIfAbsent((Long) row[0], key -> new long[2]);
            pair[row[1] == NetworkMeetupAttendance.GOING ? 0 : 1] = ((Number) row[2]).longValue();
        }
        return counts;
    }

    static Optional<NetworkDtos.MemberCard> card(NetworkMemberRepository members, NetworkService network, Long userId) {
        return members.findByUserId(userId).filter(NetworkMember::isActive).flatMap(network::liveCard);
    }

    static NetworkMeetupDtos.Meetup view(NetworkMeetupAttendeeRepository attendees, NetworkMemberRepository members,
                                         NetworkService network, AdminService admin, Long userId, NetworkMeetup meetup,
                                         LocalDateTime now) {
        List<NetworkMeetupAttendee> all = attendees.findByMeetupIdOrderByCreatedAtAsc(meetup.getId());
        long going = all.stream().filter(attendee -> attendee.getStatus() == NetworkMeetupAttendance.GOING).count();
        NetworkMeetupAttendance mine = all.stream().filter(attendee -> attendee.getUserId().equals(userId))
            .map(NetworkMeetupAttendee::getStatus).findFirst().orElse(null);
        return view(meetup, card(members, network, meetup.getOrganizerId()).orElse(null),
            new long[] {going, all.size() - going}, mine, userId, admin.isAdmin(userId), now);
    }

    static NetworkMeetupDtos.Meetup view(NetworkMeetup meetup, NetworkDtos.MemberCard organizer, long[] counts,
                                         NetworkMeetupAttendance mine, Long userId, boolean administrator, LocalDateTime now) {
        boolean own = meetup.getOrganizerId().equals(userId);
        boolean open = !meetup.isCancelled() && meetup.endsOrDefault().isAfter(now);
        return new NetworkMeetupDtos.Meetup(meetup.getId(), meetup.getTitle(), meetup.getDescription(), meetup.getStartsAt(),
            meetup.getEndsAt(), meetup.isOnline(), meetup.getPlace(), meetup.getLink(), meetup.tagList(), organizer,
            counts[0], counts[1], mine, own, open && (own || administrator), meetup.isCancelled(), meetup.getVersion());
    }

    private static boolean web(String link) {
        try {
            URI uri = URI.create(link);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
