package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.simulator.SimulatorDtos;
import dev.swirlit.indezy.simulator.SimulatorEngine;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PublicTjmCalculatorControllerTest {

    @Test
    void appliesDefaultsExplicitValuesReverseTjmAndPerIpRateLimit() {
        SimulatorEngine engine = mock(SimulatorEngine.class);
        Clock clock = Clock.fixed(Instant.parse("2026-06-01T10:00:00Z"), ZoneOffset.UTC);
        PublicTjmCalculatorController controller = new PublicTjmCalculatorController(engine, clock);

        SimulatorDtos.ComparisonResponse comparison = new SimulatorDtos.ComparisonResponse(2026, List.of(), null, null);
        SimulatorDtos.ReverseTjmResult reverse = new SimulatorDtos.ReverseTjmResult(
            new BigDecimal("5000"), 200, List.of());
        when(engine.compare(any(), anyList())).thenReturn(comparison);
        when(engine.reverseTjm(any(), eq(new BigDecimal("5000")))).thenReturn(reverse);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.10");

        // All null fields -> defaults applied, reverse is null
        ResponseEntity<PublicTjmCalculatorController.PublicTjmResponse> defaults = controller.calculate(
            new PublicTjmCalculatorController.PublicTjmRequest(null, null, null, null, null, null), req);
        assertThat(defaults.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(defaults.getBody().taxYear()).isEqualTo(2026);
        assertThat(defaults.getBody().reverse()).isNull();

        // Explicit fields + targetNetMonthly -> reverse computed
        ResponseEntity<PublicTjmCalculatorController.PublicTjmResponse> explicit = controller.calculate(
            new PublicTjmCalculatorController.PublicTjmRequest(
                2026, new BigDecimal("750"), 200, new BigDecimal("12000"), new BigDecimal("0.50"), new BigDecimal("5000")), req);
        assertThat(explicit.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(explicit.getBody().reverse()).isSameAs(reverse);

        // Exhaust remaining 58 requests per minute -> 61st throws TooManyRequestsException
        for (int i = 0; i < 58; i++) {
            controller.calculate(new PublicTjmCalculatorController.PublicTjmRequest(null, null, null, null, null, null), req);
        }
        assertThatThrownBy(() -> controller.calculate(
            new PublicTjmCalculatorController.PublicTjmRequest(null, null, null, null, null, null), req))
            .isInstanceOf(TooManyRequestsException.class);
    }
}
