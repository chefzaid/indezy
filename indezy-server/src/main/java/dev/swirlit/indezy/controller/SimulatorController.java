package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.simulator.SimulatorDtos;
import dev.swirlit.indezy.simulator.SimulatorEngine;
import dev.swirlit.indezy.simulator.SimulatorScenarioService;
import dev.swirlit.indezy.tax.TaxParametersRegistry;
import dev.swirlit.indezy.tax.TaxYearRules;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

/** Comprehensive French freelance financial, legal-status and fiscal-optimization simulators API. */
@RestController
@RequestMapping("/simulators")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Simulators", description = "French freelance financial, status comparator, optimization lab, ARE/ARCE, Holding/SCI and multi-year trajectory simulators")
public class SimulatorController {

    private final SimulatorEngine engine;
    private final SimulatorScenarioService scenarios;
    private final AccessGuard accessGuard;

    @Operation(summary = "Compare multiple French legal statuses side-by-side")
    @PostMapping("/compare")
    public SimulatorDtos.ComparisonResponse compare(@Valid @RequestBody SimulatorDtos.CompareRequest request) {
        return engine.compare(request.input(), request.statuses());
    }

    @Operation(summary = "Run a single-status detailed financial and fiscal simulation")
    @PostMapping("/simulate")
    public SimulatorDtos.SimulationResult simulate(@Valid @RequestBody SimulatorDtos.SimulationInput input) {
        return engine.simulate(input);
    }

    @Operation(summary = "Simulate detailed professional expenses, VAT recovery and true net personal cost after tax")
    @PostMapping("/expenses")
    public SimulatorDtos.ExpensesBreakdown simulateExpenses(@Valid @RequestBody SimulatorDtos.SimulationInput input) {
        return engine.evaluateExpenses(input);
    }

    @Operation(summary = "Compare Indemnités Kilométriques (IK) vs Company Vehicle (EV 70% AEN, AND, TVS)")
    @PostMapping("/vehicle")
    public SimulatorDtos.VehicleComparison compareVehicle(@Valid @RequestBody SimulatorDtos.SimulationInput input) {
        return engine.compareVehicleOptions(input);
    }

    @Operation(summary = "Compute exact marginal gains per active lever and ranked next optimization recommendations")
    @PostMapping("/levers")
    public SimulatorDtos.LeversAnalysis analyzeLevers(@Valid @RequestBody SimulatorDtos.SimulationInput input) {
        return engine.analyzeLevers(input);
    }

    @Operation(summary = "Sweep salary/dividend ratios 0..100% + statutory breakpoints for curve visualization")
    @PostMapping("/sweep")
    public SimulatorDtos.SweepResponse sweep(@Valid @RequestBody SimulatorDtos.SimulationInput input) {
        return engine.sweepSalaryDividend(input);
    }

    @Operation(summary = "Compute status crossover curves across 40k..260k EUR annual revenue")
    @PostMapping("/crossover")
    public SimulatorDtos.CrossoverResponse crossover(@Valid @RequestBody SimulatorDtos.CrossoverRequest request) {
        return engine.computeCrossover(request.input(), request.statuses());
    }

    @Operation(summary = "Auto-optimize salary/dividend mix and dividend tax mode for a chosen objective")
    @PostMapping("/optimize")
    public SimulatorDtos.OptimizeResponse optimize(@Valid @RequestBody SimulatorDtos.OptimizeRequest request) {
        return engine.autoOptimize(request.input(), request.objective());
    }

    @Operation(summary = "Compute required TJM per status for a target net monthly income")
    @PostMapping("/reverse")
    public SimulatorDtos.ReverseTjmResult reverse(@Valid @RequestBody SimulatorDtos.ReverseRequest request) {
        BigDecimal target = request.targetNetMonthly() == null ? new BigDecimal("5000") : request.targetNetMonthly();
        return engine.reverseTjm(request.input(), target);
    }

    @Operation(summary = "Compare France Travail Maintien ARE vs ARCE (60%) over 12 to 36 months")
    @PostMapping("/are-arce")
    public SimulatorDtos.AreArceComparison areArce(@Valid @RequestBody SimulatorDtos.AreArceRequest request) {
        return engine.compareAreArce(request.input(), request.horizonMonths() == null ? 24 : request.horizonMonths());
    }

    @Operation(summary = "Evaluate net financial ROI of hiring 1 part-time employee to unlock May/CSE & PEE/PERCOL")
    @PostMapping("/staff-roi")
    public SimulatorDtos.StaffRoiResult staffRoi(@Valid @RequestBody SimulatorDtos.SimulationInput input) {
        return engine.evaluateStaffRoi(input);
    }

    @Operation(summary = "Model Operating Co -> Holding (Mère-Fille / Intégration Fiscale) -> SCI & break-even")
    @PostMapping("/holding")
    public SimulatorDtos.HoldingProjection holding(@Valid @RequestBody SimulatorDtos.SimulationInput input) {
        return engine.evaluateHolding(input);
    }

    @Operation(summary = "Project cumulative cash, treasury and retirement quarters over 3 to 10 years")
    @PostMapping("/project")
    public SimulatorDtos.MultiYearProjection project(@Valid @RequestBody SimulatorDtos.MultiYearRequest request) {
        return engine.projectMultiYear(request.baseInput(), request.steps());
    }

    @Operation(summary = "Prefill simulator inputs from the authenticated workspace's active missions, expenses and billing settings")
    @GetMapping("/prefill")
    public SimulatorDtos.PrefillResponse prefill() {
        return scenarios.prefill(accessGuard.requireWorkspace(null));
    }

    @Operation(summary = "Official French tax and social parameters for a calendar year")
    @GetMapping("/parameters/{year}")
    public TaxYearRules parameters(@PathVariable @jakarta.validation.constraints.Min(2020) @jakarta.validation.constraints.Max(2100) int year) {
        return TaxParametersRegistry.of(year);
    }

    @Operation(summary = "List saved simulation scenarios of the workspace")
    @GetMapping("/scenarios")
    public List<SimulatorDtos.ScenarioDto> listScenarios() {
        return scenarios.list(accessGuard.requireWorkspace(null));
    }

    @Operation(summary = "Get one saved simulation scenario")
    @GetMapping("/scenarios/{id}")
    public SimulatorDtos.ScenarioDto getScenario(@PathVariable Long id) {
        return scenarios.get(accessGuard.requireWorkspace(null), id);
    }

    @Operation(summary = "Save a new simulation scenario")
    @PostMapping("/scenarios")
    @ResponseStatus(HttpStatus.CREATED)
    public SimulatorDtos.ScenarioDto createScenario(@Valid @RequestBody SimulatorDtos.ScenarioRequest request) {
        return scenarios.create(accessGuard.requireWorkspace(null), request);
    }

    @Operation(summary = "Update a saved simulation scenario")
    @PutMapping("/scenarios/{id}")
    public SimulatorDtos.ScenarioDto updateScenario(@PathVariable Long id, @Valid @RequestBody SimulatorDtos.ScenarioRequest request) {
        return scenarios.update(accessGuard.requireWorkspace(null), id, request);
    }

    @Operation(summary = "Delete a saved simulation scenario")
    @DeleteMapping("/scenarios/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteScenario(@PathVariable Long id, @RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        if (version != null) {
            scenarios.delete(freelanceId, id, version);
        } else {
            scenarios.delete(freelanceId, id);
        }
    }

    @Operation(summary = "Export a CPA / Accountant Briefing PDF for a saved scenario")
    @PostMapping("/scenarios/{id}/export/pdf")
    public ResponseEntity<byte[]> exportPdf(@PathVariable Long id,
                                            @RequestParam(defaultValue = "FR") DocumentLanguage language) {
        return PdfResponses.attachment(scenarios.exportPdf(accessGuard.requireWorkspace(null), id, language));
    }

    @Operation(summary = "Export a comparison CSV table for a saved scenario")
    @PostMapping("/scenarios/{id}/export/csv")
    public ResponseEntity<byte[]> exportCsv(@PathVariable Long id) {
        byte[] csv = scenarios.exportCsv(accessGuard.requireWorkspace(null), id);
        return DocumentResponses.of("indezy-simulation-" + id + ".csv", "text/csv;charset=UTF-8", csv, false);
    }

    @Operation(summary = "Run an optional AI fiscal briefing and trap check on a saved scenario")
    @PostMapping("/scenarios/{id}/ai-review")
    public SimulatorDtos.AiReviewResponse aiReview(@PathVariable Long id) {
        Long workspace = accessGuard.requireWorkspace(null);
        return scenarios.aiReview(SecurityUtils.getCurrentUserId(), workspace, id);
    }
}
