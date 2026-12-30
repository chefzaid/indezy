package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.OfferMatchDto;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkMissionTake;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkPostDetails;
import dev.swirlit.indezy.model.NetworkTagFollow;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkMissionTakeRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.NetworkTagFollowRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NetworkFeedServiceTest {

    private static final long READER = 1L;
    private static final NetworkDtos.MemberCard CARD = new NetworkDtos.MemberCard("leo", "Léo", "Martin", null, null, List.of(), null,
        false, null, null, List.of(), false);

    private final NetworkPostService postService = mock(NetworkPostService.class);
    private final NetworkFollowService follows = mock(NetworkFollowService.class);
    private final NetworkPostRepository posts = mock(NetworkPostRepository.class);
    private final NetworkFollowRepository followRepository = mock(NetworkFollowRepository.class);
    private final NetworkRestrictionRepository restrictions = mock(NetworkRestrictionRepository.class);
    private final NetworkTagFollowRepository tagFollows = mock(NetworkTagFollowRepository.class);
    private final NetworkCommunityMemberRepository communityMembers = mock(NetworkCommunityMemberRepository.class);
    private final NetworkMissionTakeRepository takes = mock(NetworkMissionTakeRepository.class);
    private final NetworkFeedService service = new NetworkFeedService(mock(NetworkService.class), postService, follows, posts,
        followRepository, restrictions, tagFollows, communityMembers,
        takes, Clock.fixed(Instant.parse("2026-11-16T10:00:00Z"), ZoneOffset.UTC));

    private static NetworkPost post(long author, String... tags) {
        NetworkPost post = new NetworkPost();
        post.setAuthorId(author);
        post.setTags(Set.of(tags));
        return post;
    }

    @Test
    void countsTheTagsOfTheWeeksPostsTheReaderCanReadTheMostNamedFirst() {
        when(restrictions.blockedEitherWay(READER)).thenReturn(List.of(3L));
        when(follows.locked(READER)).thenReturn(Set.of(4L));
        // The authors' cards read together: 5 left the network.
        when(postService.authorCards(any())).thenAnswer(invocation -> {
            java.util.Map<Long, Optional<NetworkDtos.MemberCard>> cards = new java.util.HashMap<>();
            java.util.Collection<Long> authors = invocation.getArgument(0);
            authors.forEach(author -> cards.put(author, author == 5L ? Optional.empty() : Optional.of(CARD)));
            return cards;
        });
        when(posts.recentWithTags(LocalDateTime.ofInstant(Instant.parse("2026-11-16T10:00:00Z"),
            java.time.ZoneId.systemDefault()).minus(NetworkFeedService.TRENDING_WINDOW))).thenReturn(List.of(post(2, "kafka", "java"), post(6, "kafka"),
            post(2, "java"), post(7, "lyon"), post(3, "rust", "rust2"), post(4, "rust"), post(5, "rust"), post(5, "go")));

        assertThat(service.trending(READER)).containsExactly(new NetworkDtos.TrendingTag("java", 2), new NetworkDtos.TrendingTag("kafka", 2),
            new NetworkDtos.TrendingTag("lyon", 1));
        verify(postService).authorCards(org.mockito.ArgumentMatchers.argThat(authors -> !authors.contains(3L) && !authors.contains(4L)));
    }

    @Test
    void showsEightTagsAtMost() {
        when(postService.authorCards(any())).thenReturn(java.util.Map.of(2L, Optional.of(CARD)));
        when(posts.recentWithTags(any())).thenReturn(IntStream.range(0, 12).mapToObj(index -> post(2, "tag" + index)).toList());
        assertThat(service.trending(READER)).hasSize(NetworkFeedService.TRENDING_SHOWN);
    }

    @Test
    void suggestsTheTagsStartingWithWhatWasTypedWithoutPatterns() {
        when(posts.tagsStartingWithReadable(any(), any(), any(), any(Pageable.class))).thenReturn(List.of("kafka"));
        assertThat(service.suggestTags(READER, " #Ka ")).containsExactly("kafka");
        verify(posts).tagsStartingWithReadable("ka%", List.of(-1L), List.of(-1L), Pageable.ofSize(NetworkFeedService.SUGGESTED));
        service.suggestTags(READER, "spring_b");
        verify(posts).tagsStartingWithReadable("spring\\_b%", List.of(-1L), List.of(-1L), Pageable.ofSize(NetworkFeedService.SUGGESTED));
        assertThat(service.suggestTags(READER, "50%")).isEmpty();
        assertThat(service.suggestTags(READER, null)).containsExactly("kafka");
    }

    @Test
    void missionsFilterClosedCommunitiesTakenCriteriaAndBestMatchScoring() {
        NetworkPost mNoDetails = missionPost(1L, 2L, null, null);
        NetworkPost mClosed = missionPost(2L, 2L, 50L, details("Lead Java", "Lyon", 3, 600, 700, LocalDate.of(2026, 12, 1), List.of("Java")));
        NetworkPost mTaken = missionPost(3L, 2L, null, details("Lead Java", "Lyon", 3, 600, 700, LocalDate.of(2026, 12, 1), List.of("Java")));
        NetworkPost mRateMinOnly = missionPost(4L, 2L, null, details("Java Dev", "Lyon", 2, 650, null, null, List.of("Spring")));
        NetworkPost mMismatch = missionPost(5L, 2L, null, details("Python Dev", "Paris", 1, 400, 500, LocalDate.of(2027, 2, 1), List.of("Python")));
        NetworkPost mMatch = missionPost(6L, 2L, null, details("Architecte", "Lyon", 4, null, 750, LocalDate.of(2026, 11, 20), List.of("Java")));

        when(postService.closedCommunities(READER)).thenReturn(Set.of(50L));
        NetworkMissionTake take = new NetworkMissionTake();
        take.setPostId(3L);
        when(takes.findByUserId(READER)).thenReturn(List.of(take));
        when(posts.findTop500ByKindAndAuthorIdNotInOrderByCreatedAtDescIdDesc(eq(NetworkPostKind.MISSION), any()))
            .thenReturn(List.of(mNoDetails, mClosed, mTaken, mRateMinOnly, mMismatch, mMatch));

        NetworkMissionMatchService matcher = mock(NetworkMissionMatchService.class);
        when(matcher.scores(eq(10L), any())).thenReturn(Map.of(6L, new OfferMatchDto(90, List.of("Java"), null, null, null)));
        service.setMissionMatches(matcher);

        when(postService.page(any(), eq(READER))).thenAnswer(inv -> {
            Page<NetworkPost> page = inv.getArgument(0);
            assertThat(page.getContent().stream().map(NetworkPost::getId).toList()).containsExactly(6L, 4L);
            return new NetworkDtos.Posts(List.of(), page.getNumber(), page.hasNext());
        });

        NetworkFeedService.MissionFilters filters = new NetworkFeedService.MissionFilters(
            "Java", "Lyon", 2, 620, LocalDate.of(2026, 12, 15), true, 10L);
        service.missions(READER, 0, filters);
        // Closed community mission 2L was stripped before scoring
        verify(matcher).scores(eq(10L), org.mockito.ArgumentMatchers.argThat(list ->
            list.stream().map(NetworkPost::getId).toList().equals(List.of(4L, 6L))));

        // MissionFilters.none() branch uses repository page directly
        when(posts.ofKind(eq(NetworkPostKind.MISSION), any(), any())).thenReturn(Page.empty());
        when(postService.page(eq(Page.empty()), eq(READER))).thenReturn(new NetworkDtos.Posts(List.of(), 0, false));
        service.missions(READER, 0, new NetworkFeedService.MissionFilters("  ", " ", null, null, null, false));
        verify(posts).ofKind(eq(NetworkPostKind.MISSION), any(), any());
    }

    @Test
    void missionMatchesSearchNewerAndTagPostsRespectClosedCommunitiesAndFilters() {
        // missionMatches: empty ids or null service -> empty
        assertThat(service.missionMatches(READER, 10L, List.of())).isEmpty();
        assertThat(service.missionMatches(READER, 10L, List.of(1L))).isEmpty();

        NetworkMissionMatchService matcher = mock(NetworkMissionMatchService.class);
        service.setMissionMatches(matcher);
        when(postService.closedCommunities(READER)).thenReturn(Set.of(50L));
        when(restrictions.blockedEitherWay(READER)).thenReturn(List.of(9L));
        NetworkPost ok = missionPost(1L, 2L, null, null);
        NetworkPost closed = missionPost(2L, 2L, 50L, null);
        NetworkPost blocked = missionPost(3L, 9L, null, null);
        NetworkPost nonMission = post(2L, "java");
        nonMission.setId(4L);
        nonMission.setKind(NetworkPostKind.POST);
        when(posts.findAllById(any())).thenReturn(List.of(ok, closed, blocked, nonMission));
        when(matcher.scores(eq(10L), any())).thenReturn(Map.of(1L, new OfferMatchDto(85, List.of(), null, null, null)));
        assertThat(service.missionMatches(READER, 10L, List.of(1L, 2L, 3L, 4L))).containsKey(1L);

        // newer() passes closed communities to repository so private-community posts never leak in count
        NetworkMember followed = new NetworkMember();
        followed.setUserId(2L);
        when(followRepository.following(READER)).thenReturn(List.of(followed));
        NetworkTagFollow tf = new NetworkTagFollow();
        tf.setTag("java");
        when(tagFollows.findByUserIdOrderByTagAsc(READER)).thenReturn(List.of(tf));
        NetworkCommunityMember activeCm = new NetworkCommunityMember();
        activeCm.setCommunityId(7L);
        NetworkCommunityMember pendingCm = new NetworkCommunityMember();
        pendingCm.setCommunityId(8L);
        pendingCm.setPending(true);
        when(communityMembers.findByUserIdAndRemovedFalse(READER)).thenReturn(List.of(activeCm, pendingCm));
        LocalDateTime since = LocalDateTime.of(2026, 11, 16, 9, 0);
        when(posts.feedNewer(any(), any(), any(), any(), eq(List.of(50L)), eq(READER), eq(since))).thenReturn(3L);
        assertThat(service.newer(READER, since).count()).isEqualTo(3L);

        // search: too short, followedOnly, and global search; tagPosts by likes and newest
        assertThat(service.search(READER, "a", 0, new NetworkFeedService.PostFilters(null, null, false)).posts()).isEmpty();
        when(posts.searchFrom(any(), any(), any(), any(), any(), any())).thenReturn(new PageImpl<>(List.of()));
        when(posts.searchFiltered(any(), any(), any(), any(), any())).thenReturn(new PageImpl<>(List.of()));
        when(posts.tagByLikes(any(), any(), any())).thenReturn(new PageImpl<>(List.of()));
        when(posts.feed(any(), any(), any(), any(), any())).thenReturn(new PageImpl<>(List.of()));
        when(postService.page(any(), eq(READER))).thenReturn(new NetworkDtos.Posts(List.of(), 0, false));
        service.search(READER, "java", 0, new NetworkFeedService.PostFilters(List.of(NetworkPostKind.MISSION), 7, true));
        verify(posts).searchFrom(eq("%java%"), eq(List.of(2L)), any(), eq(List.of(NetworkPostKind.MISSION)), any(), any());
        service.search(READER, "java", 0, new NetworkFeedService.PostFilters(List.of(), null, false));
        verify(posts).searchFiltered(eq("%java%"), any(), any(), eq(NetworkFeedService.SEARCH_BEGINNING), any());
        service.tagPosts(READER, "java", 0, true);
        verify(posts).tagByLikes(eq("java"), any(), any());
        service.tagPosts(READER, "java", 0, false);
        verify(posts).feed(eq(List.of(-1L)), eq(List.of("java")), eq(List.of(-1L)), any(), any());
    }

    @Test
    void coversMissionFiltersNoneMatchingBranchesOpenCommunityAndTrendingClosed() {
        // MissionFilters.none() every branch
        assertThat(NetworkFeedService.MissionFilters.NONE.none()).isTrue();
        assertThat(new NetworkFeedService.MissionFilters("Java", null, null, null, null, false, null).none()).isFalse();
        assertThat(new NetworkFeedService.MissionFilters(null, "Lyon", null, null, null, false, null).none()).isFalse();
        assertThat(new NetworkFeedService.MissionFilters(null, null, 2, null, null, false, null).none()).isFalse();
        assertThat(new NetworkFeedService.MissionFilters(null, null, null, 600, null, false, null).none()).isFalse();
        assertThat(new NetworkFeedService.MissionFilters(null, null, null, null, LocalDate.of(2026, 12, 1), false, null).none()).isFalse();
        assertThat(new NetworkFeedService.MissionFilters(null, null, null, null, null, true, null).none()).isFalse();
        assertThat(new NetworkFeedService.MissionFilters(null, null, null, null, null, false, 10L).none()).isFalse();

        // Feed delegates to repository
        when(posts.feed(any(), any(), any(), any(), any())).thenReturn(Page.empty());
        when(postService.page(any(), eq(READER))).thenReturn(new NetworkDtos.Posts(List.of(), 0, false));
        service.feed(READER, -1);
        verify(posts).feed(any(), any(), any(), any(), eq(org.springframework.data.domain.PageRequest.of(0, NetworkPostService.PAGE_SIZE)));

        // Missions with open community, null role, skill prefix, skill variant in role, null city/remote/rate/start mismatches
        NetworkPostDetails nullRoleDetails = details("Tmp", "Lyon", 3, 600, 700, LocalDate.of(2026, 11, 20), List.of("Spring Boot"));
        nullRoleDetails.setRole(null);
        NetworkPost openComm = missionPost(10L, 2L, 60L, nullRoleDetails);
        NetworkPost variantRole = missionPost(11L, 2L, null, details("Kubernetes SRE", "Lyon", 3, 700, null, LocalDate.of(2026, 11, 20), List.of()));
        NetworkPost nullCity = missionPost(12L, 2L, null, details("Java", null, 3, 700, null, null, List.of("Java")));
        NetworkPost nullRemote = missionPost(13L, 2L, null, details("Java", "Lyon", null, 700, null, null, List.of("Java")));
        NetworkPost lowRateMax = missionPost(14L, 2L, null, details("Java", "Lyon", 3, 400, 500, null, List.of("Java")));
        NetworkPost lowRateMin = missionPost(15L, 2L, null, details("Java", "Lyon", 3, 500, null, null, List.of("Java")));
        NetworkPost nullRates = missionPost(16L, 2L, null, details("Java", "Lyon", 3, null, null, null, List.of("Java")));
        NetworkPost lateStart = missionPost(17L, 2L, null, details("Java", "Lyon", 3, 700, null, LocalDate.of(2027, 5, 1), List.of("Java")));

        when(postService.closedCommunities(READER)).thenReturn(Set.of(50L));
        when(posts.findTop500ByKindAndAuthorIdNotInOrderByCreatedAtDescIdDesc(eq(NetworkPostKind.MISSION), any()))
            .thenReturn(List.of(openComm, variantRole, nullCity, nullRemote, lowRateMax, lowRateMin, nullRates, lateStart));

        // 1. skill prefix "spr" + blank city (city.isEmpty()) + open community + hideTaken=false + bestFor with null missionMatches
        service.missions(READER, 0, new NetworkFeedService.MissionFilters("spr", "   ", null, null, null, false, 10L));
        // 2. skill alias variant "k8s" matched in role + city + remote + rate + startBy filters
        service.missions(READER, 0, new NetworkFeedService.MissionFilters("k8s", "Lyon", 2, 650, LocalDate.of(2026, 12, 1), false, null));
        // 3. no skill filter (skill=null), city/remote/rate/startBy filtering hits nullCity, nullRemote, lowRateMax, lowRateMin, nullRates, lateStart
        service.missions(READER, 0, new NetworkFeedService.MissionFilters("", "Lyon", 2, 650, LocalDate.of(2026, 12, 1), false, null));
        // 4. missionMatches with empty ids when matcher is wired, plus open community post
        NetworkMissionMatchService matcher = mock(NetworkMissionMatchService.class);
        service.setMissionMatches(matcher);
        assertThat(service.missionMatches(READER, 10L, List.of())).isEmpty();
        when(posts.findAllById(any())).thenReturn(List.of(openComm));
        when(matcher.scores(eq(10L), any())).thenReturn(Map.of(10L, new OfferMatchDto(80, List.of(), null, null, null)));
        assertThat(service.missionMatches(READER, 10L, List.of(10L))).containsKey(10L);

        // 5. trending filters closed community post and keeps open community post
        NetworkPost openTrend = post(2L, "open");
        openTrend.setCommunityId(60L);
        NetworkPost closedTrend = post(2L, "secret");
        closedTrend.setCommunityId(50L);
        when(postService.authorCards(any())).thenReturn(Map.of(2L, Optional.of(CARD)));
        when(posts.recentWithTags(any())).thenReturn(List.of(openTrend, closedTrend));
        assertThat(service.trending(READER)).containsExactly(new NetworkDtos.TrendingTag("open", 1));
    }

    private static NetworkPost missionPost(long id, long authorId, Long communityId, NetworkPostDetails details) {
        NetworkPost p = new NetworkPost();
        p.setId(id);
        p.setAuthorId(authorId);
        p.setCommunityId(communityId);
        p.setKind(NetworkPostKind.MISSION);
        p.setDetails(details);
        return p;
    }

    private static NetworkPostDetails details(String role, String city, Integer remoteDays, Integer rateMin, Integer rateMax,
                                              LocalDate start, List<String> stack) {
        return NetworkPostKinds.details(NetworkPostKind.MISSION, new NetworkDtos.PostDetails(
            role, rateMin, rateMax, city, remoteDays, start, null, stack));
    }
}
