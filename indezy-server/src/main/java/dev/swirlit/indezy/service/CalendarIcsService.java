package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

/**
 * Generates RFC 5545 {@code .ics} calendars for CRM interview steps and booked calls: full workspace export,
 * single interview step download, single booking download, and a private subscribable feed URL.
 */
@Service
@RequiredArgsConstructor
public class CalendarIcsService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final Set<StepStatus> EXCLUDED_STEP_STATUSES = Set.of(StepStatus.CANCELED, StepStatus.FAILED);
    private static final Duration DEFAULT_STEP_DURATION = Duration.ofHours(1);
    private static final int MAX_LINE_OCTETS = 75;

    private final InterviewStepRepository steps;
    private final BookingRepository bookings;
    private final FreelanceRepository freelances;
    private final UserRepository users;
    private BookingPageRepository bookingPages;
    private dev.swirlit.indezy.repository.UnavailabilityPeriodRepository unavailability;
    private Transactions transactions = Transactions.inline();
    private Clock clock = Clock.systemUTC();

    @Autowired(required = false)
    void setTransactions(Transactions tx) {
        if (tx != null) {
            this.transactions = tx;
        }
    }

    @Autowired(required = false)
    void setBookingPages(BookingPageRepository repository) {
        this.bookingPages = repository;
    }

    @Autowired(required = false)
    void setUnavailability(dev.swirlit.indezy.repository.UnavailabilityPeriodRepository repository) {
        this.unavailability = repository;
    }

    @Autowired(required = false)
    void setClock(Clock clockBean) {
        if (clockBean != null) {
            this.clock = clockBean;
        }
    }

    /** The workspace's private calendar feed token paired with the workspace's optimistic-lock version. */
    public record FeedToken(String token, Long version) {

        @Override
        public String toString() {
            return "FeedToken[version=" + version + "]";
        }
    }

    /** Returns the workspace's private calendar feed token, generating (or migrating) one to hash + encrypted storage. */
    @Transactional
    public String feedToken(Long freelanceId) {
        return feedTokenWithVersion(freelanceId).token();
    }

    /** Returns the workspace's private calendar feed token alongside the workspace's optimistic-lock version. */
    @Transactional
    public FeedToken feedTokenWithVersion(Long freelanceId) {
        Freelance freelance = freelances.findById(freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));
        if (freelance.getCalendarFeedTokenEnc() != null && !freelance.getCalendarFeedTokenEnc().isBlank()) {
            return new FeedToken(freelance.getCalendarFeedTokenEnc(), freelance.getVersion());
        }
        String raw = freelance.getCalendarFeedToken() != null && !freelance.getCalendarFeedToken().isBlank() ?
            freelance.getCalendarFeedToken() : Tokens.random();
        Freelance saved = storeFeedToken(freelance, raw);
        return new FeedToken(raw, saved.getVersion());
    }

    /** Replaces the workspace's private calendar feed token so the previous subscription URL stops working. */
    @Transactional
    public String renewFeedToken(Long freelanceId) {
        return renewFeedToken(freelanceId, null);
    }

    /** Replaces the workspace's private calendar feed token, enforcing an optional optimistic-lock version. */
    @Transactional
    public String renewFeedToken(Long freelanceId, Long version) {
        return renewFeedTokenWithVersion(freelanceId, version).token();
    }

    /** Replaces the workspace's private calendar feed token and returns the new token with the updated workspace version. */
    @Transactional
    public FeedToken renewFeedTokenWithVersion(Long freelanceId, Long version) {
        Freelance freelance = freelances.findById(freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));
        OptimisticLocks.check(Freelance.class, freelanceId, version, freelance.getVersion());
        String raw = Tokens.random();
        Freelance saved = storeFeedToken(freelance, raw);
        return new FeedToken(raw, saved.getVersion());
    }

    private Freelance storeFeedToken(Freelance freelance, String raw) {
        freelance.setCalendarFeedToken(null);
        freelance.setCalendarFeedTokenHash(Tokens.sha256Hex(raw));
        freelance.setCalendarFeedTokenEnc(raw);
        Freelance saved = freelances.saveAndFlush(freelance);
        return saved != null ? saved : freelance;
    }

    private record StepSnapshot(Long id, LocalDateTime date, String title, String role, String companyName,
                                String workAddress, String notes, StepStatus status) {
        static StepSnapshot from(InterviewStep step) {
            Project project = step.getProject();
            String role = project != null ? project.getRole() : null;
            String company = project != null && project.getClient() != null ? project.getClient().getCompanyName() : null;
            String workAddress = project != null ? project.getWorkAddress() : null;
            return new StepSnapshot(step.getId(), step.getDate(), step.getTitle(), role, company,
                workAddress, step.getNotes(), step.getStatus());
        }

        @Override
        public String toString() {
            return "StepSnapshot[id=" + id + ", status=" + status + "]";
        }
    }

    private record WorkspaceCalendarData(List<StepSnapshot> steps, String location, List<Booking> bookings,
                                         List<dev.swirlit.indezy.model.UnavailabilityPeriod> periods) {
    }

    /** Exports the workspace's calendar via its private feed token (404 when unknown or account inactive). */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public String exportByFeedToken(String token) {
        if (token == null || token.isBlank()) {
            throw new ResourceNotFoundException("Calendar feed not found");
        }
        String cleaned = token.strip();
        Long freelanceId = transactions.read(() -> freelances.findByCalendarFeedTokenHash(Tokens.sha256Hex(cleaned))
            .or(() -> freelances.findByCalendarFeedToken(cleaned))
            .filter(this::ownerActive)
            .map(Freelance::getId)
            .orElseThrow(() -> new ResourceNotFoundException("Calendar feed not found")));
        return exportWorkspace(freelanceId);
    }

    /** Exports every dated non-canceled interview step and non-cancelled booking of a workspace. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public String exportWorkspace(Long freelanceId) {
        WorkspaceCalendarData data = transactions.read(() -> {
            List<StepSnapshot> stepSnapshots = steps.findDatedByFreelanceId(freelanceId).stream()
                .filter(step -> step.getDate() != null && !EXCLUDED_STEP_STATUSES.contains(step.getStatus()))
                .map(StepSnapshot::from)
                .toList();
            String location = bookingPages == null ? null :
                bookingPages.findByFreelanceId(freelanceId).map(BookingPage::getLocation).orElse(null);
            List<Booking> activeBookings = bookings.findByFreelanceIdOrderByStartsAtAsc(freelanceId).stream()
                .filter(booking -> booking.getCancelledAt() == null)
                .toList();
            List<dev.swirlit.indezy.model.UnavailabilityPeriod> periods = unavailability == null ? List.of() :
                unavailability.findByFreelanceIdOrderByStartDateAscIdAsc(freelanceId);
            return new WorkspaceCalendarData(stepSnapshots, location, activeBookings, periods);
        });
        Instant stamp = clock.instant();
        StringBuilder ics = beginCalendar("Indezy");
        for (StepSnapshot step : data.steps()) {
            appendStep(ics, step, stamp);
        }
        for (Booking booking : data.bookings()) {
            appendBooking(ics, booking, null, data.location(), stamp);
        }
        for (dev.swirlit.indezy.model.UnavailabilityPeriod period : data.periods()) {
            appendUnavailability(ics, period, stamp);
        }
        endCalendar(ics);
        return ics.toString();
    }

    private static void appendUnavailability(StringBuilder ics, dev.swirlit.indezy.model.UnavailabilityPeriod period, Instant stamp) {
        DateTimeFormatter basicDate = DateTimeFormatter.BASIC_ISO_DATE;
        String summary = period.getLabel() != null && !period.getLabel().isBlank() ?
            period.getLabel() : period.getKind().name();
        line(ics, "BEGIN:VEVENT");
        line(ics, "UID:indezy-unavailability-" + period.getId() + "@indezy");
        line(ics, "DTSTAMP:" + UTC.format(stamp));
        line(ics, "DTSTART;VALUE=DATE:" + basicDate.format(period.getStartDate()));
        line(ics, "DTEND;VALUE=DATE:" + basicDate.format(period.getEndDate().plusDays(1)));
        line(ics, "TRANSP:OPAQUE");
        line(ics, "SUMMARY:" + escape(summary));
        line(ics, "STATUS:CONFIRMED");
        line(ics, "END:VEVENT");
    }

    /** Exports a single interview step as a standalone {@code .ics} event outside any DB transaction. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public String exportStep(Long stepId) {
        StepSnapshot snapshot = transactions.read(() -> {
            InterviewStep step = steps.findById(stepId)
                .orElseThrow(() -> new ResourceNotFoundException("Interview step not found"));
            if (step.getDate() == null) {
                throw new IllegalArgumentException("This interview step has no scheduled date");
            }
            return StepSnapshot.from(step);
        });
        StringBuilder ics = beginCalendar("Indezy");
        appendStep(ics, snapshot, clock.instant());
        endCalendar(ics);
        return ics.toString();
    }

    /** Generates a standalone {@code .ics} calendar invite for a single booked call. */
    public static String bookingIcs(Booking booking, String freelancerName, Instant stamp) {
        return bookingIcs(booking, freelancerName, null, stamp);
    }

    /** Generates a standalone {@code .ics} calendar invite for a single booked call, including optional meeting location. */
    public static String bookingIcs(Booking booking, String freelancerName, String location, Instant stamp) {
        StringBuilder ics = beginCalendar("Indezy");
        appendBooking(ics, booking, freelancerName, location, stamp);
        endCalendar(ics);
        return ics.toString();
    }

    private boolean ownerActive(Freelance freelance) {
        return users.findByEmail(freelance.getEmail()).map(User::isActive).orElse(false);
    }

    private static StringBuilder beginCalendar(String name) {
        StringBuilder ics = new StringBuilder();
        line(ics, "BEGIN:VCALENDAR");
        line(ics, "VERSION:2.0");
        line(ics, "PRODID:-//Indezy//Calendar//FR");
        line(ics, "CALSCALE:GREGORIAN");
        line(ics, "METHOD:PUBLISH");
        line(ics, "X-WR-CALNAME:" + escape(name));
        return ics;
    }

    private static void endCalendar(StringBuilder ics) {
        line(ics, "END:VCALENDAR");
    }

    private static void appendStep(StringBuilder ics, StepSnapshot step, Instant stamp) {
        LocalDateTime localStart = step.date();
        Instant start = localStart.atZone(PARIS).toInstant();
        Instant end = start.plus(DEFAULT_STEP_DURATION);
        String summary = step.title();
        if (step.role() != null && !step.role().isBlank()) {
            summary = summary + " — " + step.role();
        }
        StringBuilder description = new StringBuilder();
        if (step.companyName() != null) {
            description.append(step.companyName());
        }
        if (step.notes() != null && !step.notes().isBlank()) {
            if (!description.isEmpty()) {
                description.append("\n\n");
            }
            description.append(step.notes());
        }
        line(ics, "BEGIN:VEVENT");
        line(ics, "UID:indezy-step-" + step.id() + "@indezy");
        line(ics, "DTSTAMP:" + UTC.format(stamp));
        line(ics, "DTSTART:" + UTC.format(start));
        line(ics, "DTEND:" + UTC.format(end));
        line(ics, "SUMMARY:" + escape(summary));
        if (!description.isEmpty()) {
            line(ics, "DESCRIPTION:" + escape(description.toString()));
        }
        if (step.workAddress() != null && !step.workAddress().isBlank()) {
            line(ics, "LOCATION:" + escape(step.workAddress()));
        }
        line(ics, "STATUS:" + (step.status() == StepStatus.CANCELED ? "CANCELLED" : "CONFIRMED"));
        line(ics, "END:VEVENT");
    }

    private static void appendBooking(StringBuilder ics, Booking booking, String freelancerName, String location, Instant stamp) {
        String company = booking.getCompany() != null && !booking.getCompany().isBlank() ?
            " (" + booking.getCompany().strip() + ")" : "";
        String summary = freelancerName != null && !freelancerName.isBlank() ?
            "Call — " + freelancerName :
            "Call — " + booking.getName() + company;
        StringBuilder description = new StringBuilder();
        description.append(booking.getName());
        if (booking.getCompany() != null && !booking.getCompany().isBlank()) {
            description.append(" · ").append(booking.getCompany());
        }
        description.append("\n").append(booking.getEmail());
        if (booking.getPhone() != null && !booking.getPhone().isBlank()) {
            description.append("\n").append(booking.getPhone());
        }
        if (booking.getMessage() != null && !booking.getMessage().isBlank()) {
            description.append("\n\n").append(booking.getMessage());
        }
        line(ics, "BEGIN:VEVENT");
        line(ics, "UID:indezy-booking-" + booking.getId() + "@indezy");
        line(ics, "DTSTAMP:" + UTC.format(stamp));
        line(ics, "DTSTART:" + UTC.format(booking.getStartsAt()));
        line(ics, "DTEND:" + UTC.format(booking.getEndsAt()));
        line(ics, "SUMMARY:" + escape(summary));
        line(ics, "DESCRIPTION:" + escape(description.toString()));
        if (location != null && !location.isBlank()) {
            line(ics, "LOCATION:" + escape(location.strip()));
        }
        line(ics, "STATUS:" + (booking.getCancelledAt() != null ? "CANCELLED" : "CONFIRMED"));
        line(ics, "END:VEVENT");
    }

    /** Escapes RFC 5545 text values (\, ;, ,, newlines). */
    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\\", "\\\\")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\n", "\\n")
            .replace(";", "\\;")
            .replace(",", "\\,");
    }

    /** Folds a single iCalendar line at 75 UTF-8 octets per RFC 5545 §3.1. */
    private static void line(StringBuilder out, String value) {
        int octets = 0;
        for (int i = 0; i < value.length();) {
            int cp = value.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            int size = ch.getBytes(StandardCharsets.UTF_8).length;
            if (octets > 0 && octets + size > MAX_LINE_OCTETS) {
                out.append("\r\n ");
                octets = 1;
            }
            out.append(ch);
            octets += size;
            i += Character.charCount(cp);
        }
        out.append("\r\n");
    }
}
