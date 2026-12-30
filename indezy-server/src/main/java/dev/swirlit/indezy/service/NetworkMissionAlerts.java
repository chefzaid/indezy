package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Tells the members whose card matches a mission passed on (see docs/features.md#member-network): a skill the mission
 * asks that their card shows, and, unless it is fully remote, their city when it names one; 200 members at most, never its
 * author, as each chose in Profile → Network.
 */
@Component
@RequiredArgsConstructor
public class NetworkMissionAlerts {

    /** How many members a mission tells at most. */
    static final int TOLD_MAX = 200;
    /** Days a week remote that make a mission's city no matter. */
    static final int FULLY_REMOTE = 5;

    private final NetworkService network;
    private final NetworkMemberRepository members;
    private final NetworkNotificationService notices;
    private NetworkFollowRepository followRepository;
    private NetworkCommunityRepository communities;
    private NetworkCommunityMemberRepository communityMembers;

    @Autowired(required = false)
    void setPrivacyDependencies(NetworkFollowRepository follows, NetworkCommunityRepository communityRepo,
                                NetworkCommunityMemberRepository memberRepo) {
        this.followRepository = follows;
        this.communities = communityRepo;
        this.communityMembers = memberRepo;
    }

    /** A mission was just passed on. */
    void published(NetworkPost post) {
        NetworkDtos.PostDetails details = NetworkPostKinds.toDto(post.getDetails());
        if (details == null || details.stack().isEmpty()) {
            return;
        }
        Set<String> asked = details.stack().stream().map(NetworkPost::fold).collect(Collectors.toSet());
        String city = details.remoteDays() != null && details.remoteDays() >= FULLY_REMOTE ? null : NetworkPost.fold(details.city());
        List<NetworkMember> others = candidates(post);
        if (others.isEmpty()) {
            return;
        }
        java.util.Map<Long, NetworkDtos.MemberCard> cards = network.liveCards(others);
        List<Long> toldIds = others.stream()
            .filter(member -> cards.containsKey(member.getUserId()) && matches(cards.get(member.getUserId()), asked, city))
            .limit(TOLD_MAX)
            .map(NetworkMember::getUserId)
            .toList();
        if (!toldIds.isEmpty()) {
            notices.notifyMany(toldIds, post.getAuthorId(), NetworkNotificationType.MISSION_MATCH, post.getId(), null);
        }
    }

    /** Active members who may read this mission post: scoped to followers for a private author and members for a private community. */
    private List<NetworkMember> candidates(NetworkPost post) {
        boolean privateAuthor = members.findByUserId(post.getAuthorId()).map(member -> Boolean.TRUE.equals(member.getPrivateCard())).orElse(false);
        NetworkCommunityRepository cRepo = this.communities;
        NetworkCommunityMemberRepository cmRepo = this.communityMembers;
        NetworkFollowRepository fRepo = this.followRepository;
        boolean privateCommunity = post.getCommunityId() != null && cRepo != null &&
            cRepo.findById(post.getCommunityId()).map(NetworkCommunity::isPrivate).orElse(false);
        Set<Long> allowedCommunityUsers = null;
        if (privateCommunity && cmRepo != null) {
            allowedCommunityUsers = cmRepo.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(post.getCommunityId()).stream()
                .filter(m -> !m.isPending()).map(NetworkCommunityMember::getUserId).collect(Collectors.toSet());
            if (allowedCommunityUsers.isEmpty()) {
                return List.of();
            }
        }
        List<NetworkMember> pool;
        if (privateAuthor && fRepo != null) {
            pool = fRepo.followers(post.getAuthorId());
        } else if (allowedCommunityUsers != null) {
            pool = members.findByUserIdInAndActiveTrue(allowedCommunityUsers);
        } else {
            pool = members.findByActiveTrue();
        }
        Set<Long> communityFilter = allowedCommunityUsers;
        return pool.stream()
            .filter(member -> !member.getUserId().equals(post.getAuthorId()))
            .filter(member -> communityFilter == null || communityFilter.contains(member.getUserId()))
            .toList();
    }

    /** Whether a mission's details match a member's card: a skill it asks that the card shows, and its city unless remote. */
    static boolean matches(NetworkDtos.PostDetails details, NetworkDtos.MemberCard card) {
        if (details == null || details.stack().isEmpty()) {
            return false;
        }
        Set<String> asked = details.stack().stream().map(NetworkPost::fold).collect(Collectors.toSet());
        String city = details.remoteDays() != null && details.remoteDays() >= FULLY_REMOTE ? null : NetworkPost.fold(details.city());
        return matches(card, asked, city);
    }

    private static boolean matches(NetworkDtos.MemberCard card, Set<String> asked, String city) {
        boolean skill = card.stack().stream().map(NetworkPost::fold).anyMatch(asked::contains);
        boolean place = city == null || city.isEmpty() || card.remote() || card.city() != null && NetworkPost.fold(card.city()).contains(city);
        return skill && place;
    }
}
