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
        NetworkMember author = owner.networkService().requireMember(userId);
        if (communityId != null) {
            owner.communitiesRepo().findById(communityId)
                .orElseThrow(() -> new ResourceNotFoundException(NetworkCommunityService.NOT_FOUND));
            owner.communityMembersRepo().findByCommunityIdAndUserId(communityId, userId)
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
            owner.pollsHelper().open(post, cmd.poll());
        }
        post.setTags(NetworkPostService.tags(post.getText()));
        owner.postsRepo().save(post);
        owner.filesService().attachToPost(userId, cmd.attached(), post.getId());
        owner.previewsService().refresh(post);
        owner.noticesService().mentions(post.getText(), userId, post.getId(), communityId);
        if (cmd.kind() == NetworkPostKind.MISSION) {
            owner.missionAlertsService().published(post);
        }
        log.info("Member {} posted {}", userId, post.getId());
        return NetworkPostPageAssembler.toDto(post, owner.networkService().card(author), userId, List.of(),
            new NetworkPostPageAssembler.Seen(0, false, null, 0,
                owner.pollsHelper().views(List.of(post), userId).get(post.getId()),
                owner.missionTakesHelper().views(List.of(post), userId).get(post.getId()),
                owner.filesService().forPosts(List.of(post.getId())).getOrDefault(post.getId(), List.of()),
                owner.assemblerHelper().communityRef(post.getCommunityId())));
    }

    static void pin(NetworkPostService owner, Long userId, Long postId, boolean pinned, Long version) {
        NetworkMember member = owner.networkService().requireMember(userId);
        owner.limitsService().notSuspended(userId);
        OptimisticLocks.check(NetworkMember.class, member.getId(), version, member.getVersion());
        NetworkPost post = owner.postsRepo().findByIdAndAuthorId(postId, userId)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkPostService.NOT_FOUND));
        if (pinned) {
            member.setPinnedPostId(post.getId());
        } else if (post.getId().equals(member.getPinnedPostId())) {
            member.setPinnedPostId(null);
        }
        owner.membersRepo().saveAndFlush(member);
    }

    static NetworkDtos.Post repostsOff(NetworkPostService owner, Long userId, Long postId, boolean off, Long version) {
        owner.networkService().requireMember(userId);
        owner.limitsService().notSuspended(userId);
        NetworkPost post = owner.postsRepo().findByIdAndAuthorId(postId, userId)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkPostService.NOT_FOUND));
        OptimisticLocks.check(NetworkPost.class, postId, version, post.getVersion());
        post.setRepostsOff(off);
        owner.postsRepo().saveAndFlush(post);
        return owner.reread(post, userId);
    }

    static void remove(NetworkPostService owner, NetworkPost post) {
        owner.likesRepo().deleteByPostId(post.getId());
        owner.commentLikesRepo().deleteByPostId(post.getId());
        owner.pollVotesRepo().deleteByPostId(post.getId());
        owner.takeRepo().deleteByPostId(post.getId());
        owner.commentsRepo().deleteByPostId(post.getId());
        owner.versionsRepo().deleteByPostId(post.getId());
        owner.bookmarksRepo().deleteByPostId(post.getId());
        owner.notificationRepo().deleteByPostId(post.getId());
        owner.impressionsRepo().deleteByPostId(post.getId());
        owner.dismissalsRepo().deleteByPostId(post.getId());
        owner.filesService().deleteForPost(post.getId());
        // Intentionally keep network_held comments under deleted posts so moderators can still inspect and reject spam
        // (NetworkModerationService.release refuses publishing them with 409 Conflict).
        owner.membersRepo().findByUserId(post.getAuthorId())
            .filter(author -> post.getId().equals(author.getPinnedPostId()))
            .ifPresent(author -> {
                author.setPinnedPostId(null);
                owner.membersRepo().saveAndFlush(author);
            });
        if (post.getCommunityId() != null) {
            owner.communitiesRepo().findById(post.getCommunityId())
                .filter(c -> post.getId().equals(c.getPinnedPostId()))
                .ifPresent(c -> {
                    c.setPinnedPostId(null);
                    owner.communitiesRepo().saveAndFlush(c);
                });
        }
        owner.postsRepo().delete(post);
    }
}
