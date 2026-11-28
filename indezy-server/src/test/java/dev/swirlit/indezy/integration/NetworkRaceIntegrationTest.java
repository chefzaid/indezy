package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.repository.NetworkMeetupAttendeeRepository;
import dev.swirlit.indezy.repository.NetworkMessageReactionRepository;
import dev.swirlit.indezy.repository.NetworkPageViewRepository;
import dev.swirlit.indezy.repository.NetworkPollVoteRepository;
import dev.swirlit.indezy.service.FeatureFlagService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.swirlit.indezy.integration.RacedOnce.racedOnce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

/**
 * A member's view of a page, vote, reaction or answer to an event whose row another of their requests created at the
 * same moment (a double click, two tabs): tried once more, it lands on the row there, kept once.
 */
@MockitoSpyBean(types = {NetworkPageViewRepository.class, NetworkPollVoteRepository.class, NetworkMessageReactionRepository.class,
    NetworkMeetupAttendeeRepository.class, dev.swirlit.indezy.repository.NetworkMemberRepository.class})
class NetworkRaceIntegrationTest extends TwoAccountsIntegrationTest {

    private static final Map<String, Object> ALL_SHOWN = Map.of("photo", true, "headline", true, "stack", true, "location", true,
        "availability", true, "languages", true, "remote", false);

    @Autowired
    private FeatureFlagService flags;

    @Autowired
    private NetworkPageViewRepository views;

    @Autowired
    private NetworkPollVoteRepository votes;

    @Autowired
    private NetworkMessageReactionRepository reactions;

    @Autowired
    private NetworkMeetupAttendeeRepository attendees;

    private String aliceHandle;
    private String bobHandle;

    @BeforeEach
    void joinTheNetwork() {
        flags.set(FeatureFlag.SOCIAL_NETWORK, true);
        aliceHandle = join(alice);
        bobHandle = join(bob);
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

    @Test
    void countsAViewOfThePageOnce() {
        call(alice, HttpMethod.POST, "/network/members/" + bobHandle + "/views", null, String.class);
        long before = views.count();
        racedOnce(views).findByViewerIdAndMemberIdAndViewedOn(any(), any(), any());

        assertThat(call(alice, HttpMethod.POST, "/network/members/" + bobHandle + "/views", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(views.count()).isEqualTo(before);
    }

    @Test
    @SuppressWarnings("unchecked")
    void countsAVoteOnce() {
        Object poll = call(alice, HttpMethod.POST, "/network/posts", Map.of("text", "Quel IDE ?", "kind", "POLL",
            "poll", Map.of("choices", List.of("IntelliJ", "VS Code"), "days", 3)), Map.class).getBody().get("id");
        call(bob, HttpMethod.PUT, "/network/posts/" + poll + "/vote?choice=0", null, Map.class);
        racedOnce(votes).findByPostIdAndUserId(any(), any());

        ResponseEntity<Map> voted = call(bob, HttpMethod.PUT, "/network/posts/" + poll + "/vote?choice=1", null, Map.class);

        assertThat(voted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((Map<String, Object>) voted.getBody().get("poll")).containsEntry("myChoice", 1).containsEntry("total", 1);
    }

    @Test
    void keepsAReactionOnce() {
        call(bob, HttpMethod.PUT, "/network/members/" + aliceHandle + "/follow", null, Map.class);
        Object conversation = call(alice, HttpMethod.POST, "/network/conversations", Map.of("handle", bobHandle), Map.class).getBody().get("id");
        Object message = call(alice, HttpMethod.POST, "/network/conversations/" + conversation + "/messages", Map.of("text", "Bonjour"),
            Map.class).getBody().get("id");
        call(bob, HttpMethod.PUT, "/network/messages/" + message + "/reaction?reaction=LIKE", null, Map.class);
        racedOnce(reactions).findByMessageIdAndUserId(any(), any());

        assertThat(call(bob, HttpMethod.PUT, "/network/messages/" + message + "/reaction?reaction=BRAVO", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        assertThat(reactions.findByMessageIdIn(List.of(((Number) message).longValue()))).singleElement()
            .satisfies(reaction -> assertThat(reaction.getReaction()).hasToString("BRAVO"));
    }

    @Test
    void keepsAnAnswerToAnEventOnce() {
        Map<String, Object> event = Map.of("title", "Apéro Kafka", "startsAt", LocalDateTime.now(ZoneId.of("Europe/Paris")).plusHours(10)
            .truncatedTo(ChronoUnit.MINUTES).toString(), "online", false, "place", "Le Comptoir, Lyon", "tags", List.of());
        Object meetup = call(alice, HttpMethod.POST, "/network/events", event, Map.class).getBody().get("id");
        call(bob, HttpMethod.PUT, "/network/events/" + meetup + "/attendance?status=INTERESTED", null, Map.class);
        racedOnce(attendees).findByMeetupIdAndUserId(any(), any());

        ResponseEntity<Map> answered = call(bob, HttpMethod.PUT, "/network/events/" + meetup + "/attendance?status=GOING", null, Map.class);

        assertThat(answered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(answered.getBody()).containsEntry("going", 2).containsEntry("mine", "GOING");
    }

    @Autowired
    private dev.swirlit.indezy.repository.NetworkMemberRepository members;

    @Test
    void tellsAMemberTakingAHandleTakenAtTheSameMomentThatItIsTaken() {
        Account carol = register("carol");
        racedOnce(members).findByHandle(aliceHandle);

        ResponseEntity<Map> joined = call(carol, HttpMethod.PUT, "/network/membership", Map.of("handle", aliceHandle, "fields", ALL_SHOWN), Map.class);

        assertThat(joined.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(joined.getBody()).containsEntry("message", "The handle @" + aliceHandle + " is already taken");
    }
}

