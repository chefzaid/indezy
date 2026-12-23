package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ConfirmForwardedRequest;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ConfirmRecurringRequest;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ForwardedDraftView;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ForwardingAddress;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.MealAllowanceBreakdown;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.RecurringView;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.RecurringWrite;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.ExpenseFrequency;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.RecurringExpenseService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class RecurringExpensesIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired private RecurringExpenseService recurringService;
    @Autowired private UserRepository userRepo;

    @Test
    void recurringCrudIdempotentConfirmMealAllowanceAndForwardedReceiptFlow() {
        // 1. Recurring subscription CRUD + idempotent confirm
        ResponseEntity<RecurringView> created = call(alice, HttpMethod.POST, "/expenses/recurring",
            new RecurringWrite("JetBrains All Products", ExpenseCategory.SOFTWARE, new BigDecimal("29.88"),
                new BigDecimal("20.0"), ExpenseFrequency.MONTHLY, 5, null, false, true, null),
            RecurringView.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        RecurringView rec = created.getBody();
        assertThat(rec).isNotNull();
        assertThat(rec.dueThisMonth()).isTrue();

        ResponseEntity<ExpenseDtos.Expense> confirmed = call(alice, HttpMethod.POST,
            "/expenses/recurring/" + rec.id() + "/confirm", new ConfirmRecurringRequest("2026-12", null),
            ExpenseDtos.Expense.class);
        assertThat(confirmed.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(confirmed.getBody()).isNotNull();
        assertThat(confirmed.getBody().amount()).isEqualByComparingTo("29.88");
        assertThat(confirmed.getBody().vat()).isEqualByComparingTo("4.98");

        // Second confirmation for same month is rejected cleanly
        ResponseEntity<String> duplicate = call(alice, HttpMethod.POST,
            "/expenses/recurring/" + rec.id() + "/confirm", new ConfirmRecurringRequest("2026-12", null), String.class);
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Bob cannot access Alice's recurring expense
        ResponseEntity<String> bobAttempt = call(bob, HttpMethod.DELETE, "/expenses/recurring/" + rec.id(), null, String.class);
        assertThat(bobAttempt.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 2. Meal allowance 2026 DGFiP math: receipt 18.00 -> 18.00 - 5.45 = 12.55; receipt 30.00 -> 21.10 - 5.45 = 15.65
        ResponseEntity<MealAllowanceBreakdown> meal18 = call(alice, HttpMethod.GET,
            "/expenses/meal-allowance?amount=18.00", null, MealAllowanceBreakdown.class);
        assertThat(meal18.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(meal18.getBody().deductibleAmount()).isEqualByComparingTo("12.55");

        ResponseEntity<MealAllowanceBreakdown> meal30 = call(alice, HttpMethod.GET,
            "/expenses/meal-allowance?amount=30.00", null, MealAllowanceBreakdown.class);
        assertThat(meal30.getBody().deductibleAmount()).isEqualByComparingTo("15.65");

        // 3. Forwarding address + email ingestion + confirm
        ResponseEntity<ForwardingAddress> addr = call(alice, HttpMethod.GET, "/expenses/forwarding-address",
            null, ForwardingAddress.class);
        assertThat(addr.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(addr.getBody().address()).startsWith("expenses+");

        User aliceUser = userRepo.findByEmail(aliceEmail).orElseThrow();
        boolean ingested = recurringService.ingestForwardedEmail(aliceUser, "resend-email-999",
            "billing@ovh.com", new ResendMailer.Received("billing@ovh.com", "Facture OVHcloud", "Total TTC : 48.00 €"));
        assertThat(ingested).isTrue();
        // Idempotent duplicate email_id ignored
        assertThat(recurringService.ingestForwardedEmail(aliceUser, "resend-email-999",
            "billing@ovh.com", new ResendMailer.Received("billing@ovh.com", "Facture OVHcloud", "Total TTC : 48.00 €"))).isFalse();

        ResponseEntity<ForwardedDraftView[]> pending = call(alice, HttpMethod.GET, "/expenses/forwarded",
            null, ForwardedDraftView[].class);
        assertThat(pending.getBody()).hasSize(1);
        assertThat(pending.getBody()[0].category()).isEqualTo(ExpenseCategory.SOFTWARE);
        assertThat(pending.getBody()[0].amountTtc()).isEqualByComparingTo("48.00");

        ResponseEntity<ExpenseDtos.Expense> confirmedFwd = call(alice, HttpMethod.POST,
            "/expenses/forwarded/" + pending.getBody()[0].id() + "/confirm",
            new ConfirmForwardedRequest(null, null, null, null, null, null, false),
            ExpenseDtos.Expense.class);
        assertThat(confirmedFwd.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(confirmedFwd.getBody().amount()).isEqualByComparingTo("48.00");
    }
}
