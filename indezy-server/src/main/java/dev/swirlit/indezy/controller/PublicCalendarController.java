package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.service.CalendarIcsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/** Private token-authenticated .ics calendar subscription endpoint for external calendar apps. */
@RestController
@RequestMapping("/public/calendar")
@RequiredArgsConstructor
@Tag(name = "Calendar Feed", description = "Subscribable .ics feed protected by a private workspace token")
public class PublicCalendarController {

    private static final MediaType TEXT_CALENDAR = MediaType.parseMediaType("text/calendar; charset=UTF-8");

    private final CalendarIcsService calendar;

    @Operation(summary = "Subscribe to the workspace's .ics calendar feed")
    @GetMapping("/{token}.ics")
    public ResponseEntity<String> feed(@PathVariable String token) {
        return ResponseEntity.ok()
            .contentType(TEXT_CALENDAR)
            .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePrivate())
            .body(calendar.exportByFeedToken(token));
    }
}
