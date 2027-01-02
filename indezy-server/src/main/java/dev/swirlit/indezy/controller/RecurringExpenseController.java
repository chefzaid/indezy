package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ConfirmForwardedRequest;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ConfirmRecurringRequest;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ForwardedDraftView;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ForwardingAddress;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.MealAllowanceBreakdown;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.RecurringView;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.RecurringWrite;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.RecurringExpenseService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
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

/** Recurring expenses (abonnements), forwarded email receipts, and solo-meal deductible helper API. */
@RestController
@RequestMapping("/expenses")
@RequiredArgsConstructor
@Validated
@Tag(name = "Expenses Automation", description = "Recurring expenses, email-to-expense forwarding and meal allowances")
public class RecurringExpenseController {

    private final RecurringExpenseService service;
    private final AccessGuard accessGuard;

    @GetMapping("/recurring")
    @Operation(summary = "List recurring expense templates")
    public List<RecurringView> listRecurring() {
        return service.listRecurring(accessGuard.requireWorkspace(null));
    }

    @PostMapping("/recurring")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a recurring expense template")
    public RecurringView createRecurring(@Valid @RequestBody RecurringWrite request) {
        return service.createRecurring(accessGuard.requireWorkspace(null), request);
    }

    @PutMapping("/recurring/{id}")
    @Operation(summary = "Update a recurring expense template")
    public RecurringView updateRecurring(@PathVariable Long id, @Valid @RequestBody RecurringWrite request) {
        return service.updateRecurring(accessGuard.requireWorkspace(null), id, request);
    }

    @DeleteMapping("/recurring/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a recurring expense template")
    public void deleteRecurring(@PathVariable Long id, @RequestParam(required = false) Long version) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        if (version != null) {
            service.deleteRecurring(freelanceId, id, version);
        } else {
            service.deleteRecurring(freelanceId, id);
        }
    }

    @PostMapping("/recurring/{id}/confirm")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Confirm a recurring expense for a month, creating a real Expense idempotently")
    public ExpenseDtos.Expense confirmRecurring(@PathVariable Long id,
                                                @Valid @RequestBody(required = false) ConfirmRecurringRequest request) {
        return service.confirmRecurring(accessGuard.requireWorkspace(null), id, request);
    }

    @GetMapping("/forwarding-address")
    @Operation(summary = "Get the workspace's dedicated email-to-expense forwarding address")
    public ForwardingAddress forwardingAddress() {
        return service.forwardingAddress(SecurityUtils.getCurrentUserId(), false);
    }

    @PostMapping("/forwarding-address/rotate")
    @Operation(summary = "Rotate the workspace's email-to-expense forwarding token")
    public ForwardingAddress rotateForwardingAddress(
            @org.springframework.web.bind.annotation.RequestParam(required = false) Long version) {
        return service.forwardingAddress(SecurityUtils.getCurrentUserId(), true, version);
    }

    @GetMapping("/forwarded")
    @Operation(summary = "List pending forwarded receipt drafts awaiting review")
    public List<ForwardedDraftView> listForwarded() {
        return service.listPendingForwarded(accessGuard.requireWorkspace(null));
    }

    @PostMapping("/forwarded/{id}/confirm")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Confirm a forwarded receipt draft into a saved Expense")
    public ExpenseDtos.Expense confirmForwarded(@PathVariable Long id,
                                                @Valid @RequestBody(required = false) ConfirmForwardedRequest request) {
        return service.confirmForwarded(accessGuard.requireWorkspace(null), id, request);
    }

    @PostMapping("/forwarded/{id}/dismiss")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Dismiss a forwarded receipt draft")
    public void dismissForwarded(@PathVariable Long id, @RequestParam(required = false) Long version) {
        service.dismissForwarded(accessGuard.requireWorkspace(null), id, version);
    }

    @GetMapping("/meal-allowance")
    @Operation(summary = "Calculate official 2026 French deductible share for a solo meal receipt")
    public MealAllowanceBreakdown mealAllowance(@RequestParam @DecimalMin("0") @DecimalMax("100000") BigDecimal amount) {
        return service.mealAllowance(amount);
    }
}
