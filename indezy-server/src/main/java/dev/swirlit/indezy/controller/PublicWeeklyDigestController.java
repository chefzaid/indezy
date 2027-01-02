package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.service.WeeklyDigestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The weekly digest's browser and one-click unsubscribe (RFC 8058), used without an account. */
@RestController
@RequestMapping("/public/weekly-digest")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Weekly digest", description = "Stopping the weekly digest from its email")
public class PublicWeeklyDigestController {

    private static final String TOKEN_HEADER = "X-Email-Token";

    private final WeeklyDigestService digests;

    @Operation(summary = "Check whether a weekly digest unsubscribe token is valid and currently subscribed")
    @GetMapping("/status")
    public WeeklyDigestService.UnsubscribeStatus status(@RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return digests.describe(token);
    }

    @Operation(summary = "Stop the weekly digest from the no-login browser unsubscribe page")
    @PostMapping("/unsubscribe")
    public WeeklyDigestService.UnsubscribeStatus unsubscribeFromBrowser(@RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return digests.unsubscribe(token);
    }

    @Operation(summary = "Stop all non-transactional emails from the weekly digest unsubscribe page")
    @PostMapping("/unsubscribe-all")
    public WeeklyDigestService.UnsubscribeStatus unsubscribeAll(@RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return digests.unsubscribeAll(token);
    }

    @Operation(summary = "Stop the weekly digest from the mailbox's one-click unsubscribe (RFC 8058)",
        description = "Posted by the mailbox with List-Unsubscribe=One-Click; answers 200 with no body")
    @PostMapping("/unsubscribe/{token}")
    public ResponseEntity<Void> unsubscribe(@PathVariable @jakarta.validation.constraints.Size(max = 200) String token) {
        digests.unsubscribe(token);
        return ResponseEntity.ok().build();
    }
}
