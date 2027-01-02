package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.NetworkMeetupDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMeetupAttendee;
import dev.swirlit.indezy.model.enums.NetworkMeetupAttendance;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkMeetupAttendeeRepository;
import dev.swirlit.indezy.repository.NetworkMeetupCommentRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The member network's events (see docs/features.md#member-network): meetups in a place and webinars online that a
 * member organizes, the others answering Going or Interested; those who answered are reminded the day before and told
 * when it is cancelled; each is added to a calendar as an .ics file, and listed on the pages of the tags it names.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NetworkMeetupService {

    static final String NOT_FOUND = "No such event";
    static final int PAGE_SIZE = 20;
    /** How many events a member organizes a day at most. */
    static final int DAILY_MAX = 5;
    /** The zone the events' times are written in. */
    static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    /** Which events are listed: upcoming, attending, organized, or past events. */
    public enum Scope { UPCOMING, ATTENDING, ORGANIZED, PAST }

    private final NetworkService network;
    private final NetworkMeetupRepository meetups;
    private final NetworkMeetupAttendeeRepository attendees;
    private final NetworkMemberRepository members;
    private final NetworkRestrictionRepository restrictions;
    private final NetworkNotificationService notices;
    private final AdminService admin;
    private final Clock clock;
    private NetworkMeetupCommentRepository comments;
    private NetworkLimits limits;
    private Transactions transactions = Transactions.inline();

    @Autowired(required = false)
    void setComments(NetworkMeetupCommentRepository commentRepo) {
        this.comments = commentRepo;
    }

    @Autowired(required = false)
    void setLimits(NetworkLimits networkLimits) {
        this.limits = networkLimits;
    }

    @Autowired(required = false)
    void setTransactions(Transactions tx) {
        this.transactions = tx == null ? Transactions.inline() : tx;
    }

    /** A page of events: of a scope, those naming a tag, or whose words hold what was typed; the coming ones the soonest first. */
    @Transactional(readOnly = true)
    public NetworkMeetupDtos.Meetups list(Long userId, Scope scope, String tag, String typed, int page) {
        network.requireMember(userId);
        return NetworkMeetupQueryAndViewHelper.list(
            new NetworkMeetupQueryAndViewHelper.Dependencies(network, meetups, attendees, restrictions, admin),
            new NetworkMeetupQueryAndViewHelper.ListQuery(userId, scope, tag, typed, page, now()));
    }

    /** One event, the organizer's or another member's. */
    @Transactional(readOnly = true)
    public NetworkMeetupDtos.Meetup get(Long userId, Long id) {
        network.requireMember(userId);
        return view(userId, readable(userId, id));
    }

    /** Organizes an event, its organizer going; {@value #DAILY_MAX} a day at most. */
    @Transactional
    public NetworkMeetupDtos.Meetup create(Long userId, NetworkMeetupDtos.NewMeetup request) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        if (meetups.countByOrganizerIdAndCreatedAtAfter(userId, LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minusDays(1)) >= DAILY_MAX) {
            throw new TooManyRequestsException("A member organizes " + DAILY_MAX + " events a day at most", Duration.ofDays(1));
        }
        NetworkMeetup meetup = new NetworkMeetup();
        meetup.setOrganizerId(userId);
        NetworkMeetupQueryAndViewHelper.fill(meetup, request, now());
        meetups.save(meetup);
        answer(meetup.getId(), userId, NetworkMeetupAttendance.GOING);
        log.info("Member {} organized event {}", userId, meetup.getId());
        return view(userId, meetup);
    }

    /** Changes an event's details: its organizer or the administrators, until it ends. */
    @Transactional
    public NetworkMeetupDtos.Meetup update(Long userId, Long id, NetworkMeetupDtos.NewMeetup request) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        NetworkMeetup meetup = editable(userId, id);
        OptimisticLocks.check(NetworkMeetup.class, id, request.version(), meetup.getVersion());
        LocalDateTime startsAt = meetup.getStartsAt();
        NetworkMeetupQueryAndViewHelper.fill(meetup, request, now());
        if (!startsAt.equals(meetup.getStartsAt())) {
            // A new time: the attendees are reminded again the day before.
            attendees.findByMeetupIdOrderByCreatedAtAsc(id).forEach(attendee -> attendee.setReminded(null));
        }
        meetups.saveAndFlush(meetup);
        return view(userId, meetup);
    }

    /** Cancels an event: its organizer or the administrators; those who answered are told. */
    @Transactional
    public NetworkMeetupDtos.Meetup cancel(Long userId, Long id) {
        return cancel(userId, id, null);
    }

    /** Cancels an event with optional optimistic-lock check: its organizer or the administrators; those who answered are told. */
    @Transactional
    public NetworkMeetupDtos.Meetup cancel(Long userId, Long id, Long version) {
        network.requireMember(userId);
        if (limits != null && !admin.isAdmin(userId)) {
            limits.notSuspended(userId);
        }
        NetworkMeetup meetup = editable(userId, id);
        OptimisticLocks.check(meetup, version);
        meetup.setCancelled(true);
        meetups.saveAndFlush(meetup);
        List<Long> otherAttendees = attendees.findByMeetupIdOrderByCreatedAtAsc(id).stream()
            .map(NetworkMeetupAttendee::getUserId)
            .filter(attendee -> !attendee.equals(userId))
            .toList();
        notices.meetups(otherAttendees, NetworkNotificationType.MEETUP_CANCELLED, id);
        log.info("Member {} cancelled event {}", userId, id);
        return view(userId, meetup);
    }

    /** Answers an event Going or Interested, or takes the answer back (none); not a cancelled or past one. */
    @RetriedOnRace
    @Transactional
    public NetworkMeetupDtos.Meetup attend(Long userId, Long id, NetworkMeetupAttendance status) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        NetworkMeetup meetup = readable(userId, id);
        if (status == null) {
            attendees.findByMeetupIdAndUserId(id, userId).ifPresent(attendees::delete);
            return view(userId, meetup);
        }
        if (meetup.isCancelled() || !meetup.endsOrDefault().isAfter(now())) {
            throw new InvalidStateException("A cancelled or past event takes no answer");
        }
        answer(id, userId, status);
        return view(userId, meetup);
    }

    /** Who answered an event: those going, then those interested, each in reach of the reader. */
    @Transactional(readOnly = true)
    public NetworkMeetupDtos.Attendees attendees(Long userId, Long id) {
        network.requireMember(userId);
        readable(userId, id);
        Set<Long> blocked = Set.copyOf(restrictions.blockedEitherWay(userId));
        List<NetworkMeetupAttendee> all = attendees.findByMeetupIdOrderByCreatedAtAsc(id).stream()
            .filter(attendee -> !blocked.contains(attendee.getUserId())).toList();
        return new NetworkMeetupDtos.Attendees(
            NetworkMeetupQueryAndViewHelper.cards(network, all, NetworkMeetupAttendance.GOING),
            NetworkMeetupQueryAndViewHelper.cards(network, all, NetworkMeetupAttendance.INTERESTED));
    }

    /** Lists discussion comments on an event, excluding blocked members. */
    @Transactional(readOnly = true)
    public List<NetworkMeetupDtos.Comment> comments(Long userId, Long id) {
        network.requireMember(userId);
        NetworkMeetup meetup = readable(userId, id);
        return NetworkMeetupIcsAndCommentHelper.comments(comments, restrictions, network, admin, userId, meetup, id);
    }

    /** Posts a discussion comment on an event. */
    @Transactional
    public NetworkMeetupDtos.Comment addComment(Long userId, Long id, NetworkMeetupDtos.NewComment request) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        readable(userId, id);
        return NetworkMeetupIcsAndCommentHelper.addComment(comments, network, clock, userId, id, request);
    }

    /** Deletes an event discussion comment (author, event organizer, or admin). */
    @Transactional
    public void deleteComment(Long userId, Long id, Long commentId) {
        network.requireMember(userId);
        NetworkMeetup meetup = readable(userId, id);
        NetworkMeetupIcsAndCommentHelper.deleteComment(comments, admin, limits, userId, meetup, id, commentId);
    }

    /** The event as an iCalendar file, for any calendar; its times in UTC (formatted outside any DB transaction). */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public String ics(Long userId, Long id, String appUrl) {
        NetworkMeetup meetup = transactions.read(() -> {
            network.requireMember(userId);
            return readable(userId, id);
        });
        return NetworkMeetupIcsAndCommentHelper.renderIcs(meetup, id, appUrl, now());
    }

    /** Reminds those who answered the events starting within a day, once each; answers how many were reminded. */
    @Transactional
    public int remindDue() {
        LocalDateTime now = now();
        List<NetworkMeetup> activeDue = meetups.findByStartsAtBetween(now, now.plusDays(1)).stream()
            .filter(meetup -> !meetup.isCancelled())
            .toList();
        if (activeDue.isEmpty()) {
            return 0;
        }
        Map<Long, List<NetworkMeetupAttendee>> byMeetup = attendees
            .findByMeetupIdInOrderByCreatedAtAsc(activeDue.stream().map(NetworkMeetup::getId).toList())
            .stream()
            .collect(Collectors.groupingBy(NetworkMeetupAttendee::getMeetupId));
        int reminded = 0;
        for (NetworkMeetup meetup : activeDue) {
            List<NetworkMeetupAttendee> pending = byMeetup.getOrDefault(meetup.getId(), List.of()).stream()
                .filter(attendee -> !Boolean.TRUE.equals(attendee.getReminded()))
                .toList();
            if (pending.isEmpty()) {
                continue;
            }
            List<Long> persistedIds = pending.stream().map(NetworkMeetupAttendee::getId).filter(Objects::nonNull).toList();
            if (!persistedIds.isEmpty()) {
                int claimed = attendees.claimReminders(persistedIds);
                if (claimed == 0) {
                    continue;
                }
            }
            List<Long> dueUsers = new ArrayList<>(pending.size());
            for (NetworkMeetupAttendee attendee : pending) {
                attendee.setReminded(true);
                dueUsers.add(attendee.getUserId());
                reminded++;
            }
            if (!dueUsers.isEmpty()) {
                notices.meetups(dueUsers, NetworkNotificationType.MEETUP_REMINDER, meetup.getId());
            }
        }
        return reminded;
    }

    private void answer(Long meetupId, Long userId, NetworkMeetupAttendance status) {
        NetworkMeetupAttendee attendee = attendees.findByMeetupIdAndUserId(meetupId, userId).orElseGet(() -> {
            NetworkMeetupAttendee created = new NetworkMeetupAttendee();
            created.setMeetupId(meetupId);
            created.setUserId(userId);
            return created;
        });
        attendee.setStatus(status);
        attendees.saveAndFlush(attendee);
    }

    /** The event, if the reader may read it: not one whose organizer left or with whom either blocks the other. */
    private NetworkMeetup readable(Long userId, Long id) {
        NetworkMeetup meetup = meetups.findById(id).orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        if (restrictions.blockedEitherWay(userId).contains(meetup.getOrganizerId()) ||
            NetworkMeetupQueryAndViewHelper.card(members, network, meetup.getOrganizerId()).isEmpty()) {
            throw new ResourceNotFoundException(NOT_FOUND);
        }
        return meetup;
    }

    private NetworkMeetup editable(Long userId, Long id) {
        NetworkMeetup meetup = readable(userId, id);
        if (!meetup.getOrganizerId().equals(userId) && !admin.isAdmin(userId)) {
            throw new AccessDeniedException("Only its organizer or the administrators change an event");
        }
        if (meetup.isCancelled() || !meetup.endsOrDefault().isAfter(now())) {
            throw new InvalidStateException("A cancelled or past event is not changed");
        }
        return meetup;
    }

    private NetworkMeetupDtos.Meetup view(Long userId, NetworkMeetup meetup) {
        return NetworkMeetupQueryAndViewHelper.view(attendees, members, network, admin, userId, meetup, now());
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock.withZone(PARIS));
    }
}
