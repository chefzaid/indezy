package dev.swirlit.indezy.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "indezy.security.permit-all=false")
@AutoConfigureRestTestClient
@ActiveProfiles("test")
class SecurityConfigStrictIntegrationTest {

    @Autowired
    private RestTestClient restClient;

    @Test
    void anonymousRequestsToApplicationEndpointsAreRejected() {
        EntityExchangeResult<String> response = restClient.get().uri("/projects").exchange().returnResult(String.class);

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatus());
    }

    @Test
    void healthEndpointRemainsPublic() {
        EntityExchangeResult<String> response = restClient.get().uri("/actuator/health").exchange().returnResult(String.class);

        assertEquals(HttpStatus.OK, response.getStatus());
    }

    @Test
    void prometheusEndpointRemainsPublic() {
        EntityExchangeResult<String> response = restClient.get().uri("/actuator/prometheus").exchange().returnResult(String.class);

        assertEquals(HttpStatus.OK, response.getStatus());
        assertTrue(response.getResponseBody() != null && response.getResponseBody().contains("jvm_memory_used_bytes"));
    }

    @Test
    void requestDurationsArePublishedWithTheirAlertBuckets() {
        restClient.get().uri("/actuator/health").exchange().returnResult(String.class);

        String metrics = restClient.get().uri("/actuator/prometheus").exchange().returnResult(String.class).getResponseBody();

        assertTrue(metrics != null && metrics.lines().anyMatch(line ->
            line.startsWith("http_server_requests_seconds_bucket{") && line.contains("le=\"1.0\"")), metrics);
    }
}
