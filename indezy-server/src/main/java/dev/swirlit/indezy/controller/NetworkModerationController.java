package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.NetworkModerationDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.service.NetworkModerationService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Members report posts, comments and members; administrators decide in the moderation queue. */
@RestController
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Network moderation", description = "Reports of the member network and the administrators' moderation queue")
public class NetworkModerationController {

    private final NetworkModerationService moderation;
    private final AdminService admin;

    @Operation(summary = "Report a post to the moderators", description = "Once while the report is open")
    @PostMapping("/network/posts/{id}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reportPost(@PathVariable Long id, @Valid @RequestBody NetworkModerationDtos.NewReport request) {
        moderation.reportPost(SecurityUtils.getCurrentUserId(), id, request);
    }

    @Operation(summary = "Report a comment to the moderators", description = "Once while the report is open")
    @PostMapping("/network/comments/{id}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reportComment(@PathVariable Long id, @Valid @RequestBody NetworkModerationDtos.NewReport request) {
        moderation.reportComment(SecurityUtils.getCurrentUserId(), id, request);
    }

    @Operation(summary = "Report a message of one's conversation to the moderators, its text going with the report",
        description = "Once while the report is open")
    @PostMapping("/network/messages/{id}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reportMessage(@PathVariable Long id, @Valid @RequestBody NetworkModerationDtos.NewReport request) {
        moderation.reportMessage(SecurityUtils.getCurrentUserId(), id, request);
    }

    @Operation(summary = "Report a member to the moderators", description = "Once while the report is open")
    @PostMapping("/network/members/{handle}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reportMember(@PathVariable @jakarta.validation.constraints.Size(max = 60) String handle,
                             @Valid @RequestBody NetworkModerationDtos.NewReport request) {
        moderation.reportMember(SecurityUtils.getCurrentUserId(), handle, request);
    }

    @Operation(summary = "The moderation queue: the open reports, the oldest first, and the latest decisions")
    @GetMapping("/admin/network/reports")
    public NetworkModerationDtos.Queue queue() {
        admin.requireAdmin(SecurityUtils.getCurrentUserId());
        return moderation.queue();
    }

    @Operation(summary = "The reports at a glance", description = "By reason, by target, the open ones by age, the companies whose reviews were reported")
    @GetMapping("/admin/network/reports/dashboard")
    public NetworkModerationDtos.Dashboard dashboard(@RequestParam(defaultValue = "90") @Min(1) @Max(365) int days) {
        admin.requireAdmin(SecurityUtils.getCurrentUserId());
        return moderation.dashboard(days);
    }

    @Operation(summary = "Decide a report", description = "The decision falls on every open report of the same target")
    @PutMapping("/admin/network/reports/{id}")
    public NetworkModerationDtos.Queue decide(@PathVariable Long id, @Valid @RequestBody NetworkModerationDtos.Decision decision) {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        return moderation.decide(adminId, id, decision);
    }

    @Operation(summary = "Report a review", description = "A published review of a client or an ESN")
    @PostMapping("/network/reviews/{id}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reportReview(@PathVariable Long id, @Valid @RequestBody NetworkModerationDtos.NewReport request) {
        moderation.reportReview(SecurityUtils.getCurrentUserId(), id, request);
    }

    @Operation(summary = "Publish, edited or not, or reject a review the filter held")
    @PutMapping("/admin/network/held-reviews/{id}")
    public NetworkModerationDtos.Queue releaseReview(@PathVariable Long id, @Valid @RequestBody NetworkReviewDtos.Release release) {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        return moderation.releaseReview(adminId, id, release);
    }

    @Operation(summary = "Publish or reject a post or a comment the spam score held")
    @PutMapping("/admin/network/held/{id}")
    public NetworkModerationDtos.Queue release(@PathVariable Long id, @RequestParam boolean publish,
                                               @RequestParam(required = false) Long version) {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        return moderation.release(adminId, id, publish, version);
    }

    @Operation(summary = "Network members currently banned or under an active suspension")
    @GetMapping("/admin/network/sanctioned")
    public java.util.List<NetworkModerationDtos.SanctionedMember> sanctioned() {
        admin.requireAdmin(SecurityUtils.getCurrentUserId());
        return moderation.sanctioned();
    }

    @Operation(summary = "Unban a network member or lift their active suspension")
    @DeleteMapping("/admin/network/sanctioned/{accountId}")
    public java.util.List<NetworkModerationDtos.SanctionedMember> liftSanction(@PathVariable Long accountId,
                                                                               @RequestParam(required = false) Long version) {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        return moderation.liftSanction(adminId, accountId, version);
    }
}
