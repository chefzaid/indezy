package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.RegisterRequest;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two real accounts, Alice (with a client) and Bob, registered through the API and calling it with their JWTs against
 * a running server, for the tests of what one workspace may see or change of another.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "indezy.security.permit-all=false")
@AutoConfigureRestTestClient
@ActiveProfiles("test")
abstract class TwoAccountsIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private RestTestClient restClient;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    protected static final String PASSWORD = "Password123!";

    protected Account alice;
    protected Account bob;
    protected String aliceEmail;
    protected String bobEmail;
    protected Long aliceClientId;

    protected record Account(String token, Long freelanceId) {
    }

    @BeforeEach
    void registerAccountsAndAliceData() {
        aliceEmail = "alice." + UUID.randomUUID() + "@example.com";
        bobEmail = "bob." + UUID.randomUUID() + "@example.com";
        alice = registerAs(aliceEmail);
        bob = registerAs(bobEmail);
        ResponseEntity<Map> created = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Alice Corp", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()),
            Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        aliceClientId = ((Number) created.getBody().get("id")).longValue();
    }

    protected static long idOf(ResponseEntity<Map> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return ((Number) response.getBody().get("id")).longValue();
    }

    /** Posts the DTO rather than a map, whose {@code toString} the test client would log at DEBUG with the password. */
    protected Account register(String name) {
        return registerAs(name + "." + UUID.randomUUID() + "@example.com");
    }

    /** Registers an account whose first name is the email's first part. */
    protected Account registerAs(String email) {
        RegisterRequest request = new RegisterRequest();
        request.setFirstName(email.substring(0, email.indexOf('.') > 0 ? email.indexOf('.') : email.indexOf('@')));
        request.setLastName("Test");
        request.setEmail(email);
        request.setPassword(PASSWORD);
        ResponseEntity<Map> response = post("/auth/register", request);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<?, ?> user = (Map<?, ?>) response.getBody().get("user");
        return new Account((String) response.getBody().get("token"), ((Number) user.get("id")).longValue());
    }

    protected <T> ResponseEntity<T> call(Account account, HttpMethod method, String path, Object body, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(account.token());
        headers.setContentType(MediaType.APPLICATION_JSON);
        return exchange(path, method, new HttpEntity<>(body, headers), type);
    }

    /** Uploads a receipt, a small PDF by default, for an expense to be saved with; its id. */
    protected long receipt(Account account) {
        return ((Number) uploadReceipt(account, "ticket.pdf", "%PDF-1.4 receipt".getBytes(StandardCharsets.US_ASCII), Map.class)
            .getBody().get("id")).longValue();
    }

    protected <T> ResponseEntity<T> uploadReceipt(Account account, String name, byte[] content, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(account.token());
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return name;
            }
        });
        return exchange("/expenses/receipts", HttpMethod.POST, new HttpEntity<>(form, headers), type);
    }

    protected <T> ResponseEntity<T> exchange(String path, HttpMethod method, HttpEntity<?> request, Class<T> type) {
        RestTestClient.RequestBodySpec spec = restClient.method(method).uri(path);
        if (request != null) {
            spec.headers(headers -> headers.putAll(request.getHeaders()));
            if (request.getBody() != null) {
                spec.body(request.getBody());
            }
        }
        EntityExchangeResult<T> result = spec.exchange().returnResult(type);
        return ResponseEntity.status(result.getStatus()).headers(result.getResponseHeaders()).body(result.getResponseBody());
    }

    /** Posts without a token. */
    protected ResponseEntity<Map> post(String path, Object body) {
        return exchange(path, HttpMethod.POST, new HttpEntity<>(body), Map.class);
    }

    protected String url(String path) {
        return "http://localhost:" + port + "/api" + path;
    }
}
