package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.model.enums.NetworkAvailability;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.service.NetworkAboutService;
import dev.swirlit.indezy.service.NetworkDirectoryService;
import dev.swirlit.indezy.service.NetworkFollowRequestService;
import dev.swirlit.indezy.service.NetworkFollowService;
import dev.swirlit.indezy.service.NetworkNotificationService;
import dev.swirlit.indezy.service.NetworkPageViewService;
import dev.swirlit.indezy.service.NetworkRecommendationService;
import dev.swirlit.indezy.service.NetworkService;
import dev.swirlit.indezy.service.NetworkSuggestionService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
import java.util.Map;

/** The member network: joining, the member card, and the handles. Off until an administrator turns it on. */
@RestController
@RequestMapping("/network")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Network", description = "The member network of freelancers, joined by choice")
public class NetworkController {

    private final NetworkService network;
    private final NetworkFollowService follows;
    private final NetworkFollowRequestService followRequests;
    private final NetworkDirectoryService directory;
    private final NetworkSuggestionService suggestions;
    private final NetworkNotificationService notices;
    private final NetworkRecommendationService recommendations;
    private final NetworkPageViewService pageViews;
    private final NetworkAboutService about;

    @Operation(summary = "Whether the account joined, its handle and what its card shows")
    @GetMapping("/membership")
    public NetworkDtos.Membership membership() {
        return network.membership(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Join the network, or change the handle and the card", description = "409 for a handle another member holds")
    @PutMapping("/membership")
    public NetworkDtos.Membership join(@Valid @RequestBody NetworkDtos.Join request) {
        return network.join(SecurityUtils.getCurrentUserId(), request);
    }

    @Operation(summary = "Leave the network: the card is hidden at once")
    @DeleteMapping("/membership")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(@RequestParam(required = false) Long version) {
        network.leave(SecurityUtils.getCurrentUserId(), version);
    }

    @Operation(summary = "Verify the member against the public company registry, from the billing SIRET",
        description = "409 without a SIRET, for an establishment the registry does not have active or that names someone else; 503 when it cannot be asked")
    @PostMapping("/membership/verification")
    public NetworkDtos.Membership verify(@RequestParam(required = false) Long version) {
        return network.verify(SecurityUtils.getCurrentUserId(), version);
    }

    @Operation(summary = "Whether a handle can be taken")
    @GetMapping("/handles/{handle}")
    public NetworkDtos.HandleAvailability handle(@PathVariable @Size(max = 60) String handle) {
        return network.availability(SecurityUtils.getCurrentUserId(), handle);
    }

    @Operation(summary = "The member directory: members found by a skill, a city, an availability or remote work",
        description = "On what each card shows only; 20 a page, by last name")
    @GetMapping("/members")
    public NetworkDtos.Directory directory(@RequestParam(required = false) @Size(max = 60) String skill, @RequestParam(required = false) @Size(max = 100) String city,
                                           @RequestParam(required = false) NetworkAvailability availability,
                                           @RequestParam(required = false) Boolean remote,
                                           @RequestParam(defaultValue = "0") @Min(0) @jakarta.validation.constraints.Max(10_000) int page,
                                           @RequestParam(defaultValue = "false") boolean now) {
        return directory.search(SecurityUtils.getCurrentUserId(), new NetworkDirectoryService.Search(skill, city, availability, remote, page, now));
    }

    @Operation(summary = "Members to mention: handle, first or last name starting with what was typed, those followed first, 5 at most")
    @GetMapping("/mentions")
    public List<NetworkDtos.MemberCard> mentions(@RequestParam(defaultValue = "") @Size(max = 100) String q) {
        return directory.mentions(SecurityUtils.getCurrentUserId(), q);
    }

    @Operation(summary = "A member's About section and the missions they won, if they list them",
        description = "Never the client; nothing of a private card to a member not following it")
    @GetMapping("/members/{handle}/about")
    public NetworkDtos.MemberAbout about(@PathVariable @Size(max = 60) String handle) {
        return about.of(SecurityUtils.getCurrentUserId(), handle);
    }

    @Operation(summary = "The member's own About section, and whether their won missions show")
    @GetMapping("/membership/about")
    public NetworkDtos.About myAbout() {
        return about.mine(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Save the member's About section (1,000 characters at most) and whether their won missions show")
    @PutMapping("/membership/about")
    public NetworkDtos.About saveAbout(@Valid @RequestBody NetworkDtos.About request) {
        return about.save(SecurityUtils.getCurrentUserId(), request);
    }

    @Operation(summary = "The members the viewer follows who follow the member too", description = "How many, and the first three")
    @GetMapping("/members/{handle}/mutual")
    public NetworkDtos.MutualFollows mutual(@PathVariable @Size(max = 60) String handle) {
        return follows.mutual(SecurityUtils.getCurrentUserId(), handle);
    }

    @Operation(summary = "The viewer opened a member's page", description = "Kept once a day per pair for 90 days; one's own page counts nothing")
    @PostMapping("/members/{handle}/views")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void viewed(@PathVariable @Size(max = 60) String handle) {
        pageViews.record(SecurityUtils.getCurrentUserId(), handle);
    }

    @Operation(summary = "Who viewed the member's page in the last 90 days",
        description = "Those browsing privately are counted without a name; a member browsing privately sees no names; 50 named viewers per page")
    @GetMapping("/page-views")
    public NetworkDtos.PageViews pageViews(@RequestParam(defaultValue = "0") @Min(0) @jakarta.validation.constraints.Max(10_000) int page) {
        return pageViews.viewers(SecurityUtils.getCurrentUserId(), page);
    }

    @Operation(summary = "Browse other members' pages privately, or no longer")
    @PutMapping("/page-views/private")
    public NetworkDtos.PageViews privateViewing(@RequestParam boolean on, @RequestParam(required = false) Long version) {
        return pageViews.setPrivateViewing(SecurityUtils.getCurrentUserId(), on, version);
    }

    @Operation(summary = "A member's recommendations: the testimonials they approved for their public page, the latest first",
        description = "None for a private card the viewer does not follow; 404 as for the member's card")
    @GetMapping("/members/{handle}/recommendations")
    public List<TestimonialDtos.Shown> recommendations(@PathVariable @Size(max = 60) String handle) {
        return recommendations.recommendations(SecurityUtils.getCurrentUserId(), handle);
    }

    @Operation(summary = "The network's search for members",
        description = "Every word typed names the member by the start of their handle, first or last name, a skill or their city, or within " +
            "their headline, on what their cards show; by name first, then those followed; 20 a page")
    @GetMapping("/search/members")
    public NetworkDtos.Directory searchMembers(@RequestParam(defaultValue = "") @Size(max = 100) String q,
                                               @RequestParam(defaultValue = "0") @Min(0) @jakarta.validation.constraints.Max(10_000) int page,
                                               @RequestParam(required = false) @Size(max = 100) String city,
                                               @RequestParam(required = false) NetworkAvailability availability,
                                               @RequestParam(required = false) Boolean remote,
                                               @RequestParam(defaultValue = "false") boolean now) {
        return directory.find(SecurityUtils.getCurrentUserId(), q, page, new NetworkDirectoryService.Search(null, city, availability, remote, page, now));
    }

    @Operation(summary = "Members to follow, each with its reason: followed by members the viewer follows, same skills or city")
    @GetMapping("/suggestions")
    public List<NetworkDtos.Suggestion> suggestions() {
        return suggestions.suggestions(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "A member's card, for members", description = "409 until the account joins, 404 for a handle no member holds")
    @GetMapping("/members/{handle}")
    public NetworkDtos.MemberCard card(@PathVariable @Size(max = 60) String handle) {
        return network.card(SecurityUtils.getCurrentUserId(), handle);
    }

    @Operation(summary = "A member's page: the card, the counts, the skills shared with the viewer and who follows whom")
    @GetMapping("/members/{handle}/page")
    public NetworkDtos.MemberPage page(@PathVariable @Size(max = 60) String handle) {
        return follows.page(SecurityUtils.getCurrentUserId(), handle);
    }

    @Operation(summary = "Follow a member", description = "400 for the viewer's own handle")
    @PutMapping("/members/{handle}/follow")
    public NetworkDtos.MemberPage follow(@PathVariable @Size(max = 60) String handle) {
        return follows.follow(SecurityUtils.getCurrentUserId(), handle);
    }

    @Operation(summary = "Stop following a member")
    @DeleteMapping("/members/{handle}/follow")
    public NetworkDtos.MemberPage unfollow(@PathVariable @Size(max = 60) String handle) {
        return follows.unfollow(SecurityUtils.getCurrentUserId(), handle);
    }

    @Operation(summary = "The members, still in the network, who follow a member")
    @GetMapping("/members/{handle}/followers")
    public ResponseEntity<List<NetworkDtos.MemberCard>> followers(@PathVariable @Size(max = 60) String handle,
                                                                  @RequestParam(required = false) @Min(0)
                                                                  @jakarta.validation.constraints.Max(10_000) Integer page,
                                                                  @RequestParam(required = false) @jakarta.validation.constraints.Min(1)
                                                                  @jakarta.validation.constraints.Max(OptionalPagination.MAX_SIZE) Integer size) {
        return OptionalPagination.slice(follows.followers(SecurityUtils.getCurrentUserId(), handle), page, size);
    }

    @Operation(summary = "The members, still in the network, a member follows")
    @GetMapping("/members/{handle}/following")
    public ResponseEntity<List<NetworkDtos.MemberCard>> following(@PathVariable @Size(max = 60) String handle,
                                                                  @RequestParam(required = false) @Min(0)
                                                                  @jakarta.validation.constraints.Max(10_000) Integer page,
                                                                  @RequestParam(required = false) @jakarta.validation.constraints.Min(1)
                                                                  @jakarta.validation.constraints.Max(OptionalPagination.MAX_SIZE) Integer size) {
        return OptionalPagination.slice(follows.following(SecurityUtils.getCurrentUserId(), handle), page, size);
    }

    @Operation(summary = "Mute a member: their posts are hidden, the follow stays")
    @PutMapping("/members/{handle}/mute")
    public NetworkDtos.MemberPage mute(@PathVariable @Size(max = 60) String handle) {
        return follows.mute(SecurityUtils.getCurrentUserId(), handle, true);
    }

    @Operation(summary = "Stop muting a member")
    @DeleteMapping("/members/{handle}/mute")
    public NetworkDtos.MemberPage unmute(@PathVariable @Size(max = 60) String handle) {
        return follows.mute(SecurityUtils.getCurrentUserId(), handle, false);
    }

    @Operation(summary = "Block a member: no follow either way, and the viewer's page hidden from them")
    @PutMapping("/members/{handle}/block")
    public NetworkDtos.MemberPage block(@PathVariable @Size(max = 60) String handle) {
        return follows.block(SecurityUtils.getCurrentUserId(), handle, true);
    }

    @Operation(summary = "Stop blocking a member")
    @DeleteMapping("/members/{handle}/block")
    public NetworkDtos.MemberPage unblock(@PathVariable @Size(max = 60) String handle) {
        return follows.block(SecurityUtils.getCurrentUserId(), handle, false);
    }

    @Operation(summary = "The members the viewer mutes and blocks")
    @GetMapping("/restrictions")
    public NetworkDtos.Restrictions restrictions() {
        return follows.restrictions(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "The viewer's notifications, grouped, the newest first")
    @GetMapping("/notifications")
    public ResponseEntity<List<NetworkDtos.NotificationGroup>> notifications(
            @RequestParam(required = false) @Min(0) @jakarta.validation.constraints.Max(10_000) Integer page,
                                                                             @RequestParam(required = false) @jakarta.validation.constraints.Min(1)
                                                                             @jakarta.validation.constraints.Max(OptionalPagination.MAX_SIZE) Integer size) {
        return OptionalPagination.slice(notices.list(SecurityUtils.getCurrentUserId()), page, size);
    }

    @Operation(summary = "Delete a group of the viewer's notifications", description = "Those of a kind about a post, or about none")
    @DeleteMapping("/notifications")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void dismissNotifications(@RequestParam NetworkNotificationType type, @RequestParam(required = false) Long postId) {
        notices.dismiss(SecurityUtils.getCurrentUserId(), type, postId);
    }

    @Operation(summary = "How many of the viewer's notifications are unread")
    @GetMapping("/notifications/unread")
    public Map<String, Long> unreadNotifications() {
        return Map.of("unread", notices.unread(SecurityUtils.getCurrentUserId()));
    }

    @Operation(summary = "Mark the viewer's notifications read")
    @PostMapping("/notifications/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void readNotifications() {
        notices.markRead(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "The kinds of notification the viewer turned off")
    @GetMapping("/notifications/settings")
    public NetworkDtos.NotificationSettings notificationSettings() {
        return notices.settings(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Turn kinds of notification off, and the others on")
    @PutMapping("/notifications/settings")
    public NetworkDtos.NotificationSettings saveNotificationSettings(@Valid @RequestBody NetworkDtos.NotificationSettings settings) {
        return notices.saveSettings(SecurityUtils.getCurrentUserId(), settings);
    }

    @Operation(summary = "Stop a member following the viewer")
    @DeleteMapping("/followers/{handle}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeFollower(@PathVariable @Size(max = 60) String handle) {
        follows.removeFollower(SecurityUtils.getCurrentUserId(), handle);
    }

    @Operation(summary = "Open to work: the card says available now, or goes back to the availability the won missions tell")
    @PutMapping("/membership/open-to-work")
    public NetworkDtos.Membership setOpenToWork(@RequestParam boolean on, @RequestParam(required = false) Long version) {
        return network.setOpenToWork(SecurityUtils.getCurrentUserId(), on, version);
    }

    @Operation(summary = "Suggest members by workspace contacts, or no longer",
        description = "On by default; off, the member is neither suggested to those who have their address in their contacts nor suggested theirs")
    @PutMapping("/membership/contact-suggestions")
    public NetworkDtos.Membership setContactSuggestions(@RequestParam boolean on, @RequestParam(required = false) Long version) {
        return network.setContactSuggestions(SecurityUtils.getCurrentUserId(), on, version);
    }

    @Operation(summary = "Suggest members who went through the same ESNs, or no longer", description = "Only between members who both turn it on")
    @PutMapping("/membership/esn-suggestions")
    public NetworkDtos.Membership setEsnSuggestions(@RequestParam boolean on, @RequestParam(required = false) Long version) {
        return network.setEsnSuggestions(SecurityUtils.getCurrentUserId(), on, version);
    }

    @Operation(summary = "Turn the member's card private, or public again",
        description = "Private: following asks the member, and only their followers read their posts. Public again approves every request")
    @PutMapping("/membership/private")
    public NetworkDtos.Membership setPrivate(@RequestParam("private") boolean privateCard,
                                             @RequestParam(required = false) Long version) {
        return followRequests.setPrivate(SecurityUtils.getCurrentUserId(), privateCard, version);
    }

    @Operation(summary = "The members asking to follow the member, the oldest first")
    @GetMapping("/follow-requests")
    public List<NetworkDtos.MemberCard> followRequests() {
        return followRequests.requests(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "The members the member asked to follow, waiting for their answer, the latest asked first")
    @GetMapping("/follow-requests/sent")
    public List<NetworkDtos.MemberCard> sentFollowRequests() {
        return followRequests.sent(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Approve a member's request to follow", description = "They follow, and are told")
    @PutMapping("/follow-requests/{handle}")
    public List<NetworkDtos.MemberCard> approveFollowRequest(@PathVariable @Size(max = 60) String handle,
                                                             @RequestParam(required = false) Long version) {
        return followRequests.answer(SecurityUtils.getCurrentUserId(), handle, true, version);
    }

    @Operation(summary = "Decline a member's request to follow", description = "They are not told")
    @DeleteMapping("/follow-requests/{handle}")
    public List<NetworkDtos.MemberCard> declineFollowRequest(@PathVariable @Size(max = 60) String handle,
                                                             @RequestParam(required = false) Long version) {
        return followRequests.answer(SecurityUtils.getCurrentUserId(), handle, false, version);
    }
}
