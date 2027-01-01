package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkBookmark;
import dev.swirlit.indezy.model.NetworkCommentLike;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkLike;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkTagFollow;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Query, visibility, data-export and repost helpers extracted from {@link NetworkPostService}.
 */
final class NetworkPostQueryHelper {

    private NetworkPostQueryHelper() {
    }

    static NetworkDtos.Posts memberPosts(NetworkPostService service, Long viewerId, String handle, int page) {
        NetworkMember member = service.followsService().visible(service.networkService().requireMember(viewerId), handle);
        if (service.followsService().locked(viewerId).contains(member.getUserId())) {
            return new NetworkDtos.Posts(List.of(), Math.max(0, page), false);
        }
        Set<Long> closed = closedCommunities(service, viewerId);
        PageRequest asked = PageRequest.of(Math.max(0, page), NetworkPostService.PAGE_SIZE);
        if (closed.isEmpty()) {
            return service.page(service.postsRepo().findByAuthorIdInOrderByCreatedAtDescIdDesc(
                List.of(member.getUserId()), asked), viewerId);
        }
        return service.page(service.postsRepo().byAuthorExcludingCommunities(member.getUserId(), closed, asked), viewerId);
    }

    static List<NetworkDtos.Post> export(NetworkPostService service, Long userId) {
        return service.postsRepo().findByAuthorIdInOrderByCreatedAtDescIdDesc(List.of(userId), Pageable.unpaged()).stream()
            .map(post -> NetworkPostPageAssembler.toDto(post, null, userId, List.of(), NetworkPostPageAssembler.Seen.NOTHING))
            .toList();
    }

    static NetworkDtos.Activity activity(NetworkPostService service, Long userId) {
        return new NetworkDtos.Activity(
            service.commentsRepo().findByAuthorIdOrderByCreatedAtAsc(userId).stream()
                .map(comment -> new NetworkDtos.ExportedComment(
                    comment.getPostId(), comment.getParentId(), comment.getText(), comment.getCreatedAt()))
                .toList(),
            service.likesRepo().findByUserIdOrderByCreatedAtAsc(userId).stream().map(NetworkLike::getPostId).toList(),
            service.commentLikesRepo().findByUserIdOrderByCreatedAtAsc(userId).stream()
                .map(NetworkCommentLike::getCommentId).toList(),
            service.bookmarksRepo().findByUserIdOrderByCreatedAtDescIdDesc(userId).stream()
                .map(NetworkBookmark::getPostId).toList(),
            service.followRepo().following(userId).stream().map(NetworkMember::getHandle).toList(),
            service.tagFollowsRepo().findByUserIdOrderByTagAsc(userId).stream().map(NetworkTagFollow::getTag).toList());
    }

    static Optional<NetworkDtos.MemberCard> authorCard(NetworkPostService service, Long authorId) {
        return service.membersRepo().findByUserId(authorId)
            .filter(NetworkMember::isActive)
            .flatMap(service.networkService()::liveCard);
    }

    static Map<Long, Optional<NetworkDtos.MemberCard>> authorCards(NetworkPostService service, Collection<Long> authorIds) {
        List<Long> distinct = authorIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, NetworkDtos.MemberCard> live = distinct.isEmpty() ? Map.of() :
            service.networkService().liveCards(service.membersRepo().findByUserIdInAndActiveTrue(distinct));
        Map<Long, Optional<NetworkDtos.MemberCard>> cards = new HashMap<>();
        distinct.forEach(authorId -> cards.put(authorId, Optional.ofNullable(live.get(authorId))));
        return cards;
    }

    static NetworkDtos.Post repost(NetworkPostService service, Long userId, Long postId, NetworkDtos.NewRepost request) {
        NetworkPost read = readable(service, userId, postId);
        NetworkPost original = read.getRepostOfId() == null ? read : readable(service, userId, read.getRepostOfId());
        if (original.isRepostsOff()) {
            throw new InvalidStateException("Its author turned reposts off for this post");
        }
        service.limitsService().post(userId);
        NetworkPost repost = new NetworkPost();
        repost.setAuthorId(userId);
        repost.setRepostOfId(original.getId());
        repost.setText(request.text() == null ? "" : request.text().strip());
        repost.setTags(NetworkPostService.tags(repost.getText()));
        service.postsRepo().save(repost);
        service.noticesService().notify(original.getAuthorId(), userId, NetworkNotificationType.REPOST, original.getId());
        service.noticesService().mentions(repost.getText(), userId, repost.getId());
        return service.reread(repost, userId);
    }

    static Set<Long> closedCommunities(NetworkPostService service, Long readerId) {
        List<NetworkCommunity> closed = service.communitiesRepo().findByPrivateCommunityTrue();
        if (closed.isEmpty() || service.adminService().isAdmin(readerId)) {
            return Set.of();
        }
        Set<Long> in = service.communityMembersRepo().findByUserIdAndRemovedFalse(readerId).stream()
            .filter(membership -> !membership.isPending())
            .map(NetworkCommunityMember::getCommunityId)
            .collect(Collectors.toSet());
        return closed.stream().map(NetworkCommunity::getId).filter(id -> !in.contains(id)).collect(Collectors.toSet());
    }

    static NetworkPost readable(NetworkPostService service, Long userId, Long postId) {
        service.networkService().requireMember(userId);
        NetworkPost post = service.postsRepo().findById(postId)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkPostService.NOT_FOUND));
        if (authorCard(service, post.getAuthorId()).isEmpty() ||
                service.restrictionsRepo().blockedEitherWay(userId).contains(post.getAuthorId()) ||
                service.followsService().locked(userId).contains(post.getAuthorId()) ||
                post.getCommunityId() != null && closedCommunities(service, userId).contains(post.getCommunityId())) {
            throw new ResourceNotFoundException(NetworkPostService.NOT_FOUND);
        }
        return post;
    }
}
