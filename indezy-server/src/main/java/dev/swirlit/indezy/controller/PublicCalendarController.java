package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.service.CalendarIcsService;
import dev.swirlit.indezy.service.RecentAttempts;
import dev.swirlit.indezy.util.ClientAddress;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.validation.annotation.Validated;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;

/** Private token-authenticated .ics calendar subscription endpoint for external calendar apps. */
@RestController
@RequestMapping("/public/calendar")
@RequiredArgsConstructor
@Validated
@Tag(name = "Calendar Feed", description = "Subscribable .ics feed protected by a private workspace token")
public class PublicCalendarController {

    private static final MediaType TEXT_CALENDAR = MediaType.parseMediaType("text/calendar; charset=UTF-8");
    private static final int FEED_REQUESTS_PER_MINUTE = 60;

    private final CalendarIcsService calendar;
    private final RecentAttempts byAddress = new RecentAttempts(FEED_REQUESTS_PER_MINUTE, Duration.ofMinutes(1), 2_000);
    private Clock clock = Clock.systemUTC();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setClock(Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    @Operation(summary = "Subscribe to the workspace's .ics calendar feed")
    @GetMapping("/{token}.ics")
    public ResponseEntity<String> feed(@PathVariable @Size(max = 160) String token, HttpServletRequest http) {
        if (!byAddress.tryAcquire(ClientAddress.of(http), clock.instant())) {
            throw new TooManyRequestsException("Too many calendar feed requests: try again shortly", Duration.ofMinutes(1));
        }
        return ResponseEntity.ok()
            .contentType(TEXT_CALENDAR)
            .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePrivate())
            .body(calendar.exportByFeedToken(token));
    }
}
