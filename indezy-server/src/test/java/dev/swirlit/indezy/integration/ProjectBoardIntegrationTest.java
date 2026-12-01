package dev.swirlit.indezy.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Kanban board's own actions over HTTP: Alice lists a client's opportunities, pins one at the top of its column,
 * renames a skill tag on all of them and orders a column by hand; Bob reaches none of it, and an order he sends with her
 * opportunities in it changes nothing.
 */
class ProjectBoardIntegrationTest extends TwoAccountsIntegrationTest {

    private long project(String role, String stack) {
        return idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", role, "dailyRate", 600, "status", "CONTACT", "clientId", aliceClientId,
            "techStack", stack), Map.class));
    }

    @SuppressWarnings("unchecked")
    private List<Object> column(Account account, long freelanceId) {
        Map<String, Object> board = call(account, HttpMethod.GET, "/projects/kanban/" + freelanceId, null, Map.class).getBody();
        return ((List<Map<String, Object>>) ((Map<String, Object>) board.get("columns")).get("CONTACT")).stream()
            .map(card -> (Object) ((Number) card.get("projectId")).longValue()).toList();
    }

    @Test
    void listsPinsRenamesAndOrdersTheOpportunitiesOfTheBoard() {
        long first = project("Lead Java", "Java, Kafka");
        long second = project("Dev Java", "java, Spring");
        long third = project("Data", "Python");

        assertThat(call(alice, HttpMethod.GET, "/projects/by-client/" + aliceClientId, null, List.class).getBody()).hasSize(3);
        assertThat(call(bob, HttpMethod.GET, "/projects/by-client/" + aliceClientId, null, String.class).getStatusCode().is4xxClientError()).isTrue();

        assertThat(call(alice, HttpMethod.PATCH, "/projects/" + second + "/favorite", null, Map.class).getBody()).containsEntry("isFavorite", true);
        assertThat(call(alice, HttpMethod.PATCH, "/projects/" + second + "/favorite", null, Map.class).getBody()).containsEntry("isFavorite", false);
        assertThat(call(bob, HttpMethod.PATCH, "/projects/" + second + "/favorite", null, String.class).getStatusCode().is4xxClientError()).isTrue();

        // Java, whatever its case, renamed on the two opportunities naming it.
        assertThat(call(alice, HttpMethod.PUT, "/projects/by-freelance/" + alice.freelanceId() + "/tags/rename", Map.of("from", "Java", "to", "Java 21"),
            Integer.class).getBody()).isEqualTo(2);
        assertThat(call(alice, HttpMethod.GET, "/projects/" + first, null, Map.class).getBody().get("techStack").toString()).contains("Java 21");
        assertThat(call(alice, HttpMethod.PUT, "/projects/by-freelance/" + alice.freelanceId() + "/tags/rename", Map.of("from", " ", "to", "Go"),
            String.class).getStatusCode().is4xxClientError()).isTrue();

        assertThat(call(alice, HttpMethod.PUT, "/projects/kanban/" + alice.freelanceId() + "/reorder", List.of(third, first, second), String.class)
            .getStatusCode().value()).isEqualTo(204);
        assertThat(column(alice, alice.freelanceId())).containsExactly(third, first, second);
        // Bob's own board's order, sent with her opportunities: hers stay as they were.
        assertThat(call(bob, HttpMethod.PUT, "/projects/kanban/" + bob.freelanceId() + "/reorder", List.of(second, first, third), String.class)
            .getStatusCode().value()).isEqualTo(204);
        assertThat(column(alice, alice.freelanceId())).containsExactly(third, first, second);
        assertThat(call(bob, HttpMethod.PUT, "/projects/kanban/" + alice.freelanceId() + "/reorder", List.of(first), String.class)
            .getStatusCode().is4xxClientError()).isTrue();
        // An empty place in the order is passed over; an order longer than a column holds is refused, the column as it was.
        assertThat(call(alice, HttpMethod.PUT, "/projects/kanban/" + alice.freelanceId() + "/reorder",
            java.util.Arrays.asList(first, null, second, third), String.class).getStatusCode().value()).isEqualTo(204);
        assertThat(column(alice, alice.freelanceId())).containsExactly(first, second, third);
        List<Long> tooMany = new java.util.ArrayList<>(java.util.stream.LongStream.rangeClosed(1, dev.swirlit.indezy.service.ProjectService.KANBAN_REORDER_MAX)
            .map(id -> id + 1_000_000).boxed().toList());
        tooMany.add(0, third);
        assertThat(call(alice, HttpMethod.PUT, "/projects/kanban/" + alice.freelanceId() + "/reorder", tooMany, String.class)
            .getStatusCode().value()).isEqualTo(400);
        assertThat(column(alice, alice.freelanceId())).containsExactly(first, second, third);
    
        // A company's list holds the opportunities it is the intermediary of too, as its page shows them.
        long esn = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "ESN Alpha", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Via l'ESN", "dailyRate", 600, "status", "CONTACT", "clientId", aliceClientId,
            "middlemanId", esn), Map.class));
        assertThat(call(alice, HttpMethod.GET, "/projects/by-client/" + esn, null, List.class).getBody()).hasSize(1);
        assertThat(call(alice, HttpMethod.GET, "/projects/by-client/" + aliceClientId, null, List.class).getBody()).hasSize(4);
    }
}
