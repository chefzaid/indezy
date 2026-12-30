package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkMeetupDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMeetupAttendee;
import dev.swirlit.indezy.model.NetworkMeetupComment;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.enums.NetworkMeetupAttendance;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkMeetupAttendeeRepository;
import dev.swirlit.indezy.repository.NetworkMeetupCommentRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkMeetupServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC);

    @Mock
    private NetworkService network;
    @Mock
    private NetworkMeetupRepository meetups;
    @Mock
    private NetworkMeetupAttendeeRepository attendees;
    @Mock
    private NetworkMemberRepository members;
    @Mock
    private NetworkRestrictionRepository restrictions;
    @Mock
    private NetworkNotificationService notices;
    @Mock
    private AdminService admin;
    @Mock
    private NetworkMeetupCommentRepository comments;

    private NetworkMeetupService service;

    @BeforeEach
    void setUp() {
        service = new NetworkMeetupService(network, meetups, attendees, members, restrictions, notices, admin, FIXED_CLOCK);
        service.setComments(comments);
        NetworkMember org = new NetworkMember();
        org.setUserId(1L);
        org.setActive(true);
        NetworkDtos.MemberCard orgCard = new NetworkDtos.MemberCard("alice", "Alice", "Dev", null, null, List.of(), null,
            false, null, null, List.of(), false);
        lenient().when(members.findByUserId(1L)).thenReturn(Optional.of(org));
        lenient().when(network.liveCard(org)).thenReturn(Optional.of(orgCard));
        lenient().when(network.activeCards(any())).thenReturn(Map.of(1L, orgCard));
        lenient().when(restrictions.blockedEitherWay(any())).thenReturn(List.of());
    }

    private NetworkMeetup futureMeetup(long id) {
        NetworkMeetup m = new NetworkMeetup();
        m.setId(id);
        m.setOrganizerId(1L);
        m.setTitle("Java Meetup");
        m.setDescription("Line 1\rLine 2");
        m.setStartsAt(LocalDateTime.of(2026, 12, 15, 19, 0));
        m.setEndsAt(LocalDateTime.of(2026, 12, 15, 21, 0));
        m.setOnline(false);
        m.setPlace("Paris, 75001");
        m.setTags("java,spring");
        return m;
    }

    @Test
    void createUpdateCancelAttendCommentsIcsAndRemindDueCoverFullLifecycle() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 15, 19, 0);
        LocalDateTime end = LocalDateTime.of(2026, 12, 15, 21, 0);

        // Validation guards: past start, end <= start, non-http link, missing place/link, daily limit
        assertThatThrownBy(() -> service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "Past", null, LocalDateTime.of(2026, 12, 1, 10, 0), null, false, "Paris", null, List.of(), null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "Bad end", null, start, start, false, "Paris", null, List.of(), null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "Bad link", null, start, end, true, null, "javascript:alert(1)", List.of(), null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "No place", null, start, end, false, "  ", null, List.of(), null)))
            .isInstanceOf(IllegalArgumentException.class);

        when(meetups.countByOrganizerIdAndCreatedAtAfter(any(), any())).thenReturn((long) NetworkMeetupService.DAILY_MAX);
        assertThatThrownBy(() -> service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "Too many", null, start, end, false, "Paris", null, List.of(), null)))
            .isInstanceOf(TooManyRequestsException.class);

        // Create succeeds
        when(meetups.countByOrganizerIdAndCreatedAtAfter(any(), any())).thenReturn(0L);
        when(meetups.save(any(NetworkMeetup.class))).thenAnswer(inv -> {
            NetworkMeetup m = inv.getArgument(0);
            m.setId(5L);
            return m;
        });
        when(attendees.findByMeetupIdAndUserId(5L, 1L)).thenReturn(Optional.empty());
        when(attendees.findByMeetupIdOrderByCreatedAtAsc(5L)).thenReturn(List.of());
        NetworkMeetupDtos.Meetup created = service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "Java Meetup", "Desc", start, end, false, "Paris", null, List.of("#Java", "bad tag!"), null));
        assertThat(created.tags()).containsExactly("java");

        // Update time resets reminded flag; non-organizer gets 403
        NetworkMeetup existing = futureMeetup(5L);
        NetworkMeetupAttendee att = new NetworkMeetupAttendee();
        att.setMeetupId(5L);
        att.setUserId(2L);
        att.setStatus(NetworkMeetupAttendance.GOING);
        att.setReminded(true);
        when(meetups.findById(5L)).thenReturn(Optional.of(existing));
        when(attendees.findByMeetupIdOrderByCreatedAtAsc(5L)).thenReturn(List.of(att));
        when(meetups.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        service.update(1L, 5L, new NetworkMeetupDtos.NewMeetup("Renamed", null, start.plusDays(1), end.plusDays(1),
            true, null, "https://meet.example/abc", List.of(), null));
        assertThat(att.getReminded()).isNull();

        assertThatThrownBy(() -> service.update(2L, 5L, new NetworkMeetupDtos.NewMeetup("Hack", null, start, end,
            false, "Paris", null, List.of(), null))).isInstanceOf(AccessDeniedException.class);

        // ICS escapes lone CR (\r) safely and includes VEVENT fields
        existing.setDescription("Line 1\rINJECTED:VALUE");
        String ics = service.ics(1L, 5L, "https://app.indezy.fr");
        assertThat(ics).contains("Line 1\\nINJECTED:VALUE");
        assertThat(ics).doesNotContain("\rINJECTED:VALUE");

        // Comments: add, list, delete auth guard, delete
        NetworkMeetupComment savedComment = new NetworkMeetupComment();
        savedComment.setId(11L);
        savedComment.setMeetupId(5L);
        savedComment.setAuthorId(2L);
        savedComment.setText("See you there!");
        when(comments.save(any())).thenReturn(savedComment);
        service.addComment(1L, 5L, new NetworkMeetupDtos.NewComment("  See you there!  "));
        when(comments.findByMeetupIdOrderByCreatedAtAscIdAsc(5L)).thenReturn(List.of(savedComment));
        assertThat(service.comments(1L, 5L)).isEmpty(); // author 2 not in activeCards map
        when(comments.findById(11L)).thenReturn(Optional.of(savedComment));
        assertThatThrownBy(() -> service.deleteComment(3L, 5L, 11L)).isInstanceOf(AccessDeniedException.class);
        service.deleteComment(1L, 5L, 11L); // organizer can delete
        verify(comments).delete(savedComment);

        // remindDue notifies unreminded attendees once
        when(meetups.findByStartsAtBetween(any(), any())).thenReturn(List.of(existing));
        when(attendees.findByMeetupIdInOrderByCreatedAtAsc(any())).thenReturn(List.of(att));
        assertThat(service.remindDue()).isEqualTo(1);
        verify(notices).meetups(List.of(2L), NetworkNotificationType.MEETUP_REMINDER, 5L);

        // Cancel notifies attendees and blocks further attend()
        service.cancel(1L, 5L);
        verify(notices).meetups(List.of(2L), NetworkNotificationType.MEETUP_CANCELLED, 5L);
        assertThatThrownBy(() -> service.attend(2L, 5L, NetworkMeetupAttendance.GOING))
            .isInstanceOf(InvalidStateException.class);
        // Taking answer back (null) works even when cancelled
        when(attendees.findByMeetupIdAndUserId(5L, 2L)).thenReturn(Optional.of(att));
        service.attend(2L, 5L, null);
        verify(attendees).delete(att);

        // Missing meetup -> 404
        when(meetups.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(1L, 999L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void listScopesFiltersAttendeesCommentsWithoutRepoAndMinuteTruncationValidation() {
        // Truncating seconds before validation rejects same-minute start/end and past-after-truncation start
        LocalDateTime nowParis = LocalDateTime.of(2026, 12, 10, 11, 0);
        assertThatThrownBy(() -> service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "Truncated past", null, nowParis.plusSeconds(10), nowParis.plusHours(1), false, "Paris", null, List.of(), null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "Same minute", null, nowParis.plusHours(1).plusSeconds(10), nowParis.plusHours(1).plusSeconds(50),
            false, "Paris", null, List.of(), null)))
            .isInstanceOf(IllegalArgumentException.class);
        // Online event missing link or malformed URI
        assertThatThrownBy(() -> service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "No link", null, nowParis.plusHours(2), null, true, null, "  ", List.of(), null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "Bad URI", null, nowParis.plusHours(2), null, true, null, "http://[::1", List.of(), null)))
            .isInstanceOf(IllegalArgumentException.class);

        // list() across ORGANIZED, PAST, UPCOMING, ATTENDING with tag/query filtering and counts
        NetworkMeetup upcoming = futureMeetup(10L);
        NetworkMeetup past = futureMeetup(11L);
        past.setStartsAt(LocalDateTime.of(2026, 12, 1, 18, 0));
        past.setEndsAt(LocalDateTime.of(2026, 12, 1, 20, 0));
        NetworkMeetup cancelled = futureMeetup(12L);
        cancelled.setCancelled(true);

        NetworkMeetupAttendee going = new NetworkMeetupAttendee();
        going.setMeetupId(10L);
        going.setUserId(1L);
        going.setStatus(NetworkMeetupAttendance.GOING);
        when(attendees.findByUserId(1L)).thenReturn(List.of(going));
        when(attendees.countsIn(any())).thenReturn(List.of(
            new Object[] {10L, NetworkMeetupAttendance.GOING, 3L},
            new Object[] {10L, NetworkMeetupAttendance.INTERESTED, 2L}));

        when(meetups.findTop200ByOrganizerIdOrderByStartsAtDescIdDesc(1L)).thenReturn(List.of(upcoming, cancelled));
        assertThat(service.list(1L, NetworkMeetupService.Scope.ORGANIZED, "java", "paris", 0).meetups()).hasSize(2);

        when(meetups.findTop200ByStartsAtBeforeOrderByStartsAtDescIdDesc(any())).thenReturn(List.of(past, cancelled));
        assertThat(service.list(1L, NetworkMeetupService.Scope.PAST, null, null, 0).meetups())
            .extracting(NetworkMeetupDtos.Meetup::id).containsExactly(11L);

        when(meetups.findTop1000ByStartsAtAfterOrderByStartsAtAscIdAsc(any())).thenReturn(List.of(upcoming, cancelled));
        assertThat(service.list(1L, NetworkMeetupService.Scope.ATTENDING, "spring", "java", 0).meetups())
            .extracting(NetworkMeetupDtos.Meetup::id).containsExactly(10L);

        // attendees() splits GOING vs INTERESTED and filters blocked members
        NetworkMeetupAttendee interested = new NetworkMeetupAttendee();
        interested.setMeetupId(10L);
        interested.setUserId(2L);
        interested.setStatus(NetworkMeetupAttendance.INTERESTED);
        when(meetups.findById(10L)).thenReturn(Optional.of(upcoming));
        when(attendees.findByMeetupIdOrderByCreatedAtAsc(10L)).thenReturn(List.of(going, interested));
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L));
        NetworkMeetupDtos.Attendees attView = service.attendees(1L, 10L);
        assertThat(attView.going()).hasSize(1);
        assertThat(attView.interested()).isEmpty();
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());

        // Comments repository unavailable (null) branches
        service.setComments(null);
        assertThat(service.comments(1L, 10L)).isEmpty();
        assertThatThrownBy(() -> service.addComment(1L, 10L, new NetworkMeetupDtos.NewComment("Hi")))
            .isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.deleteComment(1L, 10L, 1L))
            .isInstanceOf(ResourceNotFoundException.class);

        // Online meetup ICS & admin comment moderation + comment belonging to other meetup
        upcoming.setOnline(true);
        upcoming.setLink("https://meet.example/room");
        upcoming.setPlace(null);
        upcoming.setDescription(null);
        String onlineIcs = service.ics(1L, 10L, "https://app.indezy.fr");
        assertThat(onlineIcs).contains("LOCATION:https://meet.example/room").contains("URL:https://meet.example/room");

        service.setComments(comments);
        NetworkMeetupComment otherMeetupComment = new NetworkMeetupComment();
        otherMeetupComment.setId(22L);
        otherMeetupComment.setMeetupId(999L);
        otherMeetupComment.setAuthorId(1L);
        when(comments.findById(22L)).thenReturn(Optional.of(otherMeetupComment));
        assertThatThrownBy(() -> service.deleteComment(1L, 10L, 22L)).isInstanceOf(ResourceNotFoundException.class);

        // Cancelled meetup in remindDue() is skipped
        when(meetups.findByStartsAtBetween(any(), any())).thenReturn(List.of(cancelled));
        assertThat(service.remindDue()).isZero();
    }

    @Test
    void coversPaginationBlockedOrganizersUtf8IcsFoldingAdminModerationAndUpdateEdgeCases() {
        // Pagination (more == true), blank tag, non-matching query, blocked organizer, empty result
        List<NetworkMeetup> twentyOne = java.util.stream.LongStream.rangeClosed(1, 21).mapToObj(this::futureMeetup).toList();
        when(meetups.findTop1000ByStartsAtAfterOrderByStartsAtAscIdAsc(any())).thenReturn(twentyOne);
        when(attendees.findByUserId(1L)).thenReturn(List.of());
        when(attendees.countsIn(any())).thenReturn(List.of());
        NetworkMeetupDtos.Meetups firstPage = service.list(1L, NetworkMeetupService.Scope.UPCOMING, "   ", "", -1);
        assertThat(firstPage.page()).isZero();
        assertThat(firstPage.meetups()).hasSize(NetworkMeetupService.PAGE_SIZE);
        assertThat(firstPage.more()).isTrue();
        assertThat(service.list(1L, NetworkMeetupService.Scope.UPCOMING, "nomatch", "nomatch", 0).meetups()).isEmpty();

        // Update with unchanged startsAt does not reset reminded; admin can edit & delete comments; past/cancelled rejected
        NetworkMeetup m = futureMeetup(30L);
        NetworkMeetupAttendee att = new NetworkMeetupAttendee();
        att.setMeetupId(30L);
        att.setUserId(2L);
        att.setStatus(NetworkMeetupAttendance.GOING);
        att.setReminded(true);
        when(meetups.findById(30L)).thenReturn(Optional.of(m));
        when(attendees.findByMeetupIdOrderByCreatedAtAsc(30L)).thenReturn(List.of(att));
        when(meetups.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(admin.isAdmin(9L)).thenReturn(true);
        service.update(9L, 30L, new NetworkMeetupDtos.NewMeetup("Same time", null, m.getStartsAt(), m.getEndsAt(),
            false, "Lyon", null, List.of("  ", "#kafka"), null));
        assertThat(att.getReminded()).isTrue();

        // remindDue skips already-reminded attendee
        when(meetups.findByStartsAtBetween(any(), any())).thenReturn(List.of(m));
        assertThat(service.remindDue()).isZero();

        // attend updates existing attendee on open event; past event rejected for both attend and update
        when(attendees.findByMeetupIdAndUserId(30L, 2L)).thenReturn(Optional.of(att));
        service.attend(2L, 30L, NetworkMeetupAttendance.INTERESTED);
        assertThat(att.getStatus()).isEqualTo(NetworkMeetupAttendance.INTERESTED);

        m.setEndsAt(LocalDateTime.of(2026, 12, 1, 10, 0));
        assertThatThrownBy(() -> service.attend(2L, 30L, NetworkMeetupAttendance.GOING)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.cancel(1L, 30L)).isInstanceOf(InvalidStateException.class);

        // ICS with cancelled status, online with null link, and >75-byte UTF-8 summary triggers multibyte folding
        m.setCancelled(true);
        m.setOnline(true);
        m.setLink(null);
        m.setTitle("Événement architecture distribuée — ".repeat(4));
        String foldedIcs = service.ics(1L, 30L, "https://app.indezy.fr");
        assertThat(foldedIcs).contains("STATUS:CANCELLED").contains("\r\n ");

        // Comments: blocked commenter skipped, author & admin can delete
        NetworkMeetupComment cBlocked = new NetworkMeetupComment();
        cBlocked.setId(50L);
        cBlocked.setMeetupId(30L);
        cBlocked.setAuthorId(77L);
        cBlocked.setText("hidden");
        NetworkMeetupComment cOwn = new NetworkMeetupComment();
        cOwn.setId(51L);
        cOwn.setMeetupId(30L);
        cOwn.setAuthorId(1L);
        cOwn.setText("visible");
        when(restrictions.blockedEitherWay(9L)).thenReturn(List.of(77L));
        when(comments.findByMeetupIdOrderByCreatedAtAscIdAsc(30L)).thenReturn(List.of(cBlocked, cOwn));
        assertThat(service.comments(9L, 30L)).hasSize(1);
        when(comments.findById(51L)).thenReturn(Optional.of(cOwn));
        service.deleteComment(9L, 30L, 51L);
        verify(comments).delete(cOwn);

        // Blocked organizer or inactive organizer -> 404
        when(restrictions.blockedEitherWay(5L)).thenReturn(List.of(1L));
        assertThatThrownBy(() -> service.get(5L, 30L)).isInstanceOf(ResourceNotFoundException.class);
        when(members.findByUserId(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(1L, 30L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversPastOngoingFilterBlockedInListMemberCommentsAuthorDeleteNullTagAndHttpLink() {
        // PAST scope skips ongoing/future meetups; UPCOMING skips blocked organizers
        NetworkMeetup ongoing = futureMeetup(40L);
        when(meetups.findTop200ByStartsAtBeforeOrderByStartsAtDescIdDesc(any())).thenReturn(List.of(ongoing));
        when(attendees.findByUserId(1L)).thenReturn(List.of());
        assertThat(service.list(1L, NetworkMeetupService.Scope.PAST, null, null, 0).meetups()).isEmpty();

        when(restrictions.blockedEitherWay(2L)).thenReturn(List.of(1L));
        when(meetups.findTop1000ByStartsAtAfterOrderByStartsAtAscIdAsc(any())).thenReturn(List.of(ongoing));
        when(attendees.findByUserId(2L)).thenReturn(List.of());
        assertThat(service.list(2L, NetworkMeetupService.Scope.UPCOMING, null, null, 0).meetups()).isEmpty();
        when(restrictions.blockedEitherWay(2L)).thenReturn(List.of());

        // Non-organizer non-admin reads comments: own comment deletable, organizer's comment not deletable; author can delete own comment
        NetworkDtos.MemberCard card1 = new NetworkDtos.MemberCard("alice", "Alice", "Dev", null, null, List.of(), null, false, null, null, List.of(), false);
        NetworkDtos.MemberCard card2 = new NetworkDtos.MemberCard("bob", "Bob", "Dev", null, null, List.of(), null, false, null, null, List.of(), false);
        when(meetups.findById(40L)).thenReturn(Optional.of(ongoing));
        when(network.activeCards(any())).thenReturn(Map.of(1L, card1, 2L, card2));
        NetworkMeetupComment c1 = new NetworkMeetupComment();
        c1.setId(60L);
        c1.setMeetupId(40L);
        c1.setAuthorId(1L);
        c1.setText("Org note");
        NetworkMeetupComment c2 = new NetworkMeetupComment();
        c2.setId(61L);
        c2.setMeetupId(40L);
        c2.setAuthorId(2L);
        c2.setText("My note");
        when(comments.findByMeetupIdOrderByCreatedAtAscIdAsc(40L)).thenReturn(List.of(c1, c2));
        List<NetworkMeetupDtos.Comment> visible = service.comments(2L, 40L);
        assertThat(visible).extracting(NetworkMeetupDtos.Comment::deletable).containsExactly(false, true);

        when(comments.findById(61L)).thenReturn(Optional.of(c2));
        service.deleteComment(2L, 40L, 61L);
        verify(comments).delete(c2);

        // Null tag in tags list ignored; http:// link accepted; https:///nohost rejected
        LocalDateTime start = LocalDateTime.of(2026, 12, 16, 18, 0);
        when(meetups.countByOrganizerIdAndCreatedAtAfter(any(), any())).thenReturn(0L);
        when(meetups.save(any(NetworkMeetup.class))).thenAnswer(inv -> {
            NetworkMeetup m = inv.getArgument(0);
            m.setId(41L);
            return m;
        });
        when(attendees.findByMeetupIdAndUserId(41L, 1L)).thenReturn(Optional.empty());
        when(attendees.findByMeetupIdOrderByCreatedAtAsc(41L)).thenReturn(List.of());
        NetworkMeetupDtos.Meetup httpMeetup = service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "HTTP Event", null, start, null, true, null, "http://meet.example/room",
            List.of("#java"), null));
        assertThat(httpMeetup.tags()).containsExactly("java");
        assertThatThrownBy(() -> service.create(1L, new NetworkMeetupDtos.NewMeetup(
            "No Host", null, start, null, true, null, "https:///no-host", List.of(), null)))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
