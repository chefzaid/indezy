package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.NetworkCommunityDtos;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.service.NetworkCommunityService;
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

/** The member network's communities: created by members, joined at will, moderated by their creator and co-moderators. */
@RestController
@RequestMapping("/network/communities")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Network", description = "The member network of freelancers, joined by choice")
public class NetworkCommunityController {

    private final NetworkCommunityService communities;

    @Operation(summary = "The communities, those the reader is in first, then the largest", description = "q narrows them by name")
    @GetMapping
    public List<NetworkCommunityDtos.Community> list(@RequestParam(defaultValue = "") @Size(max = 100) String q) {
        return communities.list(SecurityUtils.getCurrentUserId(), q);
    }

    @Operation(summary = "Create a community", description = "Its creator moderates it; 10 at most a member")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public NetworkCommunityDtos.Community create(@Valid @RequestBody NetworkCommunityDtos.NewCommunity request) {
        return communities.create(SecurityUtils.getCurrentUserId(), request);
    }

    @Operation(summary = "A community's page: the community, its moderators, whether the reader created it")
    @GetMapping("/{slug}")
    public NetworkCommunityDtos.Page page(@PathVariable @Size(max = 80) String slug) {
        return communities.page(SecurityUtils.getCurrentUserId(), slug);
    }

    @Operation(summary = "Change a community's name and description: its moderators")
    @PutMapping("/{slug}")
    public NetworkCommunityDtos.Page update(@PathVariable @Size(max = 80) String slug, @Valid @RequestBody NetworkCommunityDtos.NewCommunity request) {
        return communities.update(SecurityUtils.getCurrentUserId(), slug, request);
    }

    @Operation(summary = "Delete a community: its creator or the administrators", description = "Its posts stay as plain posts")
    @DeleteMapping("/{slug}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable @Size(max = 80) String slug, @RequestParam(required = false) Long version) {
        if (version != null) {
            communities.delete(SecurityUtils.getCurrentUserId(), slug, version);
        } else {
            communities.delete(SecurityUtils.getCurrentUserId(), slug);
        }
    }

    @Operation(summary = "Join a community, or ask to join a private one", description = "409 for a member its moderators removed")
    @PutMapping("/{slug}/membership")
    public NetworkCommunityDtos.Page join(@PathVariable @Size(max = 80) String slug) {
        return communities.join(SecurityUtils.getCurrentUserId(), slug);
    }

    @Operation(summary = "Leave a community")
    @DeleteMapping("/{slug}/membership")
    public NetworkCommunityDtos.Page leave(@PathVariable @Size(max = 80) String slug) {
        return communities.leave(SecurityUtils.getCurrentUserId(), slug);
    }

    @Operation(summary = "A community's posts, the newest first, 20 a page; q searches within the community")
    @GetMapping("/{slug}/posts")
    public NetworkDtos.Posts posts(@PathVariable @Size(max = 80) String slug, @RequestParam(defaultValue = "0") @Min(0) int page,
                                   @RequestParam(defaultValue = "") @Size(max = 100) String q) {
        return communities.posts(SecurityUtils.getCurrentUserId(), slug, page, q);
    }

    @Operation(summary = "Post in a community, for its members (supports files, polls, post kinds, @mentions)",
        description = "202 without a post when the spam score holds it")
    @PostMapping("/{slug}/posts")
    public ResponseEntity<NetworkDtos.Post> post(@PathVariable @Size(max = 80) String slug, @Valid @RequestBody NetworkDtos.NewPost request) {
        return communities.post(SecurityUtils.getCurrentUserId(), slug, request).map(post -> ResponseEntity.status(HttpStatus.CREATED).body(post))
            .orElseGet(() -> ResponseEntity.accepted().build());
    }

    @Operation(summary = "Pin a post to the top of a community: its moderators or the administrators")
    @PutMapping("/{slug}/pin/{postId}")
    public NetworkCommunityDtos.Page pinPost(@PathVariable @Size(max = 80) String slug, @PathVariable Long postId,
                                             @RequestParam(required = false) Long version) {
        return communities.pinPost(SecurityUtils.getCurrentUserId(), slug, postId, version);
    }

    @Operation(summary = "Unpin the pinned post of a community: its moderators or the administrators")
    @DeleteMapping("/{slug}/pin")
    public NetworkCommunityDtos.Page unpinPost(@PathVariable @Size(max = 80) String slug, @RequestParam(required = false) Long version) {
        return communities.pinPost(SecurityUtils.getCurrentUserId(), slug, null, version);
    }

    @Operation(summary = "Members banned/removed from a community: its moderators or the administrators")
    @GetMapping("/{slug}/banned")
    public List<NetworkDtos.MemberCard> banned(@PathVariable @Size(max = 80) String slug) {
        return communities.banned(SecurityUtils.getCurrentUserId(), slug);
    }

    @Operation(summary = "Unban a removed member from a community: its moderators or the administrators")
    @DeleteMapping("/{slug}/banned/{handle}")
    public List<NetworkDtos.MemberCard> unban(@PathVariable @Size(max = 80) String slug, @PathVariable @Size(max = 60) String handle) {
        return communities.unban(SecurityUtils.getCurrentUserId(), slug, handle);
    }

    @Operation(summary = "Remove a post from a community, deleting it: its moderators or the administrators")
    @DeleteMapping("/{slug}/posts/{postId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePost(@PathVariable @Size(max = 80) String slug, @PathVariable Long postId) {
        communities.removePost(SecurityUtils.getCurrentUserId(), slug, postId);
    }

    @Operation(summary = "The members asking to join a private community: its moderators")
    @GetMapping("/{slug}/requests")
    public List<NetworkDtos.MemberCard> requests(@PathVariable @Size(max = 80) String slug) {
        return communities.requests(SecurityUtils.getCurrentUserId(), slug);
    }

    @Operation(summary = "Let a member into a private community, who is told: its moderators")
    @PutMapping("/{slug}/requests/{handle}")
    public List<NetworkDtos.MemberCard> accept(@PathVariable @Size(max = 80) String slug, @PathVariable @Size(max = 60) String handle,
                                               @RequestParam(required = false) Long version) {
        return communities.answer(SecurityUtils.getCurrentUserId(), slug, handle, true, version);
    }

    @Operation(summary = "Decline a request to join a private community, untold: its moderators")
    @DeleteMapping("/{slug}/requests/{handle}")
    public List<NetworkDtos.MemberCard> decline(@PathVariable @Size(max = 80) String slug, @PathVariable @Size(max = 60) String handle,
                                                @RequestParam(required = false) Long version) {
        return communities.answer(SecurityUtils.getCurrentUserId(), slug, handle, false, version);
    }

    @Operation(summary = "A community's members, its moderators first")
    @GetMapping("/{slug}/members")
    public ResponseEntity<List<NetworkCommunityDtos.CommunityMember>> members(@PathVariable @Size(max = 80) String slug,
                                                                              @RequestParam(required = false) @jakarta.validation.constraints.Min(0) Integer page,
                                                                              @RequestParam(required = false) @jakarta.validation.constraints.Min(1)
                                                                              @jakarta.validation.constraints.Max(OptionalPagination.MAX_SIZE) Integer size) {
        return OptionalPagination.slice(communities.members(SecurityUtils.getCurrentUserId(), slug), page, size);
    }

    @Operation(summary = "Remove a member from a community, who cannot join again", description = "A moderator only by the creator")
    @DeleteMapping("/{slug}/members/{handle}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@PathVariable @Size(max = 80) String slug, @PathVariable @Size(max = 60) String handle,
                             @RequestParam(required = false) Long version) {
        communities.removeMember(SecurityUtils.getCurrentUserId(), slug, handle, version);
    }

    @Operation(summary = "Name a member a co-moderator: the creator or the administrators")
    @PutMapping("/{slug}/moderators/{handle}")
    public List<NetworkCommunityDtos.CommunityMember> addModerator(@PathVariable @Size(max = 80) String slug, @PathVariable @Size(max = 60) String handle,
                                                                   @RequestParam(required = false) Long version) {
        return communities.setModerator(SecurityUtils.getCurrentUserId(), slug, handle, true, version);
    }

    @Operation(summary = "A co-moderator no longer moderates: the creator or the administrators")
    @DeleteMapping("/{slug}/moderators/{handle}")
    public List<NetworkCommunityDtos.CommunityMember> removeModerator(@PathVariable @Size(max = 80) String slug, @PathVariable @Size(max = 60) String handle,
                                                                      @RequestParam(required = false) Long version) {
        return communities.setModerator(SecurityUtils.getCurrentUserId(), slug, handle, false, version);
    }
}
