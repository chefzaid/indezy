package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.service.FeatureFlagService;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The network's lists read their members' cards, posts and counts in batches: what Alice's feed, members, followers,
 * notifications, search and suggestions cost stays about the same with five members following her and posting, or fifteen.
 */
class NetworkQueryCountIntegrationTest extends TwoAccountsIntegrationTest {

    private static final Map<String, Object> ALL_SHOWN = Map.of("photo", true, "headline", true, "stack", true, "location", true,
        "availability", true, "languages", true, "remote", false);

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private FeatureFlagService flags;

    @AfterEach
    void reopenTheNetwork() {
        flags.set(FeatureFlag.SOCIAL_NETWORK, true);
    }

    private long statementsFor(Runnable request) {
        return QueryCounts.statementsFor(entityManagerFactory, jdbcTemplate, request);
    }

    private String join(Account account) {
        String handle = "member_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        call(account, HttpMethod.PUT, "/network/membership", Map.of("handle", handle, "fields", ALL_SHOWN), Map.class);
        return handle;
    }

    /**
     * Members who join, follow Alice, view her page, post about Kafka naming her (a post Alice saves), like and comment her post, write to her, join her
     * community and post in it, answer her event, and take the mission she passed on, telling her.
     */
    /** A member each new one follows too, and Alice follows each new one: their mutual follows grow. */
    private String carol;

    private void members(int count, String alice, Object post, String community, Object event, Object idea, Object mission) {
        for (int index = 0; index < count; index++) {
            Account member = register("member" + UUID.randomUUID().toString().substring(0, 6));
            String joined = join(member);
            call(member, HttpMethod.PUT, "/network/members/" + alice + "/follow", null, Map.class);
            call(member, HttpMethod.PUT, "/network/members/" + carol + "/follow", null, Map.class);
            call(this.alice, HttpMethod.PUT, "/network/members/" + joined + "/follow", null, Map.class);
            call(member, HttpMethod.POST, "/network/members/" + alice + "/views", null, String.class);
            Object theirs = call(member, HttpMethod.POST, "/network/posts", Map.of("text", "Retour d'expérience Kafka avec @" + alice + " #kafka #retex" + index),
                Map.class).getBody().get("id");
            call(this.alice, HttpMethod.PUT, "/network/posts/" + theirs + "/bookmark", null, Map.class);
            call(member, HttpMethod.PUT, "/network/posts/" + post + "/like", null, Map.class);
            call(member, HttpMethod.POST, "/network/posts/" + post + "/comments", Map.of("text", "Moi, depuis 2019 " + index), Map.class);
            Object conversation = call(member, HttpMethod.POST, "/network/conversations", Map.of("handle", alice), Map.class).getBody().get("id");
            call(member, HttpMethod.POST, "/network/conversations/" + conversation + "/messages", Map.of("text", "Bonjour Alice"), Map.class);
            call(member, HttpMethod.PUT, "/network/communities/" + community + "/membership", null, Map.class);
            call(member, HttpMethod.POST, "/network/communities/" + community + "/posts", Map.of("text", "Hello " + index), Map.class);
            call(member, HttpMethod.PUT, "/network/events/" + event + "/attendance?status=GOING", null, Map.class);
            call(member, HttpMethod.POST, "/network/ideas", Map.of("title", "Idée " + UUID.randomUUID(), "description", "Pour tous"), Map.class);
            call(member, HttpMethod.PUT, "/network/ideas/" + idea + "/vote", null, Map.class);
            call(member, HttpMethod.POST, "/network/posts/" + mission + "/pipeline?named=true", null, Map.class);
            assertThat(call(this.alice, HttpMethod.POST, "/network/drafts", Map.of("text", "Brouillon " + index), Map.class).getStatusCode()
                .is2xxSuccessful()).isTrue();
            // Every other time, a member whose card is private, whom Alice asks to follow.
            if (index % 2 == 0) {
                Account reserved = register("private" + UUID.randomUUID().toString().substring(0, 6));
                String handle = join(reserved);
                call(reserved, HttpMethod.PUT, "/network/membership/private?private=true", null, Map.class);
                call(this.alice, HttpMethod.PUT, "/network/members/" + handle + "/follow", null, Map.class);
            }
        }
    }

    @Test
    void costsTheSameQueriesWithFiveOrFifteenMembers() {
        flags.set(FeatureFlag.SOCIAL_NETWORK, true);
        String alice = join(this.alice);
        carol = join(register("carol" + UUID.randomUUID().toString().substring(0, 6)));
        Object post = call(this.alice, HttpMethod.POST, "/network/posts", Map.of("text", "Qui travaille avec Kafka ? #kafka"), Map.class)
            .getBody().get("id");
        String community = (String) call(this.alice, HttpMethod.POST, "/network/communities", Map.of("name", "Kafka " + UUID.randomUUID(),
            "description", "Les fans"), Map.class).getBody().get("slug");
        Map<String, Object> meetup = Map.of("title", "Apéro Kafka", "startsAt", java.time.LocalDateTime.now(java.time.ZoneId.of("Europe/Paris"))
            .plusDays(3).truncatedTo(java.time.temporal.ChronoUnit.MINUTES).toString(), "online", false, "place", "Lyon", "tags", List.of("kafka"));
        Object event = call(this.alice, HttpMethod.POST, "/network/events", meetup, Map.class).getBody().get("id");
        Object idea = call(this.alice, HttpMethod.POST, "/network/ideas", Map.of("title", "Export " + UUID.randomUUID(), "description", "CSV"),
            Map.class).getBody().get("id");
        Object mission = call(this.alice, HttpMethod.POST, "/network/posts", Map.of("text", "Je ne peux pas la prendre", "kind", "MISSION",
            "details", Map.of("role", "Lead Kafka", "rateMin", 600, "rateMax", 700, "city", "Lyon")), Map.class).getBody().get("id");
        List<String> paths = List.of("/network/ideas", "/network/feed/missions", "/network/members/" + alice + "/page",
            "/network/members/" + alice + "/recommendations", "/network/follow-requests", "/network/esn-scorecards",
            "/network/conversations", "/network/conversations/unread", "/network/communities", "/network/communities/" + community + "/members",
            "/network/communities/" + community + "/posts", "/network/events", "/network/events/" + event + "/attendees",
            "/network/conversations/requests", "/network/tags/trending", "/network/bookmarks", "/network/mentions",
"/network/feed", "/network/feed/for-you", "/network/members", "/network/members/" + alice + "/followers", "/network/members/" + alice + "/following",
            "/network/members/" + alice + "/posts", "/network/notifications", "/network/search/members?q=member", "/network/search/posts?q=kafka",
            "/network/tags/kafka", "/network/suggestions", "/network/activity", "/network/page-views", "/network/posts/" + mission + "/takers",
            "/network/posts/" + post + "/comments", "/network/posts/" + post + "/likes", "/network/posts/" + post, "/network/drafts",
            "/network/follow-requests/sent", "/network/members/" + carol + "/mutual", "/network/members/" + carol + "/page",
            "/network/conversations/search?q=bonjour", "/network/feed/newer?since=2020-01-01T00:00:00", "/network/restrictions",
            "/network/feed/missions/matches?ids=" + mission, "/network/notifications/unread", "/network/membership/about", "/network/benchmark/skills",
            "/network/benchmark?skill=Java",
            "/network/companies", "/network/companies/leaderboards", "/network/companies/watchlist",
            "/network/reviews/nudges", "/network/events/" + event + "/comments",
            // The global search, as one types: its members and posts found in the network.
            "/search?q=member", "/search?q=kafka");
        members(5, alice, post, community, event, idea, mission);
        // Each path read as a page reads it: a refusal would count nothing.
        paths.forEach(path -> assertThat(call(this.alice, HttpMethod.GET, path, null, String.class).getStatusCode().is2xxSuccessful()).as(path).isTrue());
        assertThat(call(this.alice, HttpMethod.GET, "/network/follow-requests/sent", null, List.class).getBody()).hasSize(3);
        assertThat(call(this.alice, HttpMethod.GET, "/network/drafts", null, List.class).getBody()).hasSize(5);
        assertThat(call(this.alice, HttpMethod.GET, "/network/members/" + carol + "/mutual", null, Map.class).getBody()).containsEntry("count", 5);
        // The global search finds the members and the post it counts the queries of.
        assertThat((List<?>) call(this.alice, HttpMethod.GET, "/search?q=member", null, Map.class).getBody().get("members")).isNotEmpty();
        assertThat((List<?>) call(this.alice, HttpMethod.GET, "/search?q=kafka", null, Map.class).getBody().get("posts")).isNotEmpty();
        Map<String, Long> five = new LinkedHashMap<>();
        paths.forEach(path -> five.put(path, statementsFor(() -> call(this.alice, HttpMethod.GET, path, null, String.class))));
        members(10, alice, post, community, event, idea, mission);
        paths.forEach(path -> assertThat(statementsFor(() -> call(this.alice, HttpMethod.GET, path, null, String.class)))
            .as(path).isLessThanOrEqualTo(five.get(path) + 2));

        // Passing a mission on goes through every member's card for those it suits: read together, whatever their number.
        Map<String, Object> cobol = Map.of("text", "Mission Cobol", "kind", "MISSION", "details", Map.of("role", "Dev Cobol", "stack", List.of("Cobol")));
        Account passer = register("passer" + UUID.randomUUID().toString().substring(0, 6));
        join(passer);
        long withFifteen = statementsFor(() -> assertThat(call(passer, HttpMethod.POST, "/network/posts", cobol, Map.class).getStatusCode()
            .is2xxSuccessful()).isTrue());
        members(10, alice, post, community, event, idea, mission);
        // Another text: the same one again is taken for a repeat and tells no one.
        Map<String, Object> again = Map.of("text", "Mission Cobol à Lyon", "kind", "MISSION", "details", Map.of("role", "Dev Cobol", "stack", List.of("Cobol")));
        assertThat(statementsFor(() -> assertThat(call(passer, HttpMethod.POST, "/network/posts", again, Map.class).getStatusCode()
            .is2xxSuccessful()).isTrue())).as("a mission passed on").isLessThanOrEqualTo(withFifteen + 2);
    }
}
