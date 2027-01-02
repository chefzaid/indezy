package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkCommunityDtos;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Package-private moderation, banning, join-request and deletion helper extracted from {@link NetworkCommunityService}. */
@Slf4j
final class NetworkCommunityModerationHelper {

    private NetworkCommunityModerationHelper() {
    }

    static NetworkCommunityDtos.Page pinPost(NetworkCommunityService service, Long userId, String slug, Long postId, Long version) {
        NetworkCommunity community = service.moderated(userId, slug);
        service.requireNotSuspended(userId);
        OptimisticLocks.check(NetworkCommunity.class, community.getId(), version, community.getVersion());
        if (postId != null) {
            service.posts.findById(postId).filter(found -> community.getId().equals(found.getCommunityId()))
                .orElseThrow(() -> new ResourceNotFoundException(NetworkPostService.NOT_FOUND));
        }
        community.setPinnedPostId(postId);
        service.communities.saveAndFlush(community);
        return service.page(userId, slug);
    }

    static List<NetworkDtos.MemberCard> banned(NetworkCommunityService service, Long userId, String slug) {
        NetworkCommunity community = service.moderated(userId, slug);
        List<NetworkCommunityMember> removed = service.memberships.findByCommunityIdAndRemovedTrueOrderByUpdatedAtDesc(community.getId());
        Map<Long, NetworkDtos.MemberCard> cards = service.network.activeCards(removed.stream().map(NetworkCommunityMember::getUserId).toList());
        return removed.stream().map(m -> cards.get(m.getUserId())).filter(Objects::nonNull).toList();
    }

    static List<NetworkDtos.MemberCard> unban(NetworkCommunityService service, Long userId, String slug, String handle) {
        NetworkCommunity community = service.moderated(userId, slug);
        service.requireNotSuspended(userId);
        NetworkMember member = service.members.findByHandle(Optional.ofNullable(handle).orElse("").strip().toLowerCase(Locale.ROOT))
            .orElseThrow(() -> new ResourceNotFoundException("No such member"));
        service.memberships.findByCommunityIdAndUserId(community.getId(), member.getUserId())
            .filter(NetworkCommunityMember::isRemoved)
            .ifPresent(service.memberships::delete);
        service.memberships.flush();
        return banned(service, userId, slug);
    }

    static void removePost(NetworkCommunityService service, Long userId, String slug, Long postId) {
        NetworkCommunity community = service.moderated(userId, slug);
        service.requireNotSuspended(userId);
        NetworkPost post = service.posts.findById(postId).filter(found -> community.getId().equals(found.getCommunityId()))
            .orElseThrow(() -> new ResourceNotFoundException(NetworkPostService.NOT_FOUND));
        service.postService.remove(post);
        log.info("Member {} removed post {} from community {}", userId, postId, community.getId());
    }

    static void removeMember(NetworkCommunityService service, Long userId, String slug, String handle, Long version) {
        NetworkCommunity community = service.moderated(userId, slug);
        service.requireNotSuspended(userId);
        NetworkCommunityMember target = service.target(community, handle);
        OptimisticLocks.check(NetworkCommunityMember.class, target.getId(), version, target.getVersion());
        boolean creatorOrAdmin = Objects.equals(community.getCreatorId(), userId) || service.admin.isAdmin(userId);
        if (Objects.equals(target.getUserId(), community.getCreatorId()) || target.isModerator() && !creatorOrAdmin) {
            throw new AccessDeniedException("This member cannot be removed by this moderator");
        }
        target.setRemoved(true);
        target.setModerator(false);
        service.memberships.saveAndFlush(target);
    }

    static List<NetworkCommunityDtos.CommunityMember> setModerator(NetworkCommunityService service, Long userId, String slug,
                                                                   String handle, boolean moderator, Long version) {
        NetworkCommunity community = service.community(slug);
        if (!Objects.equals(community.getCreatorId(), userId) && !service.admin.isAdmin(userId)) {
            throw new AccessDeniedException("Only its creator names a community's moderators");
        }
        service.requireNotSuspended(userId);
        NetworkCommunityMember target = service.target(community, handle);
        OptimisticLocks.check(NetworkCommunityMember.class, target.getId(), version, target.getVersion());
        if (Objects.equals(target.getUserId(), community.getCreatorId())) {
            throw new InvalidStateException("The creator moderates the community");
        }
        target.setModerator(moderator);
        service.memberships.saveAndFlush(target);
        if (moderator) {
            service.notices.notify(target.getUserId(), userId, NetworkNotificationType.COMMUNITY_MODERATOR, null, community.getId());
        }
        return service.members(userId, slug);
    }

    static void delete(NetworkCommunityService service, Long userId, String slug, Long version) {
        NetworkCommunity community = service.community(slug);
        if (!Objects.equals(community.getCreatorId(), userId) && !service.admin.isAdmin(userId)) {
            throw new AccessDeniedException("Only its creator deletes a community");
        }
        service.requireNotSuspended(userId);
        OptimisticLocks.check(community, version);
        service.posts.clearCommunity(community.getId());
        if (service.held != null) {
            service.held.clearCommunity(community.getId());
        }
        if (service.notificationRepository != null) {
            service.notificationRepository.deleteByCommunityId(community.getId());
        }
        service.memberships.deleteByCommunityId(community.getId());
        service.communities.delete(community);
        log.info("Member {} deleted community {}", userId, community.getId());
    }

    static List<NetworkDtos.MemberCard> requests(NetworkCommunityService service, Long userId, String slug) {
        NetworkCommunity community = service.moderated(userId, slug);
        List<NetworkCommunityMember> waiting = service.pending(community.getId());
        Map<Long, NetworkDtos.MemberCard> cards = service.network.activeCards(waiting.stream().map(NetworkCommunityMember::getUserId).toList());
        return waiting.stream().map(request -> cards.get(request.getUserId())).filter(Objects::nonNull).toList();
    }

    static List<NetworkDtos.MemberCard> answer(NetworkCommunityService service, Long userId, String slug, String handle,
                                               boolean accepted, Long version) {
        NetworkCommunity community = service.moderated(userId, slug);
        service.requireNotSuspended(userId);
        NetworkMember member = service.members.findByHandle(Optional.ofNullable(handle).orElse(""))
            .orElseThrow(() -> new ResourceNotFoundException(NetworkService.NOT_FOUND));
        NetworkCommunityMember waiting = service.memberships.findByCommunityIdAndUserId(community.getId(), member.getUserId())
            .filter(NetworkCommunityMember::isPending).orElseThrow(() -> new ResourceNotFoundException(NetworkService.NOT_FOUND));
        OptimisticLocks.check(NetworkCommunityMember.class, waiting.getId(), version, waiting.getVersion());
        if (accepted) {
            waiting.setPending(false);
            service.memberships.saveAndFlush(waiting);
            service.notices.notify(waiting.getUserId(), userId, NetworkNotificationType.COMMUNITY_ACCEPTED, null, community.getId());
        } else {
            service.memberships.delete(waiting);
            service.memberships.flush();
        }
        return requests(service, userId, slug);
    }
}
