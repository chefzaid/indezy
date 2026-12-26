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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the Spring Boot Actuator health endpoint that Docker and Kubernetes
 * probes rely on ({@code /api/actuator/health}, plus the liveness/readiness groups).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
class ActuatorHealthIntegrationTest {

    @Autowired
    private RestTestClient restClient;

    @Test
    void healthEndpointReportsUp() {
        EntityExchangeResult<String> response = restClient.get().uri("/actuator/health").exchange().returnResult(String.class);

        assertEquals(HttpStatus.OK, response.getStatus());
        assertNotNull(response.getResponseBody());
        assertTrue(response.getResponseBody().contains("\"status\":\"UP\""),
                "Expected health status UP but was: " + response.getResponseBody());
        // Every answer names the request it answers, for its log lines.
        assertTrue(response.getResponseHeaders().getFirst("X-Request-Id").matches("[0-9a-f-]{36}"));
    }

    @Test
    void livenessProbeIsAvailable() {
        EntityExchangeResult<String> response = restClient.get().uri("/actuator/health/liveness").exchange().returnResult(String.class);

        assertEquals(HttpStatus.OK, response.getStatus());
        assertNotNull(response.getResponseBody());
        assertTrue(response.getResponseBody().contains("\"status\":\"UP\""));
    }

    @Test
    void readinessProbeIsAvailable() {
        EntityExchangeResult<String> response = restClient.get().uri("/actuator/health/readiness").exchange().returnResult(String.class);

        assertEquals(HttpStatus.OK, response.getStatus());
        assertNotNull(response.getResponseBody());
        assertTrue(response.getResponseBody().contains("\"status\":\"UP\""));
    }
}
