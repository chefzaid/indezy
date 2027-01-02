package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.simulator.SimulatorDtos;
import dev.swirlit.indezy.simulator.SimulatorEngine;
import dev.swirlit.indezy.simulator.SimulatorScenarioService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SimulatorControllerTest {

    @Mock private SimulatorEngine engine;
    @Mock private SimulatorScenarioService scenarios;
    @Mock private AccessGuard accessGuard;

    private SimulatorController controller;

    @BeforeEach
    void setUp() {
        controller = new SimulatorController(engine, scenarios, accessGuard);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void coversDefaultsAndAllSimulatorEndpoints() {
        when(accessGuard.requireWorkspace(null)).thenReturn(7L);
        SimulatorDtos.SimulationInput input = mock(SimulatorDtos.SimulationInput.class);

        controller.compare(new SimulatorDtos.CompareRequest(input, List.of(SimulatorDtos.LegalStatus.SASU_IS)));
        verify(engine).compare(input, List.of(SimulatorDtos.LegalStatus.SASU_IS));
        controller.simulate(input);
        verify(engine).simulate(input);
        controller.simulateExpenses(input);
        verify(engine).evaluateExpenses(input);
        controller.compareVehicle(input);
        verify(engine).compareVehicleOptions(input);
        controller.analyzeLevers(input);
        verify(engine).analyzeLevers(input);
        controller.sweep(input);
        verify(engine).sweepSalaryDividend(input);
        controller.crossover(new SimulatorDtos.CrossoverRequest(input, List.of()));
        verify(engine).computeCrossover(input, List.of());
        controller.optimize(new SimulatorDtos.OptimizeRequest(input, SimulatorDtos.OptimizationObjective.MAX_NET_CASH));
        verify(engine).autoOptimize(input, SimulatorDtos.OptimizationObjective.MAX_NET_CASH);

        // reverse: both null target (defaults to 5000) and explicit target
        controller.reverse(new SimulatorDtos.ReverseRequest(input, null));
        verify(engine).reverseTjm(input, new BigDecimal("5000"));
        controller.reverse(new SimulatorDtos.ReverseRequest(input, new BigDecimal("7500")));
        verify(engine).reverseTjm(input, new BigDecimal("7500"));

        // areArce: both null horizon (defaults to 24) and explicit horizon
        controller.areArce(new SimulatorDtos.AreArceRequest(input, null));
        verify(engine).compareAreArce(input, 24);
        controller.areArce(new SimulatorDtos.AreArceRequest(input, 36));
        verify(engine).compareAreArce(input, 36);

        controller.staffRoi(input);
        verify(engine).evaluateStaffRoi(input);
        controller.holding(input);
        verify(engine).evaluateHolding(input);
        controller.project(new SimulatorDtos.MultiYearRequest(input, List.of()));
        verify(engine).projectMultiYear(input, List.of());
        controller.prefill();
        verify(scenarios).prefill(7L);
        assertThat(controller.parameters(2026).year()).isEqualTo(2026);
        controller.listScenarios();
        verify(scenarios).list(7L);
        controller.getScenario(1L);
        verify(scenarios).get(7L, 1L);
        SimulatorDtos.ScenarioRequest req = mock(SimulatorDtos.ScenarioRequest.class);
        controller.createScenario(req);
        verify(scenarios).create(7L, req);
        controller.updateScenario(1L, req);
        verify(scenarios).update(7L, 1L, req);
        controller.deleteScenario(1L, null);
        verify(scenarios).delete(7L, 1L);

        when(scenarios.exportPdf(7L, 1L, DocumentLanguage.FR))
            .thenReturn(new ActivityReportService.PdfFile("sim.pdf", new byte[] {1}));
        assertThat(controller.exportPdf(1L, DocumentLanguage.FR).getBody()).containsExactly(1);
        when(scenarios.exportCsv(7L, 1L)).thenReturn(new byte[] {2});
        assertThat(controller.exportCsv(1L).getBody()).containsExactly(2);

        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(99L, null, List.of()));
        controller.aiReview(1L);
        verify(scenarios).aiReview(99L, 7L, 1L);
    }
}
