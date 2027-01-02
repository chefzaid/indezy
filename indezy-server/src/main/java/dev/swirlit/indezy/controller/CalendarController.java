package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.CalendarIcsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Authenticated workspace calendar exports and private subscribable feed token management. */
@RestController
@RequestMapping("/calendar")
@RequiredArgsConstructor
@Tag(name = "Calendar", description = "Export interview steps and booked calls as .ics or subscribe via a private feed")
public class CalendarController {

    private static final MediaType TEXT_CALENDAR = MediaType.parseMediaType("text/calendar; charset=UTF-8");

    private final CalendarIcsService calendar;
    private final AccessGuard accessGuard;

    @Operation(summary = "Download the workspace's calendar (.ics)")
    @GetMapping("/export.ics")
    public ResponseEntity<String> exportIcs() {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return ResponseEntity.ok()
            .contentType(TEXT_CALENDAR)
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("indezy-calendar.ics").build().toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(calendar.exportWorkspace(freelanceId));
    }

    @Operation(summary = "Get (or initialize) the private .ics feed token")
    @GetMapping("/feed-token")
    public Map<String, String> feedToken() {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return Map.of("token", calendar.feedToken(freelanceId));
    }

    @Operation(summary = "Rotate the private .ics feed token; the previous URL stops working")
    @PostMapping("/feed-token/renew")
    public Map<String, String> renewFeedToken(
            @org.springframework.web.bind.annotation.RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return Map.of("token", calendar.renewFeedToken(freelanceId, version));
    }
}
