package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.CashflowDtos;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.CashflowForecastService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

/** 12-Month Rolling Cashflow, Tax Provisioning and Runway Simulator API. */
@RestController
@RequestMapping("/finance/cashflow")
@RequiredArgsConstructor
@Validated
@Tag(name = "Cashflow", description = "12-month rolling cashflow forecast, tax provisioning reserve and what-if runway simulator")
public class FinanceCashflowController {

    private final CashflowForecastService cashflow;
    private final AccessGuard accessGuard;

    @Operation(summary = "Compute 12-month rolling cashflow forecast and tax provisioning reserve")
    @GetMapping
    public CashflowDtos.CashflowForecast forecast(
            @RequestParam(defaultValue = "12") @Min(3) @Max(24) int months,
            @RequestParam(defaultValue = "0") @DecimalMin("0") @jakarta.validation.constraints.DecimalMax("100000000") BigDecimal startingBalance) {
        return cashflow.forecast(accessGuard.requireWorkspace(null), months, startingBalance);
    }

    @Operation(summary = "Simulate baseline vs what-if cashflow overrides without mutating workspace data")
    @PostMapping("/simulate")
    public CashflowDtos.SimulationResponse simulate(@Valid @RequestBody CashflowDtos.SimulationRequest request) {
        return cashflow.simulate(accessGuard.requireWorkspace(null), request);
    }
}
