package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.BookingDtos;
import dev.swirlit.indezy.dto.UnavailabilityDtos.PeriodView;
import dev.swirlit.indezy.dto.UnavailabilityDtos.PeriodWrite;
import dev.swirlit.indezy.model.enums.UnavailabilityKind;
import dev.swirlit.indezy.service.CalendarIcsService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UnavailabilityIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired private CalendarIcsService icsService;

    @Test
    void crudBlocksBookingSlotsAppearsInIcsFeedAndEnforcesIsolation() {
        // 1. Open Alice's booking page Monday-Friday 09:00-17:00
        List<BookingDtos.Window> windows = List.of(
            new BookingDtos.Window(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(17, 0)),
            new BookingDtos.Window(DayOfWeek.TUESDAY, LocalTime.of(9, 0), LocalTime.of(17, 0)),
            new BookingDtos.Window(DayOfWeek.WEDNESDAY, LocalTime.of(9, 0), LocalTime.of(17, 0)),
            new BookingDtos.Window(DayOfWeek.THURSDAY, LocalTime.of(9, 0), LocalTime.of(17, 0)),
            new BookingDtos.Window(DayOfWeek.FRIDAY, LocalTime.of(9, 0), LocalTime.of(17, 0)));
        ResponseEntity<BookingDtos.Page> pageResp = call(alice, HttpMethod.PUT, "/users/booking-page",
            new BookingDtos.Settings(true, "Intro call", 30, 0, 1, 21, windows), BookingDtos.Page.class);
        assertThat(pageResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        String slug = pageResp.getBody().slug();

        // 2. Pick a future weekday within maxDaysAhead and create an unavailability period covering it
        LocalDate start = LocalDate.now().plusDays(3);
        LocalDate end = start.plusDays(4);
        ResponseEntity<PeriodView> created = call(alice, HttpMethod.POST, "/calendar/unavailability",
            new PeriodWrite(start, end, UnavailabilityKind.VACATION, "Summer Break", true, true, null),
            PeriodView.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long periodId = created.getBody().id();
        assertThat(created.getBody().workingDays()).isPositive();

        // 3. Public booking page offers ZERO slots inside [start, end]
        ResponseEntity<BookingDtos.PublicPage> pub = call(alice, HttpMethod.GET, "/public/booking/" + slug, null, BookingDtos.PublicPage.class);
        assertThat(pub.getStatusCode()).isEqualTo(HttpStatus.OK);
        for (BookingDtos.Day day : pub.getBody().days()) {
            assertThat(day.date().isBefore(start) || day.date().isAfter(end))
                .as("Booking slot date %s should not fall within [%s, %s]", day.date(), start, end)
                .isTrue();
        }

        // 4. Workspace .ics export includes TRANSP:OPAQUE all-day VEVENT
        String ics = icsService.exportWorkspace(alice.freelanceId());
        assertThat(ics).contains("UID:indezy-unavailability-" + periodId + "@indezy");
        assertThat(ics).contains("TRANSP:OPAQUE");
        assertThat(ics).contains("SUMMARY:Summer Break");

        // 5. Bob isolation
        assertThat(call(bob, HttpMethod.DELETE, "/calendar/unavailability/" + periodId, null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 6. Delete works for Alice
        assertThat(call(alice, HttpMethod.DELETE, "/calendar/unavailability/" + periodId, null, Void.class)
            .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }
}
