package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.simulator.SimulatorDtos;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.ScenarioDto;
import dev.swirlit.indezy.simulator.SimulatorDtos.ScenarioRequest;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end HTTP, workspace isolation, CPA PDF/CSV export, AI fallback and GDPR export tests for Simulators. */
class SimulatorIntegrationTest extends TwoAccountsIntegrationTest {

    @Test
    void simulatorEndpointsScenarioCrudExportsAndWorkspaceIsolation() {
        SimulationInput input = new SimulationInput(2026, new BigDecimal("650"), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null);

        ResponseEntity<String> params = call(alice, HttpMethod.GET, "/simulators/parameters/2026", null, String.class);
        assertThat(params.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(params.getBody()).contains("18.6").contains("12.8").contains("48060");

        ResponseEntity<String> prefill = call(alice, HttpMethod.GET, "/simulators/prefill", null, String.class);
        assertThat(prefill.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(prefill.getBody()).contains("tjm");

        ResponseEntity<String> compared = call(alice, HttpMethod.POST, "/simulators/compare",
            new SimulatorDtos.CompareRequest(input, null), String.class);
        assertThat(compared.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(compared.getBody()).contains("bestByWealth").contains("SASU_IS").contains("pasSummary").contains("expensesBreakdown");

        ResponseEntity<String> expSim = call(alice, HttpMethod.POST, "/simulators/expenses", input, String.class);
        assertThat(expSim.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(expSim.getBody()).contains("recoverableVatAnnual").contains("taxFundedPercent");

        ResponseEntity<String> vehCmp = call(alice, HttpMethod.POST, "/simulators/vehicle", input, String.class);
        assertThat(vehCmp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(vehCmp.getBody()).contains("recommended").contains("companyVehicleTaxableAen");

        ResponseEntity<String> levers = call(alice, HttpMethod.POST, "/simulators/levers", input, String.class);
        assertThat(levers.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(levers.getBody()).contains("recommendedLevers").contains("CESU");

        ResponseEntity<String> sweep = call(alice, HttpMethod.POST, "/simulators/sweep", input, String.class);
        assertThat(sweep.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sweep.getBody()).contains("optimalSafeSharePercent").contains("FOUR_QUARTERS");

        ResponseEntity<String> crossover = call(alice, HttpMethod.POST, "/simulators/crossover",
            new SimulatorDtos.CrossoverRequest(input, null), String.class);
        assertThat(crossover.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(crossover.getBody()).contains("revenuePointsHt").contains("bestStatusByRevenue");

        ScenarioRequest createReq = new ScenarioRequest("SASU 2026 Baseline", "Initial CPA test", 2026, true, input, null);
        ResponseEntity<ScenarioDto> created = call(alice, HttpMethod.POST, "/simulators/scenarios", createReq, ScenarioDto.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isNotNull();
        long scenarioId = created.getBody().id();
        long version = created.getBody().version();

        // Bob cannot read or delete Alice's scenario
        assertThat(call(bob, HttpMethod.GET, "/simulators/scenarios/" + scenarioId, null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/simulators/scenarios/" + scenarioId, null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        // Update scenario
        ScenarioRequest updateReq = new ScenarioRequest("SASU 2026 Updated", "Updated notes", 2026, false, input, version);
        ResponseEntity<ScenarioDto> updated = call(alice, HttpMethod.PUT, "/simulators/scenarios/" + scenarioId, updateReq, ScenarioDto.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody()).isNotNull();
        assertThat(updated.getBody().name()).isEqualTo("SASU 2026 Updated");

        // Export CPA PDF and CSV
        ResponseEntity<byte[]> pdf = call(alice, HttpMethod.POST, "/simulators/scenarios/" + scenarioId + "/export/pdf?language=FR",
            null, byte[].class);
        assertThat(pdf.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pdf.getBody()).isNotNull().startsWith("%PDF".getBytes());

        ResponseEntity<String> csv = call(alice, HttpMethod.POST, "/simulators/scenarios/" + scenarioId + "/export/csv",
            null, String.class);
        assertThat(csv.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(csv.getBody()).contains("SASU_IS").contains("net_cash_monthly");

        // AI review (deterministic fallback when AI is disabled)
        ResponseEntity<String> aiReview = call(alice, HttpMethod.POST, "/simulators/scenarios/" + scenarioId + "/ai-review",
            null, String.class);
        assertThat(aiReview.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(aiReview.getBody()).contains("cpaQuestions").contains("summary");

        // GDPR export contains simulationScenarios
        ResponseEntity<String> gdpr = call(alice, HttpMethod.GET, "/users/export", null, String.class);
        assertThat(gdpr.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(gdpr.getBody()).contains("simulationScenarios").contains("SASU 2026 Updated");

        // Delete scenario
        assertThat(call(alice, HttpMethod.DELETE, "/simulators/scenarios/" + scenarioId, null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
    }
}
