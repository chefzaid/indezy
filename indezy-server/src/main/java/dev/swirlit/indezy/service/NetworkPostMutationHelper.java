package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkFileDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkPostDetails;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/** Write-side mutation helpers extracted from {@link NetworkPostService} (publish, pin, reposts-off, delete cascade). */
@Slf4j
final class NetworkPostMutationHelper {

    private NetworkPostMutationHelper() {
    }

    /** Bundled inputs for publishing a post (keeps parameter lists compact). */
    record PublishCmd(Long userId, String text, NetworkPostKind kind, NetworkPostDetails details,
                      NetworkDtos.NewPoll poll, List<NetworkFileDtos.Ref> attached, Long communityId) {
    }

    static NetworkDtos.Post publish(NetworkPostService owner, PublishCmd cmd) {
        Long userId = cmd.userId();
        Long communityId = cmd.communityId();
        NetworkMember author = owner.network.requireMember(userId);
        if (communityId != null) {
            owner.communities.findById(communityId)
                .orElseThrow(() -> new ResourceNotFoundException(NetworkCommunityService.NOT_FOUND));
            owner.communityMembers.findByCommunityIdAndUserId(communityId, userId)
                .filter(membership -> !membership.isRemoved() && !membership.isPending())
                .orElseThrow(() -> new InvalidStateException("Only its members post in a community"));
        }
        NetworkPost post = new NetworkPost();
        post.setAuthorId(userId);
        post.setCommunityId(communityId);
        post.setText(cmd.text());
        post.setKind(cmd.kind());
        post.setDetails(cmd.details());
        if (cmd.poll() != null) {
            owner.polls.open(post, cmd.poll());
        }
        post.setTags(NetworkPostService.tags(post.getText()));
        owner.posts.save(post);
        owner.files.attachToPost(userId, cmd.attached(), post.getId());
        owner.previews.refresh(post);
        owner.notices.mentions(post.getText(), userId, post.getId(), communityId);
        if (cmd.kind() == NetworkPostKind.MISSION) {
            owner.missionAlerts.published(post);
        }
        log.info("Member {} posted {}", userId, post.getId());
        return NetworkPostPageAssembler.toDto(post, owner.network.card(author), userId, List.of(),
            new NetworkPostPageAssembler.Seen(0, false, null, 0,
                owner.polls.views(List.of(post), userId).get(post.getId()),
                owner.missionTakes.views(List.of(post), userId).get(post.getId()),
                owner.files.forPosts(List.of(post.getId())).getOrDefault(post.getId(), List.of()),
                owner.assembler.communityRef(post.getCommunityId())));
    }

    static void pin(NetworkPostService owner, Long userId, Long postId, boolean pinned, Long version) {
        NetworkMember member = owner.network.requireMember(userId);
        owner.limits.notSuspended(userId);
        OptimisticLocks.check(NetworkMember.class, member.getId(), version, member.getVersion());
        NetworkPost post = owner.posts.findByIdAndAuthorId(postId, userId)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkPostService.NOT_FOUND));
        if (pinned) {
            member.setPinnedPostId(post.getId());
        } else if (post.getId().equals(member.getPinnedPostId())) {
            member.setPinnedPostId(null);
        }
        owner.members.saveAndFlush(member);
    }

    static NetworkDtos.Post repostsOff(NetworkPostService owner, Long userId, Long postId, boolean off, Long version) {
        owner.network.requireMember(userId);
        owner.limits.notSuspended(userId);
        NetworkPost post = owner.posts.findByIdAndAuthorId(postId, userId)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkPostService.NOT_FOUND));
        OptimisticLocks.check(NetworkPost.class, postId, version, post.getVersion());
        post.setRepostsOff(off);
        owner.posts.saveAndFlush(post);
        return owner.reread(post, userId);
    }

    static void remove(NetworkPostService owner, NetworkPost post) {
        owner.likes.deleteByPostId(post.getId());
        owner.commentLikes.deleteByPostId(post.getId());
        owner.pollVotes.deleteByPostId(post.getId());
        owner.takeRepository.deleteByPostId(post.getId());
        owner.comments.deleteByPostId(post.getId());
        owner.versions.deleteByPostId(post.getId());
        owner.bookmarks.deleteByPostId(post.getId());
        owner.notificationRepository.deleteByPostId(post.getId());
        owner.impressions.deleteByPostId(post.getId());
        owner.dismissals.deleteByPostId(post.getId());
        owner.files.deleteForPost(post.getId());
        // Intentionally keep network_held comments under deleted posts so moderators can still inspect and reject spam
        // (NetworkModerationService.release refuses publishing them with 409 Conflict).
        owner.members.findByUserId(post.getAuthorId())
            .filter(author -> post.getId().equals(author.getPinnedPostId()))
            .ifPresent(author -> {
                author.setPinnedPostId(null);
                owner.members.saveAndFlush(author);
            });
        if (post.getCommunityId() != null) {
            owner.communities.findById(post.getCommunityId())
                .filter(c -> post.getId().equals(c.getPinnedPostId()))
                .ifPresent(c -> {
                    c.setPinnedPostId(null);
                    owner.communities.saveAndFlush(c);
                });
        }
        owner.posts.delete(post);
    }
}
