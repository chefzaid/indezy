package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.TwoFactorCodeRequest;
import dev.swirlit.indezy.model.enums.SignInMethod;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.AccountSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.*;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration test for user management endpoints.
 * Tests the complete integration between indezy-web user management service and indezy-server APIs.
 *
 * The test profile logs Spring MVC and the test client at DEBUG, where both print each request body through its
 * {@code toString}, so the two-factor tests also read the log of their request: the code never appears in it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
@Sql(scripts = "/test-data.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class UserManagementIntegrationTest {

    @Autowired
    private RestTestClient restClient;

    private String bearerToken;

    @Autowired
    private AccountSessionService accountSessions;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private dev.swirlit.indezy.service.TotpService totpService;

    private <T> ResponseEntity<T> get(String path, Class<T> type) {
        return send(HttpMethod.GET, path, null, type);
    }

    private <T> ResponseEntity<T> send(HttpMethod method, String path, Object body, Class<T> type) {
        RestTestClient.RequestBodySpec spec = restClient.method(method).uri("/users" + path)
            .headers(headers -> {
                headers.setBearerAuth(bearerToken);
                if (body != null) {
                    headers.setContentType(MediaType.APPLICATION_JSON);
                }
            });
        if (body != null) {
            spec.body(body);
        }
        EntityExchangeResult<T> result = spec.exchange().returnResult(type);
        return ResponseEntity.status(result.getStatus()).headers(result.getResponseHeaders()).body(result.getResponseBody());
    }

    /** Enables 2FA setup and returns the freshly generated Base32 secret. */
    private String startTwoFactorSetupAndGetSecret() throws Exception {
        ResponseEntity<String> response = send(HttpMethod.POST, "/security/2fa/enable", "{}", String.class);
        return JsonMapper.builder().build().readTree(response.getBody()).get("secret").asString();
    }

    /** Posts a two-factor code, as a {@link TwoFactorCodeRequest} or as raw JSON, to {@code /security/2fa/<action>}. */
    private ResponseEntity<String> postTwoFactorCode(String action, Object body) {
        return send(HttpMethod.POST, "/security/2fa/" + action, body, String.class);
    }

    private static TwoFactorCodeRequest codeRequest(String code) {
        TwoFactorCodeRequest request = new TwoFactorCodeRequest();
        request.setCode(code);
        return request;
    }

    /**
     * Spring MVC (Read) and the test client (Writing) print the request without its code. Only the lines logged since
     * {@code logStart} are read, so the six digits cannot match an unrelated number elsewhere in the log.
     */
    private static void assertCodeNotLogged(CapturedOutput output, int logStart, String code) {
        String requestLog = output.getAll().substring(logStart);
        assertTrue(requestLog.contains("to [TwoFactorCodeRequest(version=null)]"), requestLog);
        assertTrue(requestLog.contains("Writing [TwoFactorCodeRequest(version=null)]"), requestLog);
        assertFalse(requestLog.contains(code), requestLog);
    }

    /**
     * Authenticates every request as the seeded user (id 1) by attaching a Bearer
     * token, so the endpoints resolve the current user from the security context.
     */
    @BeforeEach
    void authenticateAsSeededUser() {
        bearerToken = accountSessions.open(userRepository.findById(1L).orElseThrow(), SignInMethod.PASSWORD);
    }

    @Test
    void testGetUserProfile() {
        ResponseEntity<String> response = get("/profile", String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        
        // Verify response contains expected user profile fields
        assertTrue(response.getBody().contains("firstName"));
        assertTrue(response.getBody().contains("lastName"));
        assertTrue(response.getBody().contains("email"));
    }

    @Test
    void testUpdateUserProfile() {
        // Create update request
        String updateRequest = """
            {
                "firstName": "Jane",
                "lastName": "Smith",
                "email": "john.doe@example.com",
                "phone": "+1234567890",
                "bio": "Updated bio"
            }
            """;

        ResponseEntity<String> response = send(HttpMethod.PUT, "/profile", updateRequest, String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        
        // Verify updated fields in response
        assertTrue(response.getBody().contains("Jane"));
        assertTrue(response.getBody().contains("Smith"));
        assertTrue(response.getBody().contains("+1234567890"));
    }

    @Test
    void updatingTheProfileKeepsItsSkillsAndTheirLevels() {
        String update = """
            {"firstName": "John", "lastName": "Doe", "email": "john.doe@example.com", "skills": ["Java", "Spring Boot", "Kubernetes"],
             "skillDetails": {"Java": {"level": "EXPERT", "years": 10}, "Kubernetes": {"years": 3},
                              "Cobol": {"level": "BEGINNER"}, "Spring Boot": {}}}
            """;

        send(HttpMethod.PUT, "/profile", update, String.class);
        Map<?, ?> profile = get("/profile", Map.class).getBody();

        assertEquals(List.of("Java", "Spring Boot", "Kubernetes"), profile.get("skills"));
        // Details are kept for the profile's skills only, and only when they say something.
        assertEquals(Map.of("Java", Map.of("level", "EXPERT", "years", 10), "Kubernetes", Map.of("years", 3)),
            profile.get("skillDetails"));

        send(HttpMethod.PUT, "/profile", """
            {"firstName": "John", "lastName": "Doe", "email": "john.doe@example.com", "skills": ["Kubernetes"], "skillDetails": {"Kubernetes": {"years": 4}}}
            """, String.class);
        profile = get("/profile", Map.class).getBody();
        assertEquals(List.of("Kubernetes"), profile.get("skills"));
        assertEquals(Map.of("Kubernetes", Map.of("years", 4)), profile.get("skillDetails"));
    }

    @Test
    void refusesAnOverlongSkillOrLanguageTooManyLanguagesOrAnImpossibleExperience() {
        for (String body : new String[] {
            "{\"firstName\": \"John\", \"lastName\": \"Doe\", \"email\": \"john.doe@example.com\", \"skills\": [\"" + "x".repeat(61) + "\"]}",
            "{\"firstName\": \"John\", \"lastName\": \"Doe\", \"email\": \"john.doe@example.com\", \"skills\": [\"Java\"], \"skillDetails\": {\"Java\": {\"years\": 61}}}",
            // A language longer than its column, or more languages than anyone speaks.
            "{\"firstName\": \"John\", \"lastName\": \"Doe\", \"email\": \"john.doe@example.com\", \"languages\": [\"" + "x".repeat(61) + "\"]}",
            "{\"firstName\": \"John\", \"lastName\": \"Doe\", \"email\": \"john.doe@example.com\", \"languages\": [" +
                String.join(", ", java.util.Collections.nCopies(31, "\"Breton\"")) + "]}"}) {
            assertEquals(HttpStatus.BAD_REQUEST,
                send(HttpMethod.PUT, "/profile", body, String.class).getStatusCode());
        }
    }

    @Test
    void testChangePassword() {
        String passwordRequest = """
            {
                "currentPassword": "password123",
                "newPassword": "newPassword456",
                "confirmPassword": "newPassword456"
            }
            """;

        ResponseEntity<Boolean> response = send(HttpMethod.POST, "/change-password", passwordRequest, Boolean.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getBody());
    }

    @Test
    void testGetUserPreferences() {
        ResponseEntity<String> response = get("/preferences", String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        
        // Verify response contains expected preference fields, and none of the display settings nothing applied
        assertTrue(response.getBody().contains("theme"));
        assertTrue(response.getBody().contains("language"));
        for (String removed : List.of("dateFormat", "timeFormat", "currency", "timezone", "defaultView", "itemsPerPage", "autoSave")) {
            assertFalse(response.getBody().contains(removed), removed);
        }
    }

    @Test
    void testUpdateUserPreferences() {
        // A page loaded before the display settings went still sends them: they are read past.
        String preferencesRequest = """
            {
                "theme": "dark",
                "language": "en",
                "followUpDays": 20,
                "timeFormat": "24h",
                "itemsPerPage": 50
            }
            """;

        ResponseEntity<String> response = send(HttpMethod.PUT, "/preferences", preferencesRequest, String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        
        // Verify updated preferences in response
        assertTrue(response.getBody().contains("dark"));
        assertTrue(response.getBody().contains("\"followUpDays\":20"));
        assertFalse(response.getBody().contains("24h"));
        assertFalse(response.getBody().contains("itemsPerPage"));
    }

    @Test
    void testGetNotificationSettings() {
        ResponseEntity<String> response = get("/notifications", String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        
        // Verify response contains expected notification fields
        assertTrue(response.getBody().contains("\"weeklyReports\":false"));
        assertTrue(response.getBody().contains("\"newOffersBadge\":true"));
        assertTrue(response.getBody().contains("\"emailsAvailable\":false"));
    }

    @Test
    void testUpdateNotificationSettings() {
        String notificationRequest = """
            {
                "newOffersBadge": false
            }
            """;

        ResponseEntity<String> response = send(HttpMethod.PUT, "/notifications", notificationRequest, String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        
        // Verify updated settings in response
        // Only the switch the request names changes.
        assertTrue(response.getBody().contains("\"newOffersBadge\":false"));
        assertTrue(response.getBody().contains("\"weeklyReports\":false"));
    }

    @Test
    void testGetSecuritySettings() {
        ResponseEntity<String> response = get("/security", String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().contains("twoFactorEnabled"));
        assertTrue(response.getBody().contains("lastPasswordChange"));
    }

    @Test
    void testEnableTwoFactor() {
        ResponseEntity<String> response = send(HttpMethod.POST, "/security/2fa/enable", "{}", String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());

        // Returns the shared secret and its provisioning URI
        assertTrue(response.getBody().contains("secret"));
        assertTrue(response.getBody().contains("otpauthUri"));
    }

    @Test
    void testVerifyTwoFactor(CapturedOutput output) throws Exception {
        String code = totpService.generateCurrentCode(startTwoFactorSetupAndGetSecret());
        int logStart = output.getAll().length();

        ResponseEntity<String> response = postTwoFactorCode("verify", codeRequest(code));
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("true", response.getBody());
        assertCodeNotLogged(output, logStart, code);
    }

    @Test
    void testDisableTwoFactor(CapturedOutput output) throws Exception {
        String code = totpService.generateCurrentCode(startTwoFactorSetupAndGetSecret());
        int logStart = output.getAll().length();

        ResponseEntity<String> response = postTwoFactorCode("disable", codeRequest(code));
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("true", response.getBody());
        assertCodeNotLogged(output, logStart, code);
    }

    @Test
    void testTwoFactorCodeIsRequired() throws Exception {
        startTwoFactorSetupAndGetSecret();

        ResponseEntity<String> verify = postTwoFactorCode("verify", "{}");
        assertEquals(HttpStatus.BAD_REQUEST, verify.getStatusCode());
        assertTrue(verify.getBody().contains("\"code\":\"Verification code is required\""), verify.getBody());

        ResponseEntity<String> disable = postTwoFactorCode("disable", "{\"code\":\" \"}");
        assertEquals(HttpStatus.BAD_REQUEST, disable.getStatusCode());
        assertTrue(disable.getBody().contains("\"code\":\"Verification code is required\""), disable.getBody());
    }

    @Test
    void testVerifyTwoFactorAnswersMalformedCodeAsWrong() throws Exception {
        // The profile page shows its invalid-code message for false, and accepts up to six characters of any kind.
        startTwoFactorSetupAndGetSecret();

        ResponseEntity<String> response = postTwoFactorCode("verify", "{\"code\":\"12345\"}");
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("false", response.getBody());
    }

    @Test
    void testExportUserData() {
        ResponseEntity<byte[]> response = get("/export", byte[].class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().length > 0);
        
        // Verify content type is appropriate for file download
        assertEquals(MediaType.APPLICATION_OCTET_STREAM, response.getHeaders().getContentType());
    }

    @Test
    void testInvalidPasswordChange() {
        String invalidRequest = """
            {
                "currentPassword": "wrongPassword",
                "newPassword": "newPassword456",
                "confirmPassword": "newPassword456"
            }
            """;

        ResponseEntity<String> response = send(HttpMethod.POST, "/change-password", invalidRequest, String.class);
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
    }

    @Test
    void testCorsConfiguration() {
        // Test that CORS headers are present
        ResponseEntity<String> response = get("/profile", String.class);
        assertNotNull(response.getHeaders());
        // CORS headers should be configured in the indezy-server
    }
}
