package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.service.NetworkNoticeEmailService;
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

/** The network notifications email's browser and one-click unsubscribe (RFC 8058), used without an account. */
@RestController
@RequestMapping("/public/network-notifications")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Network notifications email", description = "Stopping the notifications emails from one of them")
public class PublicNetworkNoticeEmailController {

    private static final String TOKEN_HEADER = "X-Email-Token";

    private final NetworkNoticeEmailService emails;

    @Operation(summary = "Check whether a network notifications unsubscribe token is valid and subscribed")
    @GetMapping("/status")
    public NetworkNoticeEmailService.UnsubscribeStatus status(@RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return emails.describe(token);
    }

    @Operation(summary = "Stop every network notifications email from the no-login browser unsubscribe page")
    @PostMapping("/unsubscribe")
    public NetworkNoticeEmailService.UnsubscribeStatus unsubscribeFromBrowser(@RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return emails.unsubscribe(token);
    }

    @Operation(summary = "Stop all non-transactional emails from the network notifications unsubscribe page")
    @PostMapping("/unsubscribe-all")
    public NetworkNoticeEmailService.UnsubscribeStatus unsubscribeAll(@RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return emails.unsubscribeAll(token);
    }

    @Operation(summary = "Stop every network notifications email from the mailbox's one-click unsubscribe (RFC 8058)",
        description = "Posted by the mailbox with List-Unsubscribe=One-Click; answers 200 with no body")
    @PostMapping("/unsubscribe/{token}")
    public ResponseEntity<Void> unsubscribe(@PathVariable @jakarta.validation.constraints.Size(max = 200) String token) {
        emails.unsubscribe(token);
        return ResponseEntity.ok().build();
    }
}
