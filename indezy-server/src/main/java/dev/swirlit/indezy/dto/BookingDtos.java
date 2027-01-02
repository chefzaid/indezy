package dev.swirlit.indezy.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** The booking link's settings, what it shows a recruiter, and the calls booked through it. */
public final class BookingDtos {

    private BookingDtos() {
    }

    /** Hours of one weekday, in Paris time. */
    public record Window(@NotNull DayOfWeek dayOfWeek, @NotNull LocalTime start, @NotNull LocalTime end) {
    }

    /** The settings as written. */
    public record Settings(
        boolean enabled,
        @NotBlank @Size(max = 100) String title,
        @Min(15) @Max(120) int durationMinutes,
        @Min(0) @Max(60) int bufferMinutes,
        @Min(0) @Max(168) int minNoticeHours,
        @Min(1) @Max(60) int maxDaysAhead,
        @NotNull @Size(max = 28) List<@Valid Window> windows,
        @Size(max = 255) String location,
        Long version) {
        public Settings {
            windows = windows == null ? null : List.copyOf(windows);
        }

        public Settings(boolean enabled, String title, int durationMinutes, int bufferMinutes, int minNoticeHours,
                        int maxDaysAhead, List<Window> windows) {
            this(enabled, title, durationMinutes, bufferMinutes, minNoticeHours, maxDaysAhead, windows, null, null);
        }
    }

    /** The settings as shown, with the link's slug (none until saved once). */
    public record Page(String slug, Settings settings) {
    }

    /** One day's free starts, in Paris time. */
    public record Day(LocalDate date, List<Instant> starts) {
        public Day {
            starts = List.copyOf(starts);
        }
    }

    /** What the link shows: who, how long a call lasts, optional location, and the free starts day by day. */
    public record PublicPage(String freelancer, String title, int durationMinutes, String timeZone, List<Day> days, String location) {
        public PublicPage {
            days = List.copyOf(days);
        }

        public PublicPage(String freelancer, String title, int durationMinutes, String timeZone, List<Day> days) {
            this(freelancer, title, durationMinutes, timeZone, days, null);
        }

        @Override
        public String toString() {
            return "PublicPage[durationMinutes=" + durationMinutes + ", days=" + days.size() + "]";
        }
    }

    /** A recruiter's booking. */
    public record Request(
        @NotNull Instant start,
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Email @Size(max = 200) String email,
        @Size(max = 100) String company,
        @Size(max = 500) String message,
        @Size(max = 40) String phone) {
        public Request(Instant start, String name, String email, String company, String message) {
            this(start, name, email, company, message, null);
        }

        @Override
        public String toString() {
            return "Request[start=" + start + "]";
        }
    }

    /** A call as the freelancer sees it. */
    public record Booking(Long id, Instant startsAt, Instant endsAt, String name, String email, String company, String message,
                          Instant cancelledAt, Long contactId, Long projectId, String phone, Long version) {
        @Override
        public String toString() {
            return "Booking[" + id + "]";
        }
    }

    /** What the recruiter is told once booked, including their token to download the .ics or cancel. */
    public record Confirmation(Instant startsAt, Instant endsAt, String freelancer, String cancelToken, String location) {
        public Confirmation(Instant startsAt, Instant endsAt, String freelancer, String cancelToken) {
            this(startsAt, endsAt, freelancer, cancelToken, null);
        }

        @Override
        public String toString() {
            return "Confirmation[" + startsAt + "]";
        }
    }

    /** Options when turning a booked call into a CRM contact (and optionally a pipeline opportunity). */
    public record ConvertRequest(boolean createProject, @Size(max = 255) String projectRole, Long version) {
        public ConvertRequest(boolean createProject, String projectRole) {
            this(createProject, projectRole, null);
        }
    }

    /** Identifiers of the CRM records created or linked from a booking. */
    public record ConvertResult(Long clientId, Long contactId, Long projectId) {
    }
}
