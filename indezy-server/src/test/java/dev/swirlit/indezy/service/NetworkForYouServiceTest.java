package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.NetworkPost;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class NetworkForYouServiceTest {

    private static NetworkPost tagged(String... tags) {
        NetworkPost post = new NetworkPost();
        post.setTags(Set.of(tags));
        return post;
    }

    @Test
    void scoresWhatThePostSharesWithTheReaderAndLowersItWithAge() {
        NetworkForYouService.Reader reader = new NetworkForYouService.Reader(Set.of("kafka"), Set.of("java"), "lyon");
        assertThat(NetworkForYouService.score(tagged("kafka", "java"), reader, "Lyon", 0, 0)).isEqualTo(7);
        // One a reaction, five at most.
        assertThat(NetworkForYouService.score(tagged(), reader, null, 12, 0)).isEqualTo(5);
        assertThat(NetworkForYouService.score(tagged(), reader, null, 3, 0)).isEqualTo(3);
        assertThat(NetworkForYouService.score(tagged("kafka"), reader, "Paris", 0, 3)).isCloseTo(1.5, within(1e-9));
        assertThat(NetworkForYouService.score(tagged("python"), new NetworkForYouService.Reader(Set.of(), Set.of(), null), "Lyon", 0, -1))
            .isZero();
    }

    @Test
    void countsWhatTheReaderWasNotInterestedInAgainstTheAuthorAndTheTags() {
        NetworkPost post = tagged("kafka", "java");
        post.setAuthorId(7L);
        NetworkForYouService.Dismissed none = new NetworkForYouService.Dismissed(Set.of(), Map.of(), Map.of());
        assertThat(none.penalty(post)).isZero();
        // 2 a dismissed post of the same author, 6 at most; 1 a dismissed post naming each tag, 3 at most a tag.
        NetworkForYouService.Dismissed some = new NetworkForYouService.Dismissed(Set.of(1L), Map.of(7L, 5), Map.of("kafka", 1, "java", 9));
        assertThat(some.penalty(post)).isEqualTo(6 + 1 + 3);
        NetworkForYouService.Reader reader = new NetworkForYouService.Reader(Set.of("kafka"), Set.of("java"), "lyon");
        assertThat(NetworkForYouService.score(post, reader, "Lyon", 0, 0, some.penalty(post))).isEqualTo(7 - 10);
    }

    @Test
    void coversForYouFilteringEmptyCandidatesLikesDismissalsAndReset() {
        var network = org.mockito.Mockito.mock(NetworkService.class);
        var postService = org.mockito.Mockito.mock(NetworkPostService.class);
        var follows = org.mockito.Mockito.mock(NetworkFollowService.class);
        var posts = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkPostRepository.class);
        var members = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkMemberRepository.class);
        var restrictions = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkRestrictionRepository.class);
        var tagFollows = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkTagFollowRepository.class);
        var likes = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkLikeRepository.class);
        var dismissals = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkPostDismissalRepository.class);
        java.time.Clock clock = java.time.Clock.fixed(java.time.Instant.parse("2026-10-15T10:00:00Z"), java.time.ZoneOffset.UTC);

        NetworkForYouService svc = new NetworkForYouService(network, postService, follows, posts, members,
            restrictions, tagFollows, likes, dismissals, clock);

        dev.swirlit.indezy.model.NetworkMember reader = new dev.swirlit.indezy.model.NetworkMember();
        reader.setUserId(1L);
        dev.swirlit.indezy.dto.NetworkDtos.MemberCard cardNoCity = new dev.swirlit.indezy.dto.NetworkDtos.MemberCard(
            "alice", "Alice", "A", null, null, List.of("Java"), null, false, null, null, List.of(), false);
        org.mockito.Mockito.when(network.requireMember(1L)).thenReturn(reader);
        org.mockito.Mockito.when(network.card(reader)).thenReturn(cardNoCity);
        org.mockito.Mockito.when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(99L));
        dev.swirlit.indezy.model.NetworkMember muted = new dev.swirlit.indezy.model.NetworkMember();
        muted.setUserId(98L);
        org.mockito.Mockito.when(restrictions.targets(1L, dev.swirlit.indezy.model.enums.NetworkRestrictionKind.MUTE))
            .thenReturn(List.of(muted));
        org.mockito.Mockito.when(follows.locked(1L)).thenReturn(Set.of());
        org.mockito.Mockito.when(postService.closedCommunities(1L)).thenReturn(Set.of(50L));
        org.mockito.Mockito.when(dismissals.findTop200ByUserIdOrderByCreatedAtDesc(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(tagFollows.findByUserIdOrderByTagAsc(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(postService.page(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(1L)))
            .thenReturn(new dev.swirlit.indezy.dto.NetworkDtos.Posts(List.of(), 0, false));

        // 1. Empty candidates path (candidates.isEmpty() == true)
        org.mockito.Mockito.when(posts.findAllByOrderByCreatedAtDescIdDesc(org.mockito.ArgumentMatchers.any()))
            .thenReturn(List.of());
        assertThat(svc.forYou(1L, 0).posts()).isEmpty();

        // 2. Mixed posts: closed community, open community, null community, muted author, null createdAt, old post, inactive author
        java.time.LocalDateTime now = java.time.LocalDateTime.of(2026, 10, 15, 10, 0);
        NetworkPost closedComm = tagged("java");
        closedComm.setId(10L);
        closedComm.setAuthorId(2L);
        closedComm.setCommunityId(50L);
        closedComm.setCreatedAt(now.minusDays(1));
        NetworkPost openComm = tagged("java");
        openComm.setId(11L);
        openComm.setAuthorId(2L);
        openComm.setCommunityId(51L);
        openComm.setCreatedAt(now.minusDays(1));
        NetworkPost nullDate = tagged("java");
        nullDate.setId(12L);
        nullDate.setAuthorId(2L);
        nullDate.setCreatedAt(null);
        NetworkPost tooOld = tagged("java");
        tooOld.setId(13L);
        tooOld.setAuthorId(2L);
        tooOld.setCreatedAt(now.minusDays(60));
        NetworkPost mutedPost = tagged("java");
        mutedPost.setId(14L);
        mutedPost.setAuthorId(98L);
        mutedPost.setCreatedAt(now.minusDays(1));
        NetworkPost inactiveAuthor = tagged("java");
        inactiveAuthor.setId(15L);
        inactiveAuthor.setAuthorId(3L);
        inactiveAuthor.setCreatedAt(now.minusDays(1));
        org.mockito.Mockito.when(posts.findAllByOrderByCreatedAtDescIdDesc(org.mockito.ArgumentMatchers.any()))
            .thenReturn(List.of(closedComm, openComm, nullDate, tooOld, mutedPost, inactiveAuthor));

        dev.swirlit.indezy.dto.NetworkDtos.MemberCard authorCard = new dev.swirlit.indezy.dto.NetworkDtos.MemberCard(
            "bob", "Bob", "B", null, null, List.of(), "Paris", false, null, null, List.of(), false);
        org.mockito.Mockito.when(members.findByUserIdInAndActiveTrue(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
        org.mockito.Mockito.when(network.liveCards(org.mockito.ArgumentMatchers.any())).thenReturn(Map.of(2L, authorCard));

        dev.swirlit.indezy.model.NetworkLike okLike = new dev.swirlit.indezy.model.NetworkLike();
        okLike.setPostId(11L);
        okLike.setUserId(4L);
        dev.swirlit.indezy.model.NetworkLike excludedLike = new dev.swirlit.indezy.model.NetworkLike();
        excludedLike.setPostId(11L);
        excludedLike.setUserId(99L);
        org.mockito.Mockito.when(likes.findByPostIdIn(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(okLike, excludedLike));
        svc.forYou(1L, 0);

        // 3. dismiss(true/false) and resetDismissals
        org.mockito.Mockito.when(postService.readable(1L, 11L)).thenReturn(openComm);
        org.mockito.Mockito.when(dismissals.findByUserIdAndPostId(1L, 11L))
            .thenReturn(java.util.Optional.empty(), java.util.Optional.of(new dev.swirlit.indezy.model.NetworkPostDismissal()));
        svc.dismiss(1L, 11L, true);
        svc.dismiss(1L, 11L, false);
        svc.resetDismissals(1L);
        org.mockito.Mockito.verify(dismissals).deleteByUserId(1L);
    }
}
