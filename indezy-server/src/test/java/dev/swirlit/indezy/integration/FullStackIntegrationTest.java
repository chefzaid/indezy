package dev.swirlit.indezy.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration test for the full stack application.
 * Tests the complete integration between indezy-web services and indezy-server APIs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
@Sql(scripts = "/test-data.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FullStackIntegrationTest {

    @Autowired
    private RestTestClient restClient;

    private EntityExchangeResult<String> get(String path) {
        return restClient.get().uri(path).exchange().returnResult(String.class);
    }

    @Test
    void testFreelanceEndpoints() {
        // Test GET freelance by ID
        EntityExchangeResult<String> freelanceResponse = get("/freelances/1");
        assertEquals(HttpStatus.OK, freelanceResponse.getStatus());
        assertNotNull(freelanceResponse.getResponseBody());
        assertTrue(freelanceResponse.getResponseBody().contains("\"id\":1"));
        assertTrue(freelanceResponse.getResponseBody().contains("John"));
    }

    @Test
    void testClientEndpoints() {
        // Test GET the workspace's clients
        EntityExchangeResult<String> response = get("/clients/by-freelance/1");
        assertEquals(HttpStatus.OK, response.getStatus());
        assertNotNull(response.getResponseBody());
        assertTrue(response.getResponseBody().contains("Test Company"));

        // Test GET client by ID
        EntityExchangeResult<String> clientResponse = get("/clients/1");
        assertEquals(HttpStatus.OK, clientResponse.getStatus());
        assertNotNull(clientResponse.getResponseBody());
        assertTrue(clientResponse.getResponseBody().contains("\"id\":1"));
        assertTrue(clientResponse.getResponseBody().contains("Test Company"));
    }

    @Test
    void testContactEndpoints() {
        // Test GET the workspace's contacts
        EntityExchangeResult<String> response = get("/contacts/by-freelance/1");
        assertEquals(HttpStatus.OK, response.getStatus());
        assertNotNull(response.getResponseBody());
        assertTrue(response.getResponseBody().contains("Jane"));
        assertTrue(response.getResponseBody().contains("Smith"));

        // Test GET contact by ID
        EntityExchangeResult<String> contactResponse = get("/contacts/1");
        assertEquals(HttpStatus.OK, contactResponse.getStatus());
        assertNotNull(contactResponse.getResponseBody());
        assertTrue(contactResponse.getResponseBody().contains("\"id\":1"));
        assertTrue(contactResponse.getResponseBody().contains("Jane"));
    }

    @Test
    void testProjectEndpoints() {
        // Test GET the workspace's projects
        EntityExchangeResult<String> response = get("/projects/by-freelance/1");
        assertEquals(HttpStatus.OK, response.getStatus());
        assertNotNull(response.getResponseBody());
        assertTrue(response.getResponseBody().contains("Senior Full Stack Developer"));

        // Test GET project by ID
        EntityExchangeResult<String> projectResponse = get("/projects/1");
        assertEquals(HttpStatus.OK, projectResponse.getStatus());
        assertNotNull(projectResponse.getResponseBody());
        assertTrue(projectResponse.getResponseBody().contains("\"id\":1"));
        assertTrue(projectResponse.getResponseBody().contains("Senior Full Stack Developer"));
    }

    @Test
    void testSourceEndpoints() {
        // Test GET the workspace's sources
        EntityExchangeResult<String> response = get("/sources/by-freelance/1");
        assertEquals(HttpStatus.OK, response.getStatus());
        assertNotNull(response.getResponseBody());
        assertTrue(response.getResponseBody().contains("LinkedIn"));

        // Test GET source by ID
        EntityExchangeResult<String> sourceResponse = get("/sources/1");
        assertEquals(HttpStatus.OK, sourceResponse.getStatus());
        assertNotNull(sourceResponse.getResponseBody());
        assertTrue(sourceResponse.getResponseBody().contains("\"id\":1"));
        assertTrue(sourceResponse.getResponseBody().contains("LinkedIn"));
    }

    @Test
    void testInterviewStepEndpoints() {
        EntityExchangeResult<String> response = get("/interview-steps/by-project/1/ordered");
        assertEquals(HttpStatus.OK, response.getStatus());
        assertNotNull(response.getResponseBody());
        assertTrue(response.getResponseBody().contains("Phone Screening"));
        assertTrue(response.getResponseBody().contains("VALIDATED"));
    }

    @Test
    void testErrorHandling() {
        // Test GET non-existent freelance
        EntityExchangeResult<String> response = get("/freelances/999");
        assertEquals(HttpStatus.NOT_FOUND, response.getStatus());
    }
}
