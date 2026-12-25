package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkMessageDtos;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkIdea;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.model.enums.NetworkIdeaStatus;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkSearchServiceTest {

    @Mock
    private FeatureFlagService flags;
    @Mock
    private NetworkService network;
    @Mock
    private NetworkPostService posts;
    @Mock
    private NetworkMemberRepository members;
    @Mock
    private NetworkPostRepository postRepository;
    @Mock
    private NetworkRestrictionRepository restrictions;
    @Mock
    private NetworkFollowService follows;
    @Mock
    private NetworkMessageService messages;
    @Mock
    private NetworkCommunityRepository communityRepo;
    @Mock
    private NetworkMeetupRepository meetupRepo;
    @Mock
    private NetworkIdeaRepository ideaRepo;

    private NetworkSearchService service;

    @BeforeEach
    void setUp() {
        service = new NetworkSearchService(flags, network, posts, members, postRepository, restrictions, follows, messages);
    }

    @Test
    void returnsNothingWhenUnauthenticatedFeatureOffOrNotMember() {
        assertThat(service.search(null, List.of("java"), 5)).isEqualTo(NetworkSearchService.Found.NOTHING);

        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(false);
        assertThat(service.search(1L, List.of("java"), 5)).isEqualTo(NetworkSearchService.Found.NOTHING);

        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(true);
        when(members.findByUserId(1L)).thenReturn(Optional.empty());
        assertThat(service.search(1L, List.of("java"), 5)).isEqualTo(NetworkSearchService.Found.NOTHING);
    }

    @Test
    void searchesMembersPostsMessagesCommunitiesEventsAndIdeasWithPrivacyFilters() {
        NetworkMember me = member(1L, 1L);
        NetworkMember alice = member(2L, 2L);
        NetworkMember bob = member(3L, 3L);
        NetworkMember blocked = member(4L, 4L);

        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(true);
        when(members.findByUserId(1L)).thenReturn(Optional.of(me));
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(4L));
        when(follows.locked(1L)).thenReturn(Set.of(5L));
        when(posts.closedCommunities(1L)).thenReturn(Set.of(50L));
        when(members.findByActiveTrue()).thenReturn(List.of(me, alice, bob, blocked));

        NetworkDtos.MemberCard aliceCard = new NetworkDtos.MemberCard("alice_j", "Alice", "Java", null, "Architect",
            List.of("Spring"), "Paris", true, null, null, List.of(), false);
        NetworkDtos.MemberCard bobCard = new NetworkDtos.MemberCard("bob_k", "Bob", "Martin", null, "Java Lead",
            List.of("Kafka"), "Lyon", false, null, null, List.of(), false);
        when(network.liveCards(anyList())).thenReturn(Map.of(2L, aliceCard, 3L, bobCard));

        NetworkPost pOk = post(10L, 2L, null, "Java 25 release notes");
        NetworkPost pLocked = post(11L, 5L, null, "Java locked");
        NetworkPost pClosed = post(12L, 2L, 50L, "Java closed community");
        NetworkPost pOpenComm = post(13L, 3L, 60L, "Java open community");
        NetworkPost pNoMatch = post(14L, 2L, null, "Python only");
        when(postRepository.findAllByOrderByCreatedAtDescIdDesc(any())).thenReturn(List.of(pOk, pLocked, pClosed, pOpenComm, pNoMatch));
        when(posts.authorCards(anyList())).thenReturn(Map.of(2L, Optional.of(aliceCard), 3L, Optional.empty()));

        NetworkMessageDtos.Found dmHit = new NetworkMessageDtos.Found(70L, "Direct", aliceCard, 700L, false, "Java DM",
            LocalDateTime.of(2026, 6, 1, 10, 0));
        NetworkMessageDtos.Found groupHit = new NetworkMessageDtos.Found(71L, "Group", null, 701L, true, "Java group",
            LocalDateTime.of(2026, 6, 1, 11, 0));
        when(messages.searchAll(1L, List.of("java"), 5)).thenReturn(List.of(dmHit, groupHit));

        // Without extended repositories -> communities/events/ideas empty
        NetworkSearchService.Found base = service.search(1L, List.of("java"), 5);
        assertThat(base.members()).hasSize(2);
        assertThat(base.posts()).hasSize(1);
        assertThat(base.messages()).hasSize(2);
        assertThat(base.communities()).isEmpty();
        assertThat(base.events()).isEmpty();
        assertThat(base.ideas()).isEmpty();

        // With extended repositories
        service.setExtendedRepositories(communityRepo, meetupRepo, ideaRepo);

        NetworkCommunity cOpen = new NetworkCommunity();
        cOpen.setId(60L);
        cOpen.setSlug("java-club");
        cOpen.setName("Java Club");
        cOpen.setDescription("French Java devs");
        NetworkCommunity cClosed = new NetworkCommunity();
        cClosed.setId(50L);
        cClosed.setSlug("closed-java");
        cClosed.setName("Java Secret");
        NetworkCommunity cOther = new NetworkCommunity();
        cOther.setId(61L);
        cOther.setSlug("rust");
        cOther.setName("Rust");
        when(communityRepo.findAllByOrderByNameAsc()).thenReturn(List.of(cOpen, cClosed, cOther));

        NetworkMeetup mOk = new NetworkMeetup();
        mOk.setId(80L);
        mOk.setTitle("Java Paris");
        mOk.setPlace("Paris");
        mOk.setStartsAt(LocalDateTime.of(2026, 7, 1, 18, 0));
        NetworkMeetup mNoPlace = new NetworkMeetup();
        mNoPlace.setId(81L);
        mNoPlace.setTitle("Java Online");
        mNoPlace.setStartsAt(LocalDateTime.of(2026, 7, 2, 18, 0));
        NetworkMeetup mNoDate = new NetworkMeetup();
        mNoDate.setId(82L);
        mNoDate.setTitle("Java TBD");
        NetworkMeetup mCancelled = new NetworkMeetup();
        mCancelled.setId(83L);
        mCancelled.setTitle("Java Cancelled");
        mCancelled.setCancelled(true);
        when(meetupRepo.findTop1000ByStartsAtAfterOrderByStartsAtAscIdAsc(any()))
            .thenReturn(List.of(mOk, mNoPlace, mNoDate, mCancelled));

        NetworkIdea iOk = new NetworkIdea();
        iOk.setId(90L);
        iOk.setTitle("Java SDK");
        iOk.setStatus(NetworkIdeaStatus.PLANNED);
        NetworkIdea iNullStatus = new NetworkIdea();
        iNullStatus.setId(91L);
        iNullStatus.setTitle("Java CLI");
        when(ideaRepo.findTop2000ByStatusNotOrderByCreatedAtDescIdDesc(NetworkIdeaStatus.MERGED))
            .thenReturn(List.of(iOk, iNullStatus));

        NetworkSearchService.Found full = service.search(1L, List.of("java"), 5);
        assertThat(full.communities()).hasSize(1);
        assertThat(full.events()).hasSize(3);
        assertThat(full.ideas()).hasSize(2);
    }

    private static NetworkMember member(long id, long userId) {
        NetworkMember m = new NetworkMember();
        m.setId(id);
        m.setUserId(userId);
        return m;
    }

    private static NetworkPost post(long id, long authorId, Long communityId, String text) {
        NetworkPost p = new NetworkPost();
        p.setId(id);
        p.setAuthorId(authorId);
        p.setCommunityId(communityId);
        p.setText(text);
        return p;
    }
}
