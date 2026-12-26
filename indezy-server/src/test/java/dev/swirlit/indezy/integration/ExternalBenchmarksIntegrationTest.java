package dev.swirlit.indezy.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end HTTP checks for External Public Benchmarks (deep links, private Glassdoor snapshot, tenant isolation). */
class ExternalBenchmarksIntegrationTest extends TwoAccountsIntegrationTest {

    @Test
    @SuppressWarnings("unchecked")
    void readsDeepLinksSavesUpdatesAndDeletesPrivateGlassdoorSnapshot() {
        String path = "/clients/" + aliceClientId + "/external-benchmarks";

        // Alice reads deep links; Bob cannot access Alice's client
        Map<String, Object> initial = call(alice, HttpMethod.GET, path, null, Map.class).getBody();
        assertThat((List<Map<String, Object>>) initial.get("links"))
            .extracting(l -> l.get("code"))
            .contains("GLASSDOOR", "WTTJ", "PAPPERS", "ANNUAIRE");
        assertThat(initial.get("snapshot")).isNull();
        assertThat(call(bob, HttpMethod.GET, path, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Save private Glassdoor snapshot
        Map<String, Object> req = Map.of(
            "source", "GLASSDOOR",
            "overallRating", 3.9,
            "cultureRating", 4.1,
            "workLifeRating", 3.8,
            "managementRating", 3.5,
            "compensationRating", 4.0,
            "recommendPercent", 76,
            "ceoApprovalPercent", 84,
            "reviewCount", 420,
            "sourceUrl", "https://www.glassdoor.fr/Avis/Client-Avis-E12345.htm"
        );
        Map<String, Object> saved = call(alice, HttpMethod.PUT, path + "/snapshot", req, Map.class).getBody();
        assertThat((Map<String, Object>) saved.get("snapshot"))
            .containsEntry("source", "GLASSDOOR")
            .containsEntry("recommendPercent", 76)
            .containsEntry("reviewCount", 420);

        // Reject invalid URL scheme
        assertThat(call(alice, HttpMethod.PUT, path + "/snapshot",
            Map.of("overallRating", 4.0, "sourceUrl", "ftp://bad.example"), String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        // Delete snapshot
        assertThat(call(alice, HttpMethod.DELETE, path + "/snapshot", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(alice, HttpMethod.GET, path, null, Map.class).getBody().get("snapshot")).isNull();
    }
}
