package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.model.enums.NetworkRestrictionKind;
import dev.swirlit.indezy.repository.NetworkBookmarkRepository;
import dev.swirlit.indezy.model.NetworkFollowRequest;
import dev.swirlit.indezy.repository.NetworkCommentLikeRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkFollowRequestRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkIdeaVoteRepository;
import dev.swirlit.indezy.repository.NetworkLikeRepository;
import dev.swirlit.indezy.repository.NetworkPostDismissalRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.NetworkTagFollowRepository;
import dev.swirlit.indezy.service.FeatureFlagService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.swirlit.indezy.integration.RacedOnce.racedOnce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

/**
 * The network's toggles (a like, a saved post, a follow, a mute, a followed tag, a post set aside, a vote for an idea, a
 * conversation opened, a follow request approved) turned on twice at the same moment (a double click, two tabs): the
 * second, tried once more, finds the row the first created and keeps it once, rather than answering 409.
 */
@MockitoSpyBean(types = {NetworkLikeRepository.class, NetworkBookmarkRepository.class, NetworkCommentLikeRepository.class,
    NetworkFollowRepository.class, NetworkRestrictionRepository.class, NetworkTagFollowRepository.class, NetworkPostDismissalRepository.class,
    NetworkIdeaVoteRepository.class, NetworkConversationRepository.class})
class NetworkToggleRaceIntegrationTest extends TwoAccountsIntegrationTest {

    private static final Map<String, Object> ALL_SHOWN = Map.of("photo", true, "headline", true, "stack", true, "location", true,
        "availability", true, "languages", true, "remote", false);

    @Autowired
    private FeatureFlagService flags;

    @Autowired
    private NetworkLikeRepository likes;

    @Autowired
    private NetworkBookmarkRepository bookmarks;

    @Autowired
    private NetworkCommentLikeRepository commentLikes;

    @Autowired
    private NetworkFollowRepository follows;

    @Autowired
    private NetworkRestrictionRepository restrictions;

    @Autowired
    private NetworkTagFollowRepository tagFollows;

    @Autowired
    private NetworkPostDismissalRepository dismissals;

    @Autowired
    private NetworkIdeaVoteRepository ideaVotes;

    @Autowired
    private NetworkConversationRepository conversations;

    @Autowired
    private NetworkFollowRequestRepository followRequests;

    @Autowired
    private NetworkMemberRepository members;

    private String aliceHandle;
    private String bobHandle;
    private Object post;

    @BeforeEach
    void joinTheNetworkAndPost() {
        flags.set(FeatureFlag.SOCIAL_NETWORK, true);
        aliceHandle = join(alice);
        bobHandle = join(bob);
        post = call(alice, HttpMethod.POST, "/network/posts", Map.of("text", "Qui passe à Devoxx ?"), Map.class).getBody().get("id");
    }

    @AfterEach
    void reopenTheNetwork() {
        flags.set(FeatureFlag.SOCIAL_NETWORK, true);
    }

    private String join(Account account) {
        String handle = "member_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        call(account, HttpMethod.PUT, "/network/membership", Map.of("handle", handle, "fields", ALL_SHOWN), Map.class);
        return handle;
    }

    /** Bob's request, sent twice: the second after the first, its lookup answering there is none, as if they raced. */
    private ResponseEntity<Map> twice(HttpMethod method, String path, Runnable race) {
        call(bob, method, path, null, Map.class);
        race.run();
        return call(bob, method, path, null, Map.class);
    }

    @Test
    void likesAPostOnce() {
        ResponseEntity<Map> liked = twice(HttpMethod.PUT, "/network/posts/" + post + "/like?reaction=BRAVO",
            () -> racedOnce(likes).findByPostIdAndUserId(any(), any()));

        assertThat(liked.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(liked.getBody()).containsEntry("likes", 1).containsEntry("liked", true).containsEntry("myReaction", "BRAVO");
    }

    @Test
    void savesAPostOnce() {
        ResponseEntity<Map> saved = twice(HttpMethod.PUT, "/network/posts/" + post + "/bookmark",
            () -> racedOnce(bookmarks).findByUserIdAndPostId(any(), any()));

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(saved.getBody()).containsEntry("bookmarked", true);
        assertThat(bookmarks.countByPostId(((Number) post).longValue())).isEqualTo(1);
    }

    @Test
    void likesACommentOnce() {
        Object comment = call(alice, HttpMethod.POST, "/network/posts/" + post + "/comments", Map.of("text", "Moi !"), Map.class).getBody()
            .get("id");

        ResponseEntity<Map> liked = twice(HttpMethod.PUT, "/network/comments/" + comment + "/like",
            () -> racedOnce(commentLikes).findByCommentIdAndUserId(any(), any()));

        assertThat(liked.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(liked.getBody()).containsEntry("likes", 1).containsEntry("liked", true);
    }

    @Test
    void followsAMemberOnce() {
        ResponseEntity<Map> followed = twice(HttpMethod.PUT, "/network/members/" + aliceHandle + "/follow",
            () -> racedOnce(follows).findByFollowerIdAndFollowedId(any(), any()));

        assertThat(followed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(followed.getBody()).containsEntry("followed", true).containsEntry("followers", 1);
    }

    @Test
    void mutesAMemberOnce() {
        ResponseEntity<Map> muted = twice(HttpMethod.PUT, "/network/members/" + aliceHandle + "/mute",
            () -> racedOnce(restrictions).findByOwnerIdAndTargetIdAndKind(any(), any(), eq(NetworkRestrictionKind.MUTE)));

        assertThat(muted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(muted.getBody()).containsEntry("muted", true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void followsATagOnce() {
        String tag = "kafka" + UUID.randomUUID().toString().replace("-", "").substring(0, 6);

        ResponseEntity<List> first = call(bob, HttpMethod.PUT, "/network/tags/" + tag + "/follow", null, List.class);
        racedOnce(tagFollows).findByUserIdAndTag(any(), any());
        ResponseEntity<List> followed = call(bob, HttpMethod.PUT, "/network/tags/" + tag + "/follow", null, List.class);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(followed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<String>) followed.getBody()).containsOnlyOnce(tag);
    }

    @Test
    void setsAPostAsideOnce() {
        call(bob, HttpMethod.PUT, "/network/posts/" + post + "/not-interested", null, String.class);
        racedOnce(dismissals).findByUserIdAndPostId(any(), any());

        assertThat(call(bob, HttpMethod.PUT, "/network/posts/" + post + "/not-interested", null, String.class).getStatusCode().is2xxSuccessful())
            .isTrue();
        assertThat(dismissals.findAll()).filteredOn(dismissal -> dismissal.getPostId().equals(((Number) post).longValue())).hasSize(1);
    }

    @Test
    void votesForAnIdeaOnce() {
        Object idea = call(alice, HttpMethod.POST, "/network/ideas", Map.of("title", "Un mode sombre pour le fil"), Map.class).getBody().get("id");

        ResponseEntity<Map> voted = twice(HttpMethod.PUT, "/network/ideas/" + idea + "/vote",
            () -> racedOnce(ideaVotes).findByIdeaIdAndUserId(any(), any()));

        assertThat(voted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(voted.getBody()).containsEntry("voted", true);
        assertThat(ideaVotes.findByIdeaId(((Number) idea).longValue())).filteredOn(vote -> !vote.getUserId().equals(alice.freelanceId()))
            .hasSizeLessThanOrEqualTo(1);
    }

    @Test
    void opensAConversationOnce() {
        call(bob, HttpMethod.PUT, "/network/members/" + aliceHandle + "/follow", null, Map.class);
        Object opened = call(bob, HttpMethod.POST, "/network/conversations", Map.of("handle", aliceHandle), Map.class).getBody().get("id");
        racedOnce(conversations).findByPairKey(any());

        ResponseEntity<Map> again = call(bob, HttpMethod.POST, "/network/conversations", Map.of("handle", aliceHandle), Map.class);

        assertThat(again.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(again.getBody()).containsEntry("id", opened);
    }

    @Test
    void approvesAFollowRequestOnce() {
        // Bob follows Alice, who turns private; a request of his, still waiting, is approved as another approval lands.
        call(bob, HttpMethod.PUT, "/network/members/" + aliceHandle + "/follow", null, Map.class);
        call(alice, HttpMethod.PUT, "/network/membership/private?private=true", null, Map.class);
        NetworkFollowRequest request = new NetworkFollowRequest();
        Long bobId = members.findByHandle(bobHandle).orElseThrow().getUserId();
        Long aliceId = members.findByHandle(aliceHandle).orElseThrow().getUserId();
        request.setRequesterId(bobId);
        request.setMemberId(aliceId);
        followRequests.save(request);
        racedOnce(follows).findByFollowerIdAndFollowedId(any(), any());

        ResponseEntity<List> approved = call(alice, HttpMethod.PUT, "/network/follow-requests/" + bobHandle, null, List.class);

        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(approved.getBody()).isEmpty();
        assertThat(follows.findByFollowerId(bobId)).singleElement().satisfies(follow -> assertThat(follow.getFollowedId()).isEqualTo(aliceId));
    }
}
