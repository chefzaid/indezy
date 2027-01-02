package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * {@code @handle} mention parsing and visibility-scoped mention notification dispatch
 * extracted from {@link NetworkNotificationService}.
 */
final class NetworkMentionNotificationHelper {

    static final int MAX_MENTIONS = 10;
    /** An @handle not inside a word or an address. */
    private static final Pattern MENTION = Pattern.compile("(?<![\\p{L}\\p{N}_@.])@([a-z][a-z0-9_]{2,29})");

    private NetworkMentionNotificationHelper() {
    }

    static Set<String> extractMentions(String text) {
        Set<String> handles = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return handles;
        }
        Matcher matcher = MENTION.matcher(text);
        while (matcher.find() && handles.size() < MAX_MENTIONS) {
            handles.add(matcher.group(1));
        }
        return handles;
    }

    static void mentions(NetworkNotificationService owner, String text, Long actorId, Long postId, Long communityId) {
        notifyMentions(owner, extractMentions(text), actorId, postId, communityId);
    }

    static void newMentions(NetworkNotificationService owner, String previousText, String nextText,
                            Long actorId, Long postId, Long communityId) {
        Set<String> added = new LinkedHashSet<>(extractMentions(nextText));
        added.removeAll(extractMentions(previousText));
        if (!added.isEmpty()) {
            notifyMentions(owner, added, actorId, postId, communityId);
        }
    }

    private static void notifyMentions(NetworkNotificationService owner, Set<String> handles,
                                       Long actorId, Long postId, Long communityId) {
        if (handles.isEmpty()) {
            return;
        }
        List<NetworkMember> mentioned = owner.membersRepo().findByHandleInAndActiveTrue(handles);
        if (mentioned.isEmpty()) {
            return;
        }
        boolean privateCommunity = communityId != null &&
            owner.communitiesRepo().findById(communityId).map(NetworkCommunity::isPrivate).orElse(false);
        boolean privateAuthor = owner.membersRepo().findByUserId(actorId)
            .map(member -> Boolean.TRUE.equals(member.getPrivateCard())).orElse(false);
        NetworkCommunityMemberRepository cmRepo = owner.communityMembersRepo();
        NetworkFollowRepository fRepo = owner.followRepo();
        AdminService adminService = owner.adminService();
        List<Long> recipientIds = mentioned.stream().map(NetworkMember::getUserId).distinct().toList();
        Set<Long> inCommunityIds = privateCommunity && cmRepo != null ?
            cmRepo.findByCommunityIdAndUserIdIn(communityId, recipientIds).stream()
                .filter(m -> !m.isRemoved() && !m.isPending())
                .map(NetworkCommunityMember::getUserId)
                .collect(Collectors.toSet()) :
            Set.of();
        Set<Long> followerIds = privateAuthor && fRepo != null ?
            fRepo.findByFollowerIdInAndFollowedId(recipientIds, actorId).stream()
                .map(NetworkFollow::getFollowerId)
                .collect(Collectors.toSet()) :
            Set.of();
        List<Long> toNotify = new java.util.ArrayList<>();
        for (NetworkMember member : mentioned) {
            Long recipientId = member.getUserId();
            if (privateCommunity && cmRepo != null && (adminService == null || !adminService.isAdmin(recipientId)) &&
                    !inCommunityIds.contains(recipientId)) {
                continue;
            }
            if (privateAuthor && fRepo != null && !recipientId.equals(actorId) && !followerIds.contains(recipientId)) {
                continue;
            }
            toNotify.add(recipientId);
        }
        if (!toNotify.isEmpty()) {
            owner.notifyMany(toNotify, actorId, NetworkNotificationType.MENTION, postId, null);
        }
    }
}
