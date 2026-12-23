package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.controller.PublicTjmCalculatorController.PublicTjmRequest;
import dev.swirlit.indezy.controller.PublicTjmCalculatorController.PublicTjmResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class PublicTjmCalculatorIntegrationTest {

    @Autowired private TestRestTemplate rest;

    @Test
    void comparesAllFiveFrenchStatusesAndComputesReverseTjmWithoutAuthentication() {
        PublicTjmRequest req = new PublicTjmRequest(
            2026,
            new BigDecimal("650"),
            210,
            new BigDecimal("7200"),
            new BigDecimal("0.40"),
            new BigDecimal("5000")
        );
        ResponseEntity<PublicTjmResponse> resp = rest.postForEntity("/public/calculators/tjm", req, PublicTjmResponse.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        PublicTjmResponse body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.taxYear()).isEqualTo(2026);
        assertThat(body.comparison().results()).hasSize(5);
        assertThat(body.comparison().results())
            .allSatisfy(r -> assertThat(r.netImmediateCashMonthly()).isPositive());
        assertThat(body.reverse()).isNotNull();
        assertThat(body.reverse().byStatus()).isNotEmpty();
    }
}
