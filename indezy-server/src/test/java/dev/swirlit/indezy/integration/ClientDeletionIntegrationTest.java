package dev.swirlit.indezy.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A client a mission depends on, as its client or as its ESN, is not deleted (its missions would go with it): one by
 * one it is refused, in bulk it is kept; once its missions are gone, it goes.
 */
class ClientDeletionIntegrationTest extends TwoAccountsIntegrationTest {

    @Test
    void keepsAClientAMissionDependsOnAsClientOrAsEsnUntilItsMissionsAreGone() {
        long esn = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Alten", "city", "Paris", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "status", "WON",
            "clientId", aliceClientId, "middlemanId", esn, "startDate", "2026-09-01", "durationInMonths", 6), Map.class));

        for (long client : List.of(aliceClientId, esn)) {
            ResponseEntity<Map> refused = call(alice, HttpMethod.DELETE, "/clients/" + client, null, Map.class);
            assertThat(refused.getStatusCode()).as("client %d", client).isEqualTo(HttpStatus.CONFLICT);
        }
        assertThat(call(alice, HttpMethod.POST, "/clients/bulk-delete", Map.of("ids", List.of(aliceClientId, esn)), Map.class).getBody())
            .containsEntry("deleted", 0).containsEntry("kept", 2);
        assertThat(call(alice, HttpMethod.GET, "/projects/" + project, null, String.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Its mission deleted, the ESN goes.
        assertThat(call(alice, HttpMethod.DELETE, "/projects/" + project, null, String.class).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(call(alice, HttpMethod.DELETE, "/clients/" + esn, null, String.class).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(call(alice, HttpMethod.GET, "/clients/" + esn, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
