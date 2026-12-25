package dev.swirlit.indezy.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NetworkTagServiceTest {

    @Test
    void keepsATagAsPostsDoAndRefusesWhatIsNotOne() {
        assertThat(NetworkTagService.normalized(" #Kafka ")).isEqualTo("kafka");
        assertThat(NetworkTagService.normalized("sap-fico")).isEqualTo("sap-fico");
        assertThat(NetworkTagService.normalized("Écologie")).isEqualTo("écologie");
        for (String wrong : new String[] {null, "", "#", "deux mots", "-dash", "x".repeat(41)}) {
            assertThatThrownBy(() -> NetworkTagService.normalized(wrong)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(NetworkPostService.tags("#Java et #java, #Lyon; mail#pas et ##deux")).containsExactly("java", "lyon");
    }

    @Test
    void coversTagPageFollowToggleAndWeekTopFilteringAndExcerpts() {
        var network = org.mockito.Mockito.mock(NetworkService.class);
        var posts = org.mockito.Mockito.mock(NetworkPostService.class);
        var feed = org.mockito.Mockito.mock(NetworkFeedService.class);
        var directory = org.mockito.Mockito.mock(NetworkDirectoryService.class);
        var follows = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkTagFollowRepository.class);
        var members = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkMemberRepository.class);
        var postRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkPostRepository.class);
        var likes = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkLikeRepository.class);
        var restrictions = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkRestrictionRepository.class);
        var memberFollows = org.mockito.Mockito.mock(NetworkFollowService.class);

        NetworkTagService service = new NetworkTagService(network, posts, feed, directory, follows, members,
            postRepo, likes, restrictions, memberFollows);

        // Tag page
        var memberCard = new dev.swirlit.indezy.dto.NetworkDtos.MemberCard("alice", "Alice", "Martin", null, null,
            java.util.List.of("Java"), "Paris", true, null, null, java.util.List.of(), false);
        org.mockito.Mockito.when(directory.search(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new dev.swirlit.indezy.dto.NetworkDtos.Directory(java.util.List.of(memberCard), 0, 1, 1,
                java.util.List.of(), java.util.List.of(), java.util.List.of()));
        org.mockito.Mockito.when(follows.findByUserIdAndTag(1L, "java")).thenReturn(java.util.Optional.empty());
        org.mockito.Mockito.when(feed.tagPosts(1L, "java", 0, true))
            .thenReturn(new dev.swirlit.indezy.dto.NetworkDtos.Posts(java.util.List.of(), 0, false));
        var tagPage = service.page(1L, "#Java", 0, true);
        assertThat(tagPage.tag()).isEqualTo("java");
        assertThat(tagPage.followed()).isFalse();

        // Follow (new + already following) & unfollow (present + absent)
        var savedFollow = new dev.swirlit.indezy.model.NetworkTagFollow();
        savedFollow.setUserId(1L);
        savedFollow.setTag("java");
        org.mockito.Mockito.when(follows.findByUserIdOrderByTagAsc(1L)).thenReturn(java.util.List.of(savedFollow));
        assertThat(service.follow(1L, "java", true)).containsExactly("java");
        org.mockito.Mockito.verify(follows).save(org.mockito.ArgumentMatchers.any());

        org.mockito.Mockito.when(follows.findByUserIdAndTag(1L, "java")).thenReturn(java.util.Optional.of(savedFollow));
        service.follow(1L, "java", true);
        service.follow(1L, "java", false);
        org.mockito.Mockito.verify(follows).delete(savedFollow);

        org.mockito.Mockito.when(follows.findByUserIdAndTag(1L, "rust")).thenReturn(java.util.Optional.empty());
        service.follow(1L, "rust", false);

        // weekTop: inactive/missing member -> empty
        java.time.LocalDateTime since = java.time.LocalDateTime.of(2026, 6, 1, 0, 0);
        org.mockito.Mockito.when(members.findByUserId(1L)).thenReturn(java.util.Optional.empty());
        assertThat(service.weekTop(1L, since, 5)).isEmpty();

        var activeMember = new dev.swirlit.indezy.model.NetworkMember();
        activeMember.setUserId(1L);
        org.mockito.Mockito.when(members.findByUserId(1L)).thenReturn(java.util.Optional.of(activeMember));
        org.mockito.Mockito.when(follows.findByUserIdOrderByTagAsc(1L)).thenReturn(java.util.List.of());
        assertThat(service.weekTop(1L, since, 5)).isEmpty();

        // weekTop with full filtering: own post, blocked author, closed community, missing card, unliked, blocked liker, duplicate across tags, long excerpt
        var fJava = new dev.swirlit.indezy.model.NetworkTagFollow();
        fJava.setTag("java");
        var fCloud = new dev.swirlit.indezy.model.NetworkTagFollow();
        fCloud.setTag("cloud");
        org.mockito.Mockito.when(follows.findByUserIdOrderByTagAsc(1L)).thenReturn(java.util.List.of(fJava, fCloud));
        org.mockito.Mockito.when(restrictions.blockedEitherWay(1L)).thenReturn(java.util.List.of(99L));
        org.mockito.Mockito.when(memberFollows.locked(1L)).thenReturn(java.util.Set.of());
        org.mockito.Mockito.when(posts.closedCommunities(1L)).thenReturn(java.util.Set.of(50L));

        var ownPost = post(10L, 1L, null, java.util.List.of("java"), "Own", since);
        var blockedPost = post(11L, 99L, null, java.util.List.of("java"), "Blocked", since);
        var closedCommPost = post(12L, 2L, 50L, java.util.List.of("java"), "Closed", since);
        var noCardPost = post(13L, 3L, null, java.util.List.of("java"), "No card", since);
        var unlikedPost = post(14L, 2L, null, java.util.List.of("java"), "Unliked", since);
        var topJava = post(15L, 2L, null, java.util.List.of("java", "cloud"), "Long ".repeat(30), since);
        var topCloud = post(16L, 2L, 60L, java.util.List.of("cloud"), "Short cloud post", since.plusHours(1));

        org.mockito.Mockito.when(postRepo.taggedSince(java.util.List.of("java", "cloud"), since))
            .thenReturn(java.util.List.of(ownPost, blockedPost, closedCommPost, noCardPost, unlikedPost, topJava, topCloud));
        org.mockito.Mockito.when(posts.authorCards(org.mockito.ArgumentMatchers.anyList())).thenReturn(java.util.Map.of(
            2L, java.util.Optional.of(memberCard),
            3L, java.util.Optional.empty()
        ));

        var like1 = new dev.swirlit.indezy.model.NetworkLike();
        like1.setPostId(15L);
        like1.setUserId(4L);
        var likeBlocked = new dev.swirlit.indezy.model.NetworkLike();
        likeBlocked.setPostId(14L);
        likeBlocked.setUserId(99L);
        var like2 = new dev.swirlit.indezy.model.NetworkLike();
        like2.setPostId(16L);
        like2.setUserId(5L);
        org.mockito.Mockito.when(likes.findByPostIdIn(org.mockito.ArgumentMatchers.anyList()))
            .thenReturn(java.util.List.of(like1, likeBlocked, like2));

        var digest = service.weekTop(1L, since, 5);
        assertThat(digest).hasSize(2);
        assertThat(digest.get(0).excerpt()).hasSize(NetworkTagService.EXCERPT).endsWith("…");
        assertThat(digest.get(1).excerpt()).isEqualTo("Short cloud post");
    }

    private static dev.swirlit.indezy.model.NetworkPost post(long id, long authorId, Long communityId,
                                                             java.util.List<String> tags, String text, java.time.LocalDateTime createdAt) {
        var p = new dev.swirlit.indezy.model.NetworkPost();
        p.setId(id);
        p.setAuthorId(authorId);
        p.setCommunityId(communityId);
        p.setTags(new java.util.LinkedHashSet<>(tags));
        p.setText(text);
        p.setCreatedAt(createdAt);
        return p;
    }
}
