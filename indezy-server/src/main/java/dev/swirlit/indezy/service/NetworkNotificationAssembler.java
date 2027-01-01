package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkNotification;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Grouping, batched reference preloading and privacy filtering for {@link NetworkNotificationService#list(Long)}.
 */
final class NetworkNotificationAssembler {

    /** The start of the post a notification is about: enough to tell which, on one line, every notification the same height. */
    private static final int EXCERPT = 120;

    private NetworkNotificationAssembler() {
    }

    static List<NetworkDtos.NotificationGroup> list(NetworkNotificationService service, Long userId) {
        service.networkService().requireMember(userId);
        Set<Long> blocked = Set.copyOf(service.restrictionsRepo().blockedEitherWay(userId));
        Map<String, List<NetworkNotification>> groups = new LinkedHashMap<>();
        for (NetworkNotification notification : service.notificationsRepo().findByRecipientIdOrderByCreatedAtDescIdDesc(
                userId, PageRequest.of(0, NetworkNotificationService.READ_BACK))) {
            if (!blocked.contains(notification.getActorId())) {
                groups.computeIfAbsent(notification.getType() + ":" + notification.getPostId() + ":" +
                    notification.getCommunityId() + ":" + notification.getIdeaId() + ":" +
                    notification.getMeetupId() + ":" + notification.isRead(), key -> new ArrayList<>()).add(notification);
            }
        }
        // The actors' cards and the posts' excerpts read together, not one group at a time.
        Map<Long, NetworkDtos.MemberCard> cards = service.networkService().activeCards(groups.values().stream()
            .flatMap(List::stream).map(NetworkNotification::getActorId).toList());
        Map<Long, String> excerpts = loadExcerpts(service, userId, blocked, groups);
        Map<Long, NetworkDtos.IdeaRef> ideaRefs = loadIdeaRefs(service, groups);
        Map<Long, NetworkDtos.MeetupRef> meetupRefs = loadMeetupRefs(service, groups);
        Map<Long, NetworkDtos.CommunityRef> places = loadCommunities(service, groups);
        return groups.values().stream()
            .map(group -> toGroup(group, cards, excerpts, ideaRefs, meetupRefs, places))
            .filter(Objects::nonNull)
            .limit(NetworkNotificationService.GROUPS_SHOWN)
            .toList();
    }

    private static Map<Long, String> loadExcerpts(NetworkNotificationService service, Long userId, Set<Long> blocked,
                                                  Map<String, List<NetworkNotification>> groups) {
        Map<Long, String> excerpts = new LinkedHashMap<>();
        Set<Long> closed = closedCommunities(service, userId);
        List<NetworkPost> referencedPosts = service.postsRepo().findAllById(groups.values().stream()
            .map(List::getFirst).map(NetworkNotification::getPostId).filter(Objects::nonNull).distinct().toList());
        Set<Long> lockedAuthors = lockedAuthorsFor(service, userId, referencedPosts);
        referencedPosts.forEach(post -> {
            boolean hidden = blocked.contains(post.getAuthorId()) || lockedAuthors.contains(post.getAuthorId()) ||
                (post.getCommunityId() != null && closed.contains(post.getCommunityId()));
            if (!hidden) {
                excerpts.put(post.getId(), excerpt(post.getText()));
            }
        });
        return excerpts;
    }

    private static Map<Long, NetworkDtos.IdeaRef> loadIdeaRefs(NetworkNotificationService service,
                                                               Map<String, List<NetworkNotification>> groups) {
        List<Long> ideaIds = groups.values().stream().map(List::getFirst)
            .filter(n -> n.getType() == NetworkNotificationType.IDEA_STATUS && n.getIdeaId() != null)
            .map(NetworkNotification::getIdeaId).distinct().toList();
        Map<Long, NetworkDtos.IdeaRef> ideaRefs = new LinkedHashMap<>();
        if (!ideaIds.isEmpty()) {
            service.ideasRepo().findAllById(ideaIds).forEach(found ->
                ideaRefs.put(found.getId(), new NetworkDtos.IdeaRef(found.getId(), found.getTitle(), found.getStatus())));
        }
        return ideaRefs;
    }

    private static Map<Long, NetworkDtos.MeetupRef> loadMeetupRefs(NetworkNotificationService service,
                                                                   Map<String, List<NetworkNotification>> groups) {
        List<Long> meetupIds = groups.values().stream().map(List::getFirst)
            .map(NetworkNotification::getMeetupId).filter(Objects::nonNull).distinct().toList();
        Map<Long, NetworkDtos.MeetupRef> meetupRefs = new LinkedHashMap<>();
        if (!meetupIds.isEmpty()) {
            service.meetupsRepo().findAllById(meetupIds).forEach(found ->
                meetupRefs.put(found.getId(), new NetworkDtos.MeetupRef(found.getId(), found.getTitle(), found.getStartsAt())));
        }
        return meetupRefs;
    }

    private static Map<Long, NetworkDtos.CommunityRef> loadCommunities(NetworkNotificationService service,
                                                                       Map<String, List<NetworkNotification>> groups) {
        List<Long> communityIds = groups.values().stream().map(List::getFirst)
            .map(NetworkNotification::getCommunityId).filter(Objects::nonNull).distinct().toList();
        Map<Long, NetworkDtos.CommunityRef> places = new LinkedHashMap<>();
        if (!communityIds.isEmpty()) {
            service.communitiesRepo().findAllById(communityIds).forEach(found ->
                places.put(found.getId(), new NetworkDtos.CommunityRef(found.getSlug(), found.getName())));
        }
        return places;
    }

    private static NetworkDtos.NotificationGroup toGroup(List<NetworkNotification> group,
                                                         Map<Long, NetworkDtos.MemberCard> cards,
                                                         Map<Long, String> excerpts,
                                                         Map<Long, NetworkDtos.IdeaRef> ideaRefs,
                                                         Map<Long, NetworkDtos.MeetupRef> meetupRefs,
                                                         Map<Long, NetworkDtos.CommunityRef> places) {
        NetworkNotification latest = group.getFirst();
        if (latest.getType() == NetworkNotificationType.IDEA_STATUS) {
            NetworkDtos.IdeaRef idea = latest.getIdeaId() == null ? null : ideaRefs.get(latest.getIdeaId());
            return idea == null ? null : new NetworkDtos.NotificationGroup(latest.getType(), null, null, List.of(), group.size(),
                latest.getCreatedAt(), latest.isRead(), null, idea, null);
        }
        if (latest.getMeetupId() != null) {
            NetworkDtos.MeetupRef meetup = meetupRefs.get(latest.getMeetupId());
            return meetup == null ? null : new NetworkDtos.NotificationGroup(latest.getType(), null, null, List.of(), group.size(),
                latest.getCreatedAt(), latest.isRead(), null, null, meetup);
        }
        if (NetworkNotificationService.MODERATION_TYPES.contains(latest.getType())) {
            return new NetworkDtos.NotificationGroup(latest.getType(), null, null, List.of(), group.size(), latest.getCreatedAt(),
                latest.isRead());
        }
        List<NetworkDtos.MemberCard> actors = group.stream().map(NetworkNotification::getActorId).distinct()
            .map(cards::get).filter(Objects::nonNull).toList();
        String excerpt = latest.getPostId() == null ? null : excerpts.get(latest.getPostId());
        NetworkDtos.CommunityRef place = latest.getCommunityId() == null ? null : places.get(latest.getCommunityId());
        return actors.isEmpty() ? null : new NetworkDtos.NotificationGroup(latest.getType(), latest.getPostId(), excerpt,
            actors.stream().limit(NetworkNotificationService.ACTORS_SHOWN).toList(), actors.size(), latest.getCreatedAt(),
            latest.isRead(), place, null, null);
    }

    private static Set<Long> lockedAuthorsFor(NetworkNotificationService service, Long viewerId,
                                              List<NetworkPost> referencedPosts) {
        NetworkFollowRepository fRepo = service.followRepo();
        if (fRepo == null || referencedPosts.isEmpty()) {
            return Set.of();
        }
        List<Long> authorIds = referencedPosts.stream().map(NetworkPost::getAuthorId)
            .filter(id -> id != null && !id.equals(viewerId)).distinct().toList();
        if (authorIds.isEmpty()) {
            return Set.of();
        }
        List<Long> privateAuthors = service.membersRepo().findByUserIdInAndActiveTrue(authorIds).stream()
            .filter(member -> Boolean.TRUE.equals(member.getPrivateCard()))
            .map(NetworkMember::getUserId).toList();
        if (privateAuthors.isEmpty()) {
            return Set.of();
        }
        Set<Long> followed = fRepo.findByFollowerIdAndFollowedIdIn(viewerId, privateAuthors).stream()
            .map(NetworkFollow::getFollowedId).collect(Collectors.toSet());
        return privateAuthors.stream().filter(id -> !followed.contains(id)).collect(Collectors.toSet());
    }

    private static Set<Long> closedCommunities(NetworkNotificationService service, Long userId) {
        NetworkCommunityMemberRepository cmRepo = service.communityMembersRepo();
        AdminService adminService = service.adminService();
        if (cmRepo == null || (adminService != null && adminService.isAdmin(userId))) {
            return Set.of();
        }
        List<NetworkCommunity> priv = service.communitiesRepo().findByPrivateCommunityTrue();
        if (priv.isEmpty()) {
            return Set.of();
        }
        Set<Long> in = cmRepo.findByUserIdAndRemovedFalse(userId).stream()
            .filter(m -> !m.isPending()).map(NetworkCommunityMember::getCommunityId).collect(Collectors.toSet());
        return priv.stream().map(NetworkCommunity::getId).filter(id -> !in.contains(id)).collect(Collectors.toSet());
    }

    private static String excerpt(String text) {
        return text == null ? null : text.length() > EXCERPT ? text.substring(0, EXCERPT - 1) + "…" : text;
    }
}
