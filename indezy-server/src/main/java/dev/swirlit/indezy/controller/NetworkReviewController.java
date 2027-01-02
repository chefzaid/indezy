package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.NetworkReviewService;
import dev.swirlit.indezy.service.ReputationAiService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Members' reviews of clients and ESNs (Mission & Interview tracks), helpful votes, and contextual nudges. */
@RestController
@RequestMapping("/network/reviews")
@RequiredArgsConstructor
@Validated
@Tag(name = "Network reviews", description = "Reviews of clients and ESNs across Mission and Interview tracks")
public class NetworkReviewController {

    private final NetworkReviewService reviews;
    private final ReputationAiService reputationAi;
    private final AccessGuard accessGuard;

    @Operation(summary = "What the network's members say of one of the workspace's clients")
    @GetMapping("/client/{clientId}")
    public NetworkReviewDtos.Company company(@PathVariable Long clientId,
                                             @RequestParam(required = false) NetworkReviewTrack track,
                                             @RequestParam(defaultValue = "false") boolean verifiedOnly,
                                             @RequestParam(defaultValue = "NEWEST") @Size(max = 40) String sort) {
        return reviews.company(SecurityUtils.getCurrentUserId(), workspace(), clientId, track, verifiedOnly, sort);
    }

    @Operation(summary = "Write or rewrite the member's review",
        description = "Mission track needs a won mission; Interview track needs an interview, offer, or closed post-interview opportunity")
    @PutMapping("/client/{clientId}")
    public NetworkReviewDtos.Company write(@PathVariable Long clientId, @Valid @RequestBody NetworkReviewDtos.Draft draft) {
        return reviews.write(SecurityUtils.getCurrentUserId(), workspace(), clientId, draft);
    }

    @Operation(summary = "Delete the member's review on the chosen track")
    @DeleteMapping("/client/{clientId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long clientId,
                       @RequestParam(defaultValue = "MISSION") NetworkReviewTrack track,
                       @RequestParam(required = false) Long version) {
        reviews.delete(SecurityUtils.getCurrentUserId(), workspace(), clientId, track, version);
    }

    @Operation(summary = "Toggle the member's helpful vote on a published review")
    @PostMapping("/{reviewId}/helpful")
    public NetworkReviewDtos.HelpfulVoteResult toggleHelpful(@PathVariable Long reviewId) {
        return reviews.toggleHelpful(SecurityUtils.getCurrentUserId(), reviewId);
    }

    @Operation(summary = "Rewrite a review draft factually, removing PII, contact names, and defamation risk")
    @PostMapping("/client/{clientId}/polish")
    public NetworkReviewDtos.PolishResponse polish(@PathVariable Long clientId,
                                                   @Valid @RequestBody NetworkReviewDtos.PolishRequest request) {
        return reputationAi.polish(SecurityUtils.getCurrentUserId(), workspace(), clientId, request);
    }

    @Operation(summary = "Contextual nudges for clients and ESNs ready for an anonymous review")
    @GetMapping("/nudges")
    public List<NetworkReviewDtos.ReviewNudge> nudges() {
        return reviews.nudges(SecurityUtils.getCurrentUserId(), workspace());
    }

    private Long workspace() {
        return accessGuard.requireWorkspace(null);
    }
}
