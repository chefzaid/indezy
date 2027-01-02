package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BookingDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.UnavailabilityPeriod;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.UnavailabilityPeriodRepository;
import dev.swirlit.indezy.util.Tokens;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Slot availability calculation, booking rate-limit checks, token/slug helpers, and DTO mapping extracted from {@link BookingService}.
 */
final class BookingSlotAvailabilityHelper {

    private static final String SLUG_LETTERS = "abcdefghijkmnpqrstuvwxyz23456789";
    private static final int SLUG_LENGTH = 16;
    private static final Set<StepStatus> NOT_BUSY = Set.of(StepStatus.CANCELED, StepStatus.FAILED);

    private BookingSlotAvailabilityHelper() {
    }

    static List<BookingDtos.Day> free(BookingPage page, Clock clock, BookingRepository bookings,
                                      InterviewStepRepository steps, UnavailabilityPeriodRepository unavailability) {
        Instant now = clock.instant();
        LocalDateTime from = LocalDateTime.ofInstant(now.minus(BookingService.STEP_LENGTH), BookingSlots.PARIS);
        LocalDateTime to = LocalDateTime.ofInstant(now.plus(Duration.ofDays(page.getMaxDaysAhead() + 2L)), BookingSlots.PARIS);
        List<BookingSlots.Busy> busy = new ArrayList<>(Stream.concat(
            bookings.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(page.getFreelanceId(), now).stream()
                .filter(booking -> booking.getCancelledAt() == null)
                .map(booking -> new BookingSlots.Busy(booking.getStartsAt(), booking.getEndsAt())),
            steps.findByFreelanceIdAndDateBetween(page.getFreelanceId(), from, to).stream()
                .filter(step -> step.getDate() != null && !NOT_BUSY.contains(step.getStatus()))
                .map(step -> {
                    Instant start = step.getDate().atZone(BookingSlots.PARIS).toInstant();
                    return new BookingSlots.Busy(start, start.plus(BookingService.STEP_LENGTH));
                }))
            .toList());
        if (unavailability != null) {
            unavailability.findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(
                    page.getFreelanceId(), from.toLocalDate(), to.toLocalDate()).stream()
                .filter(UnavailabilityPeriod::isBlockBooking)
                .forEach(p -> busy.add(new BookingSlots.Busy(
                    p.getStartDate().atStartOfDay(BookingSlots.PARIS).toInstant(),
                    p.getEndDate().plusDays(1).atStartOfDay(BookingSlots.PARIS).toInstant())));
        }
        return BookingSlots.free(page, now, busy);
    }

    static void limit(Long freelanceId, String address, Clock clock, BookingRepository bookings, RecentAttempts byAddress) {
        Instant now = clock.instant();
        LocalDateTime dayAgo = LocalDateTime.ofInstant(now.minus(Duration.ofDays(1)), ZoneId.systemDefault());
        if (bookings.countByFreelanceIdAndCreatedAtAfter(freelanceId, dayAgo) >= BookingService.PER_DAY) {
            throw new TooManyRequestsException("This link takes no more bookings today", Duration.ofHours(1));
        }
        if (!byAddress.tryAcquire(address, now)) {
            throw new TooManyRequestsException("Too many bookings from here: try again later", Duration.ofHours(1));
        }
    }

    static Booking byCancelToken(String token, BookingRepository bookings, Predicate<Long> ownerActive) {
        if (token == null || token.isBlank()) {
            throw new ResourceNotFoundException("Booking not found");
        }
        String cleaned = token.strip();
        return bookings.findByCancelToken(Tokens.sha256Hex(cleaned))
            .or(() -> bookings.findByCancelToken(cleaned))
            .filter(booking -> ownerActive.test(booking.getFreelanceId()))
            .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
    }

    static String newSlug(SecureRandom random) {
        StringBuilder slug = new StringBuilder(SLUG_LENGTH);
        for (int i = 0; i < SLUG_LENGTH; i++) {
            slug.append(SLUG_LETTERS.charAt(random.nextInt(SLUG_LETTERS.length())));
        }
        return slug.toString();
    }

    static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    static BookingDtos.Page toDto(BookingPage page) {
        return new BookingDtos.Page(page.getSlug(), new BookingDtos.Settings(page.isEnabled(), page.getTitle(), page.getDurationMinutes(),
            page.getBufferMinutes(), page.getMinNoticeHours(), page.getMaxDaysAhead(), page.getWindows().stream()
            .map(window -> new BookingDtos.Window(window.getDayOfWeek(), window.getStart(), window.getEnd())).toList(),
            page.getLocation(), page.getVersion()));
    }

    static BookingDtos.Booking toDto(Booking booking) {
        return new BookingDtos.Booking(booking.getId(), booking.getStartsAt(), booking.getEndsAt(), booking.getName(), booking.getEmail(),
            booking.getCompany(), booking.getMessage(), booking.getCancelledAt(), booking.getContactId(), booking.getProjectId(),
            booking.getPhone(), booking.getVersion());
    }
}
