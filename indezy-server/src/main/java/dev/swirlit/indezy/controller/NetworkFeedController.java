package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.OfferMatchDto;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.NetworkAnalyticsService;
import dev.swirlit.indezy.service.NetworkFeedService;
import dev.swirlit.indezy.service.NetworkForYouService;
import dev.swirlit.indezy.service.NetworkTagService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** The member network's feeds, tags, search, For You ranking controls and post/author analytics. */
@RestController
@RequestMapping("/network")
@RequiredArgsConstructor
@Validated
@Tag(name = "Network feeds", description = "Home feed, For you, missions feed, tags, search and analytics of the member network")
public class NetworkFeedController {

    private final NetworkTagService tags;
    private final NetworkForYouService forYou;
    private final AccessGuard accessGuard;
    private final NetworkFeedService feed;
    private final NetworkAnalyticsService analytics;

    @Operation(summary = "A tag's page: whether the viewer follows it, its posts (20 a page, the newest or, sort=liked, the most liked first) " +
        "and members whose cards show the skill")
    @GetMapping("/tags/{tag}")
    public NetworkDtos.TagPage tag(@PathVariable @Size(max = 100) String tag, @RequestParam(defaultValue = "0") @Min(0) int page,
                                   @RequestParam(defaultValue = "recent") @Size(max = 40) String sort) {
        return tags.page(SecurityUtils.getCurrentUserId(), tag, page, "liked".equals(sort));
    }

    @Operation(summary = "The tags the viewer follows")
    @GetMapping("/tags")
    public List<String> followedTags() {
        return tags.followed(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Follow a tag: posts naming it reach the home feed")
    @PutMapping("/tags/{tag}/follow")
    public List<String> followTag(@PathVariable @Size(max = 100) String tag) {
        return tags.follow(SecurityUtils.getCurrentUserId(), tag, true);
    }

    @Operation(summary = "Stop following a tag")
    @DeleteMapping("/tags/{tag}/follow")
    public List<String> unfollowTag(@PathVariable @Size(max = 100) String tag) {
        return tags.follow(SecurityUtils.getCurrentUserId(), tag, false);
    }

    @Operation(summary = "For you: the recent posts of every member the reader can read, ranked by what they share with the reader")
    @GetMapping("/feed/for-you")
    public NetworkDtos.Posts forYou(@RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page) {
        return forYou.forYou(SecurityUtils.getCurrentUserId(), page);
    }

    @Operation(summary = "The missions members pass on, from every member the viewer can read but themselves, the newest first, 20 a page")
    @GetMapping("/feed/missions")
    public NetworkDtos.Posts missions(@RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
                                      @Valid @ModelAttribute MissionQuery query) {
        return feed.missions(SecurityUtils.getCurrentUserId(), page, new NetworkFeedService.MissionFilters(
            query.skill(), query.city(), query.remote(), query.rate(), query.before(),
            Boolean.TRUE.equals(query.hideTaken()), Boolean.TRUE.equals(query.bestMatch()) ? workspaceOrNull() : null));
    }

    /** The Missions tab's filters as the query string gives them; the best match first when {@code bestMatch}. */
    public record MissionQuery(@Size(max = 100) String skill, @Size(max = 100) String city,
                               @Min(0) @Max(7) Integer remote, @Min(0) @Max(10000) Integer rate,
                               @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate before,
                               Boolean hideTaken, Boolean bestMatch) {
    }

    @Operation(summary = "How the missions of these ids fit the viewer's profile, scored as the feed's offers",
        description = "By post id; empty when the profile names no skills; at most 100 ids")
    @GetMapping("/feed/missions/matches")
    public Map<Long, OfferMatchDto> missionMatches(@RequestParam @Size(max = 100) List<@NotNull Long> ids) {
        Long workspace = workspaceOrNull();
        return workspace == null ? Map.of() : feed.missionMatches(SecurityUtils.getCurrentUserId(), workspace, ids);
    }

    /** The viewer's workspace, null for a member without one. */
    private Long workspaceOrNull() {
        try {
            return accessGuard.requireWorkspace(null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Operation(summary = "The home feed: the viewer's posts, those of the members and tags they follow, the newest first, 20 a page")
    @GetMapping("/feed")
    public NetworkDtos.Posts feed(@RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page) {
        return feed.feed(SecurityUtils.getCurrentUserId(), page);
    }

    @Operation(summary = "How many posts by others reached the home feed after the given time")
    @GetMapping("/feed/newer")
    public NetworkDtos.Newer newer(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime since) {
        return feed.newer(SecurityUtils.getCurrentUserId(), since);
    }

    @Operation(summary = "The tags most named in the last seven days by the posts the reader can read, 8 at most")
    @GetMapping("/tags/trending")
    public List<NetworkDtos.TrendingTag> trending() {
        return feed.trending(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "The tags in use starting with what was typed, the most used first, 5 at most")
    @GetMapping("/tags/suggest")
    public List<String> suggestTags(@RequestParam(defaultValue = "") @Size(max = 60) String q) {
        return feed.suggestTags(SecurityUtils.getCurrentUserId(), q);
    }

    @Operation(summary = "The posts a page showed the reader, for their authors' analytics", description = "50 at most; one's own count nothing")
    @PostMapping("/posts/impressions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void impressions(@Valid @RequestBody NetworkDtos.Impressions request) {
        analytics.shown(SecurityUtils.getCurrentUserId(), request.ids());
    }

    @Operation(summary = "Not interested in a post: hidden from For you, counting against its author and tags")
    @PutMapping("/posts/{id}/not-interested")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void notInterested(@PathVariable Long id) {
        forYou.dismiss(SecurityUtils.getCurrentUserId(), id, true);
    }

    @Operation(summary = "Interested again in a post dismissed from For you")
    @DeleteMapping("/posts/{id}/not-interested")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void interestedAgain(@PathVariable Long id) {
        forYou.dismiss(SecurityUtils.getCurrentUserId(), id, false);
    }

    @Operation(summary = "Clear all For you dismissals for the current member")
    @DeleteMapping("/feed/for-you/dismissals")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetForYouDismissals() {
        forYou.resetDismissals(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "A post's analytics, for its author", description = "How many times it was shown, to how many members, and saved")
    @GetMapping("/posts/{id}/stats")
    public NetworkDtos.PostStats stats(@PathVariable Long id) {
        return analytics.stats(SecurityUtils.getCurrentUserId(), id);
    }

    @Operation(summary = "The member's activity", description = "This week's posts and members reached, the last 30 days' followers gained " +
        "and missions passed on and taken")
    @GetMapping("/activity")
    public NetworkDtos.AuthorActivity activity() {
        return analytics.activity(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "The network's search for posts", description = "The posts the reader can read holding what was typed, case aside, " +
        "the newest first, 20 a page; nothing under two characters")
    @GetMapping("/search/posts")
    public NetworkDtos.Posts searchPosts(@RequestParam(defaultValue = "") @Size(max = 100) String q,
                                         @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
                                         @RequestParam(required = false) @Size(max = 20) List<@NotNull NetworkPostKind> kind,
                                         @RequestParam(required = false) @Min(1) @Max(3650) Integer days,
                                         @RequestParam(defaultValue = "false") boolean followed) {
        return feed.search(SecurityUtils.getCurrentUserId(), q, page, new NetworkFeedService.PostFilters(kind, days, followed));
    }
}
