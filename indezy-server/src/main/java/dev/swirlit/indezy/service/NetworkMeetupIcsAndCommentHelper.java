package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkMeetupDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMeetupComment;
import dev.swirlit.indezy.repository.NetworkMeetupCommentRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.springframework.security.access.AccessDeniedException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Package-private discussion comments and RFC 5545 iCalendar rendering helper extracted from {@link NetworkMeetupService}. */
final class NetworkMeetupIcsAndCommentHelper {

    private static final DateTimeFormatter ICS_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT);

    private NetworkMeetupIcsAndCommentHelper() {
    }

    static List<NetworkMeetupDtos.Comment> comments(NetworkMeetupCommentRepository comments, NetworkRestrictionRepository restrictions,
                                                    NetworkService network, AdminService admin,
                                                    Long userId, NetworkMeetup meetup, Long id) {
        if (comments == null) {
            return List.of();
        }
        Set<Long> blocked = Set.copyOf(restrictions.blockedEitherWay(userId));
        boolean canModerate = meetup.getOrganizerId().equals(userId) || admin.isAdmin(userId);
        List<NetworkMeetupComment> list = comments.findByMeetupIdOrderByCreatedAtAscIdAsc(id).stream()
            .filter(c -> !blocked.contains(c.getAuthorId())).toList();
        Map<Long, NetworkDtos.MemberCard> cards = network.activeCards(list.stream()
            .map(NetworkMeetupComment::getAuthorId).distinct().toList());
        return list.stream()
            .filter(c -> cards.containsKey(c.getAuthorId()))
            .map(c -> new NetworkMeetupDtos.Comment(c.getId(), cards.get(c.getAuthorId()), c.getText(), c.getCreatedAt(),
                canModerate || c.getAuthorId().equals(userId)))
            .toList();
    }

    static NetworkMeetupDtos.Comment addComment(NetworkMeetupCommentRepository comments, NetworkService network,
                                                Clock clock, Long userId, Long id, NetworkMeetupDtos.NewComment request) {
        if (comments == null) {
            throw new InvalidStateException("Event comments are unavailable");
        }
        LocalDateTime hourAgo = LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minusHours(1);
        if (comments.countByAuthorIdAndCreatedAtAfter(userId, hourAgo) >= NetworkLimits.COMMENTS_PER_HOUR) {
            throw new TooManyRequestsException("Too many comments this hour: try again later", Duration.ofHours(1));
        }
        NetworkMeetupComment comment = new NetworkMeetupComment();
        comment.setMeetupId(id);
        comment.setAuthorId(userId);
        comment.setText(request.text().strip());
        NetworkMeetupComment saved = comments.save(comment);
        NetworkDtos.MemberCard author = network.activeCards(List.of(userId)).get(userId);
        return new NetworkMeetupDtos.Comment(saved.getId(), author, saved.getText(), saved.getCreatedAt(), true);
    }

    static void deleteComment(NetworkMeetupCommentRepository comments, AdminService admin, NetworkLimits limits,
                              Long userId, NetworkMeetup meetup, Long id, Long commentId) {
        if (comments == null) {
            throw new ResourceNotFoundException("Comment not found");
        }
        NetworkMeetupComment comment = comments.findById(commentId)
            .filter(c -> id.equals(c.getMeetupId()))
            .orElseThrow(() -> new ResourceNotFoundException("Comment not found"));
        boolean isAdmin = admin.isAdmin(userId);
        boolean allowed = comment.getAuthorId().equals(userId) || meetup.getOrganizerId().equals(userId) || isAdmin;
        if (!allowed) {
            throw new AccessDeniedException("Only the author, event organizer, or an administrator can delete this comment");
        }
        if (limits != null && !isAdmin) {
            limits.notSuspended(userId);
        }
        comments.delete(comment);
    }

    static String renderIcs(NetworkMeetup meetup, Long id, String appUrl, LocalDateTime now) {
        String page = appUrl + "/network/events/" + id;
        StringBuilder ics = new StringBuilder();
        line(ics, "BEGIN:VCALENDAR");
        line(ics, "VERSION:2.0");
        line(ics, "PRODID:-//Indezy//Network events//FR");
        line(ics, "METHOD:PUBLISH");
        line(ics, "BEGIN:VEVENT");
        line(ics, "UID:network-event-" + id + "@indezy");
        line(ics, "DTSTAMP:" + utc(now));
        line(ics, "DTSTART:" + utc(meetup.getStartsAt()));
        line(ics, "DTEND:" + utc(meetup.endsOrDefault()));
        line(ics, "SUMMARY:" + escape(meetup.getTitle()));
        String description = Optional.ofNullable(meetup.getDescription()).map(text -> text + "\n\n").orElse("") + page;
        line(ics, "DESCRIPTION:" + escape(description));
        String where = meetup.isOnline() ? meetup.getLink() : meetup.getPlace();
        if (where != null) {
            line(ics, "LOCATION:" + escape(where));
        }
        line(ics, "URL:" + (meetup.isOnline() && meetup.getLink() != null ? meetup.getLink() : page));
        line(ics, "STATUS:" + (meetup.isCancelled() ? "CANCELLED" : "CONFIRMED"));
        line(ics, "END:VEVENT");
        line(ics, "END:VCALENDAR");
        return ics.toString();
    }

    private static String utc(LocalDateTime paris) {
        return paris.atZone(NetworkMeetupService.PARIS).withZoneSameInstant(ZoneOffset.UTC).format(ICS_TIME);
    }

    /** A content line, folded at 75 octets as RFC 5545 asks. */
    private static void line(StringBuilder ics, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        int start = 0;
        boolean first = true;
        while (start < bytes.length) {
            int room = first ? 75 : 74;
            int end = Math.min(start + room, bytes.length);
            while (end < bytes.length && (bytes[end] & 0xC0) == 0x80) {
                end--;
            }
            ics.append(first ? "" : " ").append(new String(bytes, start, end - start, StandardCharsets.UTF_8)).append("\r\n");
            start = end;
            first = false;
        }
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
            .replace("\r\n", "\\n").replace("\r", "\\n").replace("\n", "\\n");
    }
}
