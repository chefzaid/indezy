package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.NetworkInvitationDtos;
import dev.swirlit.indezy.service.NetworkInvitationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * An invitation to the member network, read and declined from its link without an account. The page sends the link's
 * token in the {@value #TOKEN_HEADER} header, never in the URL, so the server's and proxies' access logs do not keep it;
 * only the email's one-click unsubscribe, which mail clients call by the address the email gives, has it in the path.
 */
@RestController
@RequestMapping("/public/network-invitations")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Network invitations", description = "The invitations to the member network, from their link")
public class PublicNetworkInvitationController {

    static final String TOKEN_HEADER = "X-Invitation-Token";
    private static final String TOKEN_DESCRIPTION = "The token after # in the invitation's link";

    private final NetworkInvitationService invitations;

    @Operation(summary = "Who invites, and whether the address declined every invitation")
    @GetMapping
    public NetworkInvitationDtos.PublicInvitation read(@Parameter(description = TOKEN_DESCRIPTION) @RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return invitations.read(token);
    }

    @Operation(summary = "Never be invited to the network again")
    @PostMapping("/decline")
    public NetworkInvitationDtos.PublicInvitation decline(@Parameter(description = TOKEN_DESCRIPTION) @RequestHeader(TOKEN_HEADER) @jakarta.validation.constraints.Size(max = 200) String token) {
        return invitations.decline(token);
    }

    @Operation(summary = "The email's one-click unsubscribe (RFC 8058): never be invited again")
    @PostMapping("/{token}/decline")
    public NetworkInvitationDtos.PublicInvitation declineInOneClick(@PathVariable @jakarta.validation.constraints.Size(max = 200) String token) {
        return invitations.decline(token);
    }
}
