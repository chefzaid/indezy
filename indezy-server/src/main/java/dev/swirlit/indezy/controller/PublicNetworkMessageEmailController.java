package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.service.NetworkMessageEmailService;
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

/** The unread messages email's browser and one-click unsubscribe (RFC 8058), used without an account. */
@RestController
@RequestMapping("/public/network-messages")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Network messages email", description = "Stopping the unread messages emails from one of them")
public class PublicNetworkMessageEmailController {

    private static final String TOKEN_HEADER = "X-Email-Token";

    private final NetworkMessageEmailService emails;

    @Operation(summary = "Check whether a network unread-messages unsubscribe token is valid and subscribed")
    @GetMapping("/status")
    public NetworkMessageEmailService.UnsubscribeStatus status(@RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return emails.describe(token);
    }

    @Operation(summary = "Stop unread-messages emails from the no-login browser unsubscribe page")
    @PostMapping("/unsubscribe")
    public NetworkMessageEmailService.UnsubscribeStatus unsubscribeFromBrowser(@RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return emails.unsubscribe(token);
    }

    @Operation(summary = "Stop all non-transactional emails from the unread-messages unsubscribe page")
    @PostMapping("/unsubscribe-all")
    public NetworkMessageEmailService.UnsubscribeStatus unsubscribeAll(@RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return emails.unsubscribeAll(token);
    }

    @Operation(summary = "Stop the unread messages emails from the mailbox's one-click unsubscribe (RFC 8058)",
        description = "Posted by the mailbox with List-Unsubscribe=One-Click; answers 200 with no body")
    @PostMapping("/unsubscribe/{token}")
    public ResponseEntity<Void> unsubscribe(@PathVariable @jakarta.validation.constraints.Size(max = 200) String token) {
        emails.unsubscribe(token);
        return ResponseEntity.ok().build();
    }
}
