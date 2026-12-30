package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkLike;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPageView;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.DigestSection;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkLikeRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkPageViewRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The network's week in the digest: the reacted posts of the members followed, new followers and viewers, blocked members left out. */
class NetworkDigestServiceTest {

    private static final LocalDateTime SINCE = LocalDateTime.of(2026, 11, 23, 8, 0);

    private final NetworkService network = mock(NetworkService.class);
    private final NetworkMemberRepository members = mock(NetworkMemberRepository.class);
    private final NetworkFollowRepository follows = mock(NetworkFollowRepository.class);
    private final NetworkPostRepository posts = mock(NetworkPostRepository.class);
    private final NetworkLikeRepository likes = mock(NetworkLikeRepository.class);
    private final NetworkPageViewRepository views = mock(NetworkPageViewRepository.class);
    private final NetworkRestrictionRepository restrictions = mock(NetworkRestrictionRepository.class);
    private final NetworkPostService postService = mock(NetworkPostService.class);
    private final NetworkDigestService service = new NetworkDigestService(network, members, follows, posts, likes, views, restrictions,
        postService);

    private final java.util.Map<Long, NetworkMember> registeredMembers = new java.util.HashMap<>();
    private final java.util.Map<Long, NetworkDtos.MemberCard> registeredCards = new java.util.HashMap<>();

    private NetworkMember member(long userId, String first) {
        NetworkMember member = new NetworkMember();
        member.setUserId(userId);
        member.setHandle("m" + userId);
        NetworkDtos.MemberCard card = new NetworkDtos.MemberCard("m" + userId, first, "Martin", null, null, List.of(),
            null, false, null, null, List.of(), false);
        registeredMembers.put(userId, member);
        registeredCards.put(userId, card);
        when(members.findByUserId(userId)).thenReturn(Optional.of(member));
        when(network.liveCard(member)).thenReturn(Optional.of(card));
        return member;
    }

    private static NetworkFollow follow(long follower, long followed) {
        NetworkFollow follow = new NetworkFollow();
        follow.setFollowerId(follower);
        follow.setFollowedId(followed);
        return follow;
    }

    private static NetworkPost post(long id, long author, String text, Long community, int daysAfter) {
        NetworkPost post = new NetworkPost();
        post.setId(id);
        post.setAuthorId(author);
        post.setText(text);
        post.setCommunityId(community);
        post.setCreatedAt(SINCE.plusDays(daysAfter));
        return post;
    }

    private static NetworkLike like(long post, long user) {
        NetworkLike like = new NetworkLike();
        like.setPostId(post);
        like.setUserId(user);
        return like;
    }

    @BeforeEach
    void setUp() {
        when(members.findByUserIdInAndActiveTrue(org.mockito.ArgumentMatchers.anyCollection())).thenAnswer(inv -> {
            java.util.Collection<Long> ids = inv.getArgument(0);
            return ids.stream().map(registeredMembers::get).filter(java.util.Objects::nonNull).toList();
        });
        when(network.liveCards(org.mockito.ArgumentMatchers.anyCollection())).thenAnswer(inv -> {
            java.util.Collection<NetworkMember> list = inv.getArgument(0);
            java.util.Map<Long, NetworkDtos.MemberCard> out = new java.util.HashMap<>();
            for (NetworkMember m : list) {
                NetworkDtos.MemberCard c = registeredCards.get(m.getUserId());
                if (c != null) {
                    out.put(m.getUserId(), c);
                }
            }
            return out;
        });
        member(1L, "Ada");
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(9L));
        when(postService.closedCommunities(1L)).thenReturn(Set.of(50L));
    }

    @Test
    void listsTheMostReactedPostsOfTheMembersFollowedLeavingOutTheBlockedAndTheClosed() {
        member(2L, "Léa");
        member(3L, "Paul");
        when(members.findByUserId(4L)).thenReturn(Optional.empty());
        when(follows.findByFollowerId(1L)).thenReturn(List.of(follow(1L, 2L), follow(1L, 3L), follow(1L, 4L), follow(1L, 9L)));
        String longText = "Kafka   en\nproduction, ".repeat(20);
        when(posts.findTop500ByAuthorIdInAndCreatedAtAfterOrderByCreatedAtDesc(List.of(2L, 3L, 4L), SINCE)).thenReturn(List.of(
            post(11L, 2L, longText, null, 1), post(12L, 3L, "Une mission", null, 2), post(13L, 2L, "Fermée", 50L, 3),
            post(14L, 4L, "Sans carte", null, 4), post(15L, 3L, null, 51L, 5), post(16L, 2L, "Personne", null, 6)));
        // The blocked member's like counts for nothing.
        when(likes.findByPostIdIn(List.of(11L, 12L, 15L, 16L))).thenReturn(List.of(like(11L, 5L), like(12L, 5L), like(12L, 6L), like(15L, 5L),
            like(16L, 9L)));

        NetworkDtos.NetworkWeek week = service.week(1L, SINCE, EnumSet.of(DigestSection.NETWORK_FOLLOWED), 2);

        assertThat(week.handle()).isEqualTo("m1");
        // The most reacted first, then the newest; two at most.
        assertThat(week.followed()).extracting(NetworkDtos.DigestLine::postId).containsExactly(12L, 15L);
        assertThat(week.followed().get(0).author()).isEqualTo("Paul Martin");
        assertThat(week.followed().get(0).reactions()).isEqualTo(2);
        assertThat(week.followed().get(1).excerpt()).isEmpty();
        assertThat(week.missions()).isEmpty();
        assertThat(week.newFollowers()).isZero();

        NetworkDtos.DigestLine excerpt = service.week(1L, SINCE, EnumSet.of(DigestSection.NETWORK_FOLLOWED), 5).followed().stream()
            .filter(line -> line.postId() == 11L).findFirst().orElseThrow();
        assertThat(excerpt.excerpt()).hasSize(NetworkDigestService.EXCERPT).startsWith("Kafka en production, Kafka").endsWith("…");
    }

    @Test
    void tellsTheNewFollowersAndViewersLeavingOutTheBlocked() {
        member(2L, "Léa");
        member(3L, "Paul");
        member(4L, "Zoé");
        member(5L, "Hugo");
        when(follows.findByFollowedIdAndCreatedAtAfterOrderByCreatedAtDesc(1L, SINCE)).thenReturn(List.of(follow(2L, 1L), follow(9L, 1L),
            follow(3L, 1L), follow(4L, 1L), follow(5L, 1L)));
        NetworkPageView seen = new NetworkPageView();
        seen.setViewerId(2L);
        NetworkPageView again = new NetworkPageView();
        again.setViewerId(2L);
        NetworkPageView blocked = new NetworkPageView();
        blocked.setViewerId(9L);
        when(views.findByMemberIdAndViewedAtAfterOrderByViewedAtDesc(1L, SINCE)).thenReturn(List.of(seen, again, blocked));

        NetworkDtos.NetworkWeek week = service.week(1L, SINCE, EnumSet.of(DigestSection.NETWORK_ACTIVITY), 5);

        assertThat(week.newFollowers()).isEqualTo(4);
        assertThat(week.followerNames()).containsExactly("Léa Martin", "Paul Martin", "Zoé Martin");
        assertThat(week.viewers()).isEqualTo(1);
        assertThat(week.followed()).isEmpty();
    }

    @Test
    void writesNothingOutsideTheNetworkNorForSectionsLeftOut() {
        when(members.findByUserId(8L)).thenReturn(Optional.empty());
        assertThat(service.week(8L, SINCE, EnumSet.allOf(DigestSection.class), 5)).isEqualTo(NetworkDtos.NetworkWeek.NONE);

        when(follows.findByFollowerId(1L)).thenReturn(List.of(follow(1L, 9L)));
        NetworkMember me = members.findByUserId(1L).orElseThrow();
        when(network.liveCard(me)).thenReturn(Optional.empty());
        NetworkDtos.NetworkWeek week = service.week(1L, SINCE, EnumSet.of(DigestSection.NETWORK_FOLLOWED, DigestSection.NETWORK_MISSIONS), 5);
        // Following only a blocked member, and no card to match missions against: nothing to say.
        assertThat(week.followed()).isEmpty();
        assertThat(week.missions()).isEmpty();
        verifyNoInteractions(likes, views);
        assertThat(service.week(1L, SINCE, EnumSet.noneOf(DigestSection.class), 5).followerNames()).isEmpty();
    }

    @Test
    void filtersMissionSectionByClosedCommunitiesAndFollowServiceWhenWired() {
        NetworkFollowService followSvc = mock(NetworkFollowService.class);
        when(followSvc.locked(1L)).thenReturn(Set.of(88L));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "followService", followSvc);

        NetworkMember me = members.findByUserId(1L).orElseThrow();
        when(network.liveCard(me)).thenReturn(Optional.of(new NetworkDtos.MemberCard("m1", "Ada", "Martin", null, null,
            List.of("Java"), null, false, null, null, List.of(), false)));
        member(2L, "Léa");

        dev.swirlit.indezy.model.NetworkPostDetails details = new dev.swirlit.indezy.model.NetworkPostDetails();
        details.setRole("Java Lead");
        details.setStack("Java");

        NetworkPost openGlobal = post(21L, 2L, "Global mission", null, 2);
        openGlobal.setKind(dev.swirlit.indezy.model.enums.NetworkPostKind.MISSION);
        openGlobal.setDetails(details);
        NetworkPost closedComm = post(22L, 2L, "Closed community", 50L, 2);
        closedComm.setKind(dev.swirlit.indezy.model.enums.NetworkPostKind.MISSION);
        closedComm.setDetails(details);
        NetworkPost openComm = post(23L, 2L, "Open community", 51L, 2);
        openComm.setKind(dev.swirlit.indezy.model.enums.NetworkPostKind.MISSION);
        openComm.setDetails(details);

        when(posts.findTop500ByKindAndAuthorIdNotInOrderByCreatedAtDescIdDesc(
            org.mockito.ArgumentMatchers.eq(dev.swirlit.indezy.model.enums.NetworkPostKind.MISSION),
            org.mockito.ArgumentMatchers.anyCollection()))
            .thenReturn(List.of(openGlobal, closedComm, openComm));

        NetworkDtos.NetworkWeek week = service.week(1L, SINCE, EnumSet.of(DigestSection.NETWORK_MISSIONS), 5);
        assertThat(week.missions()).extracting(NetworkDtos.DigestLine::postId).containsExactly(21L, 23L);
    }
}
