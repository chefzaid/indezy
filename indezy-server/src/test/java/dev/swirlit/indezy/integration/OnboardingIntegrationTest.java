package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A new account's welcome steps: pending from registration until finished or skipped, with a starter process saved. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "indezy.security.permit-all=false")
@AutoConfigureRestTestClient
@ActiveProfiles("test")
class OnboardingIntegrationTest {

    private static final String PASSWORD = "Password123!";

    @Autowired
    private RestTestClient restClient;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @SuppressWarnings("unchecked")
    void aNewAccountIsWelcomedUntilItFinishesAndSavesAStarterProcessOfItsOwn() {
        String email = "new." + UUID.randomUUID() + "@example.com";
        EntityExchangeResult<Map> registered = restClient.post().uri("/auth/register").body(register(email)).exchange().returnResult(Map.class);
        Map<String, Object> user = (Map<String, Object>) registered.getResponseBody().get("user");
        assertThat(user).containsEntry("onboardingPending", true);
        String token = (String) registered.getResponseBody().get("token");
        long freelanceId = ((Number) user.get("id")).longValue();
        assertThat(login(email).get("onboardingPending")).isEqualTo(true);
        // New accounts archive idle opportunities and anonymize contacts after three years of silence.
        assertThat(call(token, HttpMethod.GET, "/users/preferences", null, Map.class).getResponseBody())
            .containsEntry("autoArchive", true).containsEntry("contactRetentionYears", 3);

        Map<String, Object> starter = Map.of("name", "Through an ESN", "steps",
            List.of(Map.of("title", "Call with the ESN", "checklist", List.of("Rate asked")), Map.of("title", "Client interview")));
        assertThat(call(token, HttpMethod.POST, "/pipeline-templates/steps", starter, Map.class).getStatus())
            .isEqualTo(HttpStatus.CREATED);
        assertThat(call(token, HttpMethod.GET, "/pipeline-templates", null, List.class).getResponseBody()).hasSize(1);

        // Another account cannot write a template into this workspace.
        String other = (String) restClient.post().uri("/auth/register")
            .body(register("other." + UUID.randomUUID() + "@example.com")).exchange().returnResult(Map.class).getResponseBody().get("token");
        Map<String, Object> intrusion = Map.of("name", "Intruder", "freelanceId", freelanceId, "steps", List.of(Map.of("title", "Call")));
        assertThat(call(other, HttpMethod.POST, "/pipeline-templates/steps", intrusion, String.class).getStatus())
            .isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(call(token, HttpMethod.POST, "/users/onboarding/complete", null, Void.class).getStatus())
            .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(login(email).get("onboardingPending")).isEqualTo(false);
        assertThat(restClient.post().uri("/users/onboarding/complete").exchange().returnResult(String.class).getStatus())
            .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void anAccountOlderThanTheWelcomeStepsIsNotSentToThem() {
        String email = "old." + UUID.randomUUID() + "@example.com";
        restClient.post().uri("/auth/register").body(register(email)).exchange().returnResult(Map.class);
        // As Hibernate leaves the column of the accounts it adds it to.
        jdbc.update("update users set onboarding_pending = null, auto_archive = null, contact_retention_years = null where email = ?", email);

        Map<String, Object> user = login(email);
        assertThat(user.get("onboardingPending")).isEqualTo(false);
        // Nor do they get the new accounts' archiving and retention: both stay off.
        LoginRequest request = new LoginRequest();
        request.setEmail(email);
        request.setPassword(PASSWORD);
        String token = (String) restClient.post().uri("/auth/login").body(request).exchange().returnResult(Map.class).getResponseBody().get("token");
        assertThat(call(token, HttpMethod.GET, "/users/preferences", null, Map.class).getResponseBody())
            .containsEntry("autoArchive", false).containsEntry("contactRetentionYears", 0);
    }

    private static RegisterRequest register(String email) {
        RegisterRequest request = new RegisterRequest();
        request.setFirstName("New");
        request.setLastName("Freelancer");
        request.setEmail(email);
        request.setPassword(PASSWORD);
        return request;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> login(String email) {
        LoginRequest request = new LoginRequest();
        request.setEmail(email);
        request.setPassword(PASSWORD);
        EntityExchangeResult<Map> response = restClient.post().uri("/auth/login").body(request).exchange().returnResult(Map.class);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK);
        return (Map<String, Object>) response.getResponseBody().get("user");
    }

    private <T> EntityExchangeResult<T> call(String token, HttpMethod method, String path, Object body, Class<T> type) {
        RestTestClient.RequestBodySpec spec = restClient.method(method).uri(path)
            .headers(headers -> {
                headers.setBearerAuth(token);
                headers.setContentType(MediaType.APPLICATION_JSON);
            });
        if (body != null) {
            spec.body(body);
        }
        return spec.exchange().returnResult(type);
    }
}
