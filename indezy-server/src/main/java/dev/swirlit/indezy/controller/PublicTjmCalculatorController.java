package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.service.RecentAttempts;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComparisonResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.ReverseTjmResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorEngine;
import dev.swirlit.indezy.util.ClientAddress;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * Public SEO TJM <-> Net-Income & Legal Status Simulator endpoint (no account required, rate-limited per IP),
 * powered by {@link SimulatorEngine} and 2026 official French tax parameters.
 */
@RestController
@RequestMapping("/public/calculators")
@RequiredArgsConstructor
@Tag(name = "Public Calculators", description = "Account-free TJM <-> net income and legal-status comparison calculator")
public class PublicTjmCalculatorController {

    private static final int REQUESTS_PER_MINUTE = 60;
    private static final List<LegalStatus> PUBLIC_STATUSES = List.of(
        LegalStatus.MICRO_BNC,
        LegalStatus.EI_IR,
        LegalStatus.EURL_IS,
        LegalStatus.SASU_IS,
        LegalStatus.PORTAGE
    );

    private final SimulatorEngine engine;
    private final Clock clock;
    private final RecentAttempts limiter = new RecentAttempts(REQUESTS_PER_MINUTE, Duration.ofMinutes(1), 5_000);

    public record PublicTjmRequest(
        @Min(2025) @Max(2030) Integer taxYear,
        @DecimalMin("50") @DecimalMax("10000") BigDecimal tjm,
        @Min(20) @Max(300) Integer billedDays,
        @DecimalMin("0") @DecimalMax("200000") BigDecimal annualExpenses,
        @DecimalMin("0") @DecimalMax("1") BigDecimal sasuSalaryShare,
        @DecimalMin("500") @DecimalMax("50000") BigDecimal targetNetMonthly) {
    }

    public record PublicTjmResponse(
        int taxYear,
        ComparisonResponse comparison,
        ReverseTjmResult reverse) {
    }

    @PostMapping("/tjm")
    @Operation(summary = "Compare Micro, EI, EURL, SASU and Portage net take-home pay from TJM or target net monthly income")
    public ResponseEntity<PublicTjmResponse> calculate(@Valid @RequestBody PublicTjmRequest req, HttpServletRequest http) {
        String ip = ClientAddress.of(http);
        if (!limiter.tryAcquire(ip, clock.instant())) {
            throw new TooManyRequestsException("Too many calculations from this address; try again in a minute.", Duration.ofMinutes(1));
        }
        int year = req.taxYear() != null ? req.taxYear() : 2026;
        BigDecimal tjm = req.tjm() != null ? req.tjm() : new BigDecimal("600");
        int days = req.billedDays() != null ? req.billedDays() : 210;
        BigDecimal exp = req.annualExpenses() != null ? req.annualExpenses() : new BigDecimal("7200");
        BigDecimal salaryShare = req.sasuSalaryShare() != null ? req.sasuSalaryShare() : new BigDecimal("0.40");

        ExpensesInput expenses = new ExpensesInput(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, exp, BigDecimal.ZERO,
            0, 5, false, BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, true, 1, 0, false,
            BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 3, BigDecimal.ZERO, null,
            BigDecimal.ZERO, 0, true);
        RemunerationInput d = RemunerationInput.DEFAULT;
        RemunerationInput rem = new RemunerationInput(
            salaryShare, d.distributeDividends(), d.preferBaremeForDividends(), d.shareCapital(), d.ccaBalance(),
            d.ccaInterestRate(), d.accidentWorkRate(), d.portageFeeRate(), d.portageFeeMonthlyCap(), d.portageExpenseShare(),
            d.acreEligible(), d.acreRateOverride(), d.areDailyAmount(), d.areRemainingDays(), d.areMode(),
            d.hasEmployee(), d.employeeAnnualGross());
        SimulationInput input = new SimulationInput(
            year, tjm, days, BigDecimal.ZERO, false, LegalStatus.SASU_IS,
            HouseholdInput.DEFAULT, expenses, rem, OptimizationsInput.DEFAULT, null, null);

        ComparisonResponse comparison = engine.compare(input, PUBLIC_STATUSES);
        ReverseTjmResult reverse = req.targetNetMonthly() != null ? engine.reverseTjm(input, req.targetNetMonthly()) : null;
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(new PublicTjmResponse(year, comparison, reverse));
    }
}
