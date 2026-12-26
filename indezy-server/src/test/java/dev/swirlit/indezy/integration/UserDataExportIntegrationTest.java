package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The account export carries every record its owner entered, and none of another account's. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "indezy.security.permit-all=false")
@AutoConfigureRestTestClient
@ActiveProfiles("test")
class UserDataExportIntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired
    private dev.swirlit.indezy.service.FeatureFlagService flags;

    @Autowired
    private RestTestClient restClient;

    @Test
    @SuppressWarnings("unchecked")
    void exportsTheJournalTheSeasonsAndTheFreelanceRecordOfItsOwnWorkspaceOnly() {
        Map<String, Object> registered = register("alice");
        String alice = (String) registered.get("token");
        long freelanceId = ((Number) ((Map<String, Object>) registered.get("user")).get("id")).longValue();
        String bob = (String) register("bob").get("token");
        long client = ((Number) call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Acme", "city", "Paris", "isFinal", true, "freelanceId", freelanceId), Map.class).getBody().get("id"))
            .longValue();
        long project = ((Number) call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Java lead", "dailyRate", 650, "clientId", client), Map.class).getBody().get("id")).longValue();
        assertThat(call(alice, HttpMethod.POST, "/projects/" + project + "/notes", Map.of("content", "Called Léa about the rate"),
            String.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(alice, HttpMethod.POST, "/seasons", Map.of("name", "Autumn 2026", "startDate", "2026-09-01"),
            String.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        call(alice, HttpMethod.POST, "/interview-steps", Map.of("projectId", project, "title", "Entretien technique", "status", "PLANNED",
            "date", "2026-12-10T10:00:00", "notes", "Questions Kafka"), Map.class);
        call(alice, HttpMethod.PUT, "/projects/" + project + "/referral", Map.of("referrer", "@leo_m", "direction", "I_PAY", "status", "PROMISED"),
            Map.class);
        flags.set(dev.swirlit.indezy.model.enums.FeatureFlag.SOCIAL_NETWORK, true);
        call(alice, HttpMethod.PUT, "/network/membership", Map.of("handle", "alice_export", "fields", Map.of("photo", true, "headline", true,
            "stack", true, "location", true, "availability", true, "languages", true, "remote", false)), Map.class);
        call(alice, HttpMethod.POST, "/network/drafts", Map.of("text", "Brouillon sur Kafka"), Map.class);
        String secret = (String) call(alice, HttpMethod.POST, "/users/api-tokens", Map.of("name", "Zapier", "expiresInDays", 90), Map.class)
            .getBody().get("secret");

        Map<String, Object> export = exportOf(alice);
        // Every key the export is said to carry a table under is there (the kept CV only once one is kept).
        assertThat(export.keySet()).containsAll(UserDataExportTablesTest.EXPORTED.values().stream().filter(key -> !key.equals("cv")).toList());
        // The co-optations and the network's drafts, which the export once left out.
        // The interview steps go with their opportunity.
        assertThat((List<Map<String, Object>>) ((List<Map<String, Object>>) export.get("projects")).getFirst().get("steps")).singleElement()
            .satisfies(step -> assertThat(step).containsEntry("title", "Entretien technique").containsEntry("notes", "Questions Kafka"));
        assertThat((List<Map<String, Object>>) export.get("projectReferrals")).singleElement()
            .satisfies(referral -> assertThat((Map<String, Object>) referral.get("referral")).containsEntry("referrer", "@leo_m"));
        assertThat((List<Map<String, Object>>) export.get("networkDrafts")).singleElement()
            .satisfies(draft -> assertThat(draft).containsEntry("text", "Brouillon sur Kafka"));
        assertThat((List<Object>) export.get("networkReviews")).isEmpty();
        // The tokens by their name, never their secret; what else the member did in the network and the AI wrote, each block there.
        assertThat((List<Map<String, Object>>) export.get("apiTokens")).singleElement()
            .satisfies(token -> assertThat(token).containsEntry("name", "Zapier").doesNotContainKey("secret"));
        assertThat(exportText(alice)).doesNotContain(secret);
        assertThat((Map<String, Object>) export.get("networkOtherActivity")).containsKeys("eventsOrganized", "blocksAndMutes", "reportsMade", "files");
        assertThat((Map<String, Object>) export.get("ai")).containsKeys("offerVerdicts", "autopilotDrafts", "autopilotPacks", "inboxEmails");
        assertThat((List<Map<String, Object>>) export.get("projectNotes")).singleElement()
            .satisfies(note -> assertThat(note).containsEntry("content", "Called Léa about the rate")
                .containsEntry("projectId", (int) project));
        assertThat((List<Map<String, Object>>) export.get("seasons")).singleElement()
            .satisfies(season -> assertThat(season).containsEntry("name", "Autumn 2026"));
        assertThat((Map<String, Object>) export.get("freelance")).containsEntry("lastName", "Test").containsKey("reversionRate");
        // The display settings nothing applied are gone from the profile.
        Map<String, Object> profile = (Map<String, Object>) export.get("profile");
        assertThat(profile).containsEntry("firstName", "alice").doesNotContainKeys("timezone", "currency");
        assertThat((Map<String, Object>) profile.get("preferences")).containsKey("theme")
            .doesNotContainKeys("dateFormat", "timeFormat", "currency", "timezone", "defaultView", "itemsPerPage", "autoSave");

        Map<String, Object> other = exportOf(bob);
        assertThat((List<?>) other.get("projectNotes")).isEmpty();
        assertThat((List<?>) other.get("seasons")).isEmpty();
        assertThat(((Number) ((Map<String, Object>) export.get("freelance")).get("id")).longValue()).isEqualTo(freelanceId);
        assertThat(((Number) ((Map<String, Object>) other.get("freelance")).get("id")).longValue()).isNotEqualTo(freelanceId);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> register(String name) {
        RegisterRequest request = new RegisterRequest();
        request.setFirstName(name);
        request.setLastName("Test");
        request.setEmail(name + "." + UUID.randomUUID() + "@example.com");
        request.setPassword("Password123!");
        EntityExchangeResult<Map> response = restClient.post().uri("/auth/register").body(request).exchange().returnResult(Map.class);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK);
        return response.getResponseBody();
    }

    /** The export comes as a file to download, so it is read as text. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> exportOf(String token) {
        return JsonMapper.builder().build().readValue(call(token, HttpMethod.GET, "/users/export", null, String.class).getBody(), Map.class);
    }

    private String exportText(String token) {
        return call(token, HttpMethod.GET, "/users/export", null, String.class).getBody();
    }

    private <T> ResponseEntity<T> call(String token, HttpMethod method, String path, Object body, Class<T> type) {
        RestTestClient.RequestBodySpec spec = restClient.method(method).uri(path)
            .headers(headers -> {
                headers.setBearerAuth(token);
                headers.setContentType(MediaType.APPLICATION_JSON);
            });
        if (body != null) {
            spec.body(body);
        }
        EntityExchangeResult<T> result = spec.exchange().returnResult(type);
        return ResponseEntity.status(result.getStatus()).headers(result.getResponseHeaders()).body(result.getResponseBody());
    }
}
