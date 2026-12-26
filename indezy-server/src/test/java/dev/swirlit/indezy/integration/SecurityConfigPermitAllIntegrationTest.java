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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
class SecurityConfigPermitAllIntegrationTest {

    @Autowired
    private RestTestClient restClient;

    @Test
    void permitAllProfileAllowsRequestsPastSecurityFilterChain() {
        EntityExchangeResult<String> response = restClient.get().uri("/projects/by-freelance/1").exchange().returnResult(String.class);

        assertEquals(HttpStatus.OK, response.getStatus());
    }
}
