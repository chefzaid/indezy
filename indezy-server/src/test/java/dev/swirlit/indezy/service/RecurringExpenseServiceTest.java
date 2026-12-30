package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ConfirmForwardedRequest;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ConfirmRecurringRequest;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ForwardingAddress;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.MealAllowanceBreakdown;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.RecurringView;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.RecurringWrite;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.ForwardedExpenseDraft;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.RecurringExpense;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.ExpenseFrequency;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.ForwardedExpenseDraftRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.RecurringExpenseRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecurringExpenseServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneId.of("Europe/Paris"));

    @Mock
    private RecurringExpenseRepository recurringRepo;
    @Mock
    private ForwardedExpenseDraftRepository forwardedRepo;
    @Mock
    private ExpenseRepository expenseRepo;
    @Mock
    private ExpenseReceiptRepository receiptRepo;
    @Mock
    private ProjectRepository projectRepo;
    @Mock
    private UserRepository userRepo;
    @Mock
    private FreelanceRepository freelanceRepo;
    @Mock
    private MailProperties mailProperties;

    private RecurringExpenseService service;
    private Freelance freelance;
    private Project project;

    @BeforeEach
    void setUp() {
        service = new RecurringExpenseService(recurringRepo, forwardedRepo, expenseRepo, receiptRepo,
            projectRepo, userRepo, freelanceRepo, mailProperties, FIXED_CLOCK);
        freelance = new Freelance();
        freelance.setId(1L);
        freelance.setEmail("dev@indezy.test");
        project = new Project();
        project.setId(10L);
        project.setFreelance(freelance);
        project.setRole("Architecte Java");
        lenient().when(expenseRepo.save(any())).thenAnswer(inv -> {
            Expense e = inv.getArgument(0);
            e.setId(50L);
            return e;
        });
        lenient().when(recurringRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(recurringRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(forwardedRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void crudAndConfirmRecurringCoverValidationOptimisticLockAndReceiptLink() {
        when(projectRepo.findById(10L)).thenReturn(Optional.of(project));
        when(projectRepo.findById(99L)).thenReturn(Optional.empty());

        RecurringWrite badProj = new RecurringWrite("AWS", ExpenseCategory.SOFTWARE, new BigDecimal("50"),
            new BigDecimal("20"), ExpenseFrequency.MONTHLY, 5, 99L, true, true, null);
        assertThatThrownBy(() -> service.createRecurring(1L, badProj)).isInstanceOf(ResourceNotFoundException.class);

        RecurringWrite createReq = new RecurringWrite("  GitHub Copilot  ", ExpenseCategory.SOFTWARE,
            new BigDecimal("24.00"), new BigDecimal("20"), ExpenseFrequency.MONTHLY, null, 10L, true, true, null);
        RecurringView created = service.createRecurring(1L, createReq);
        assertThat(created.label()).isEqualTo("GitHub Copilot");
        assertThat(created.dayOfMonth()).isEqualTo(1);
        assertThat(created.rebillable()).isTrue();
        assertThat(created.dueThisMonth()).isTrue();

        RecurringExpense stored = new RecurringExpense();
        stored.setId(7L);
        stored.setFreelanceId(1L);
        stored.setVersion(3L);
        stored.setLabel("Old");
        stored.setCategory(ExpenseCategory.SOFTWARE);
        stored.setAmountTtc(new BigDecimal("120.00"));
        stored.setVatRate(new BigDecimal("20.0"));
        stored.setFrequency(ExpenseFrequency.MONTHLY);
        stored.setDayOfMonth(28);
        stored.setProjectId(10L);
        stored.setRebillable(true);
        stored.setActive(true);

        when(recurringRepo.findById(7L)).thenReturn(Optional.of(stored));
        RecurringWrite staleReq = new RecurringWrite("Updated", ExpenseCategory.SOFTWARE, new BigDecimal("120"),
            BigDecimal.ZERO, ExpenseFrequency.QUARTERLY, 10, null, false, false, 1L);
        assertThatThrownBy(() -> service.updateRecurring(1L, 7L, staleReq))
            .isInstanceOf(OptimisticLockingFailureException.class);

        RecurringWrite validUpdate = new RecurringWrite("Updated", ExpenseCategory.SOFTWARE, new BigDecimal("120"),
            new BigDecimal("20"), ExpenseFrequency.MONTHLY, 28, 10L, true, true, 3L);
        assertThat(service.updateRecurring(1L, 7L, validUpdate).label()).isEqualTo("Updated");

        // Confirm with receipt linking + duplicate month guard
        ExpenseReceiptRepository.Summary recSummary = org.mockito.Mockito.mock(ExpenseReceiptRepository.Summary.class);
        when(recSummary.getId()).thenReturn(88L);
        when(recSummary.getFileName()).thenReturn("rec.pdf");
        when(recSummary.getContentType()).thenReturn("application/pdf");
        when(recSummary.getSizeBytes()).thenReturn(128L);
        when(receiptRepo.attachIfOwnedAndFree(88L, 1L, 50L)).thenReturn(1);
        when(receiptRepo.findSummary(88L, 1L)).thenReturn(Optional.of(recSummary));

        ExpenseDtos.Expense confirmed = service.confirmRecurring(1L, 7L, new ConfirmRecurringRequest("2026-02", 88L));
        assertThat(confirmed.amount()).isEqualByComparingTo("120.00");
        assertThat(confirmed.vat()).isEqualByComparingTo("20.00");
        assertThat(confirmed.receipt()).isNotNull();
        assertThat(confirmed.receipt().id()).isEqualTo(88L);
        verify(receiptRepo).attachIfOwnedAndFree(88L, 1L, 50L);

        assertThatThrownBy(() -> service.confirmRecurring(1L, 7L, new ConfirmRecurringRequest("2026-02", null)))
            .isInstanceOf(InvalidStateException.class);

        // Confirm default current month (null request)
        ExpenseDtos.Expense current = service.confirmRecurring(1L, 7L, null);
        assertThat(current.spentOn()).isEqualTo(LocalDate.of(2026, 6, 28));
        assertThat(stored.getLastGeneratedMonth()).isEqualTo("2026-06");

        // Malformed month throws 400 IllegalArgumentException (not 500 DateTimeParseException)
        assertThatThrownBy(() -> service.confirmRecurring(1L, 7L, new ConfirmRecurringRequest("2026-13", null)))
            .isInstanceOf(IllegalArgumentException.class);

        // Backfilling an earlier month (2026-05) must NOT regress lastGeneratedMonth backwards from 2026-06
        service.confirmRecurring(1L, 7L, new ConfirmRecurringRequest("2026-05", null));
        assertThat(stored.getLastGeneratedMonth()).isEqualTo("2026-06");
        assertThat(RecurringExpenseService.isDueForMonth(stored, YearMonth.of(2026, 6))).isFalse();

        when(recurringRepo.findByFreelanceIdOrderByActiveDescLabelAsc(1L)).thenReturn(List.of(stored));
        assertThat(service.listRecurring(1L)).hasSize(1);
        when(recurringRepo.findByFreelanceIdAndActiveTrue(1L)).thenReturn(List.of(stored));
        assertThat(service.activeForCashflow(1L)).hasSize(1);

        service.deleteRecurring(1L, 7L);
        verify(recurringRepo).delete(stored);
    }

    @Test
    void forwardingAddressAndIngestCoverCategoriesAmountsAndEdgeCases() {
        User user = new User();
        user.setId(5L);
        user.setEmail("dev@indezy.test");
        when(userRepo.findById(5L)).thenReturn(Optional.of(user));
        when(mailProperties.replies()).thenReturn(true);
        when(mailProperties.replyDomain()).thenReturn("replies.swirlit.dev");

        ForwardingAddress addr = service.forwardingAddress(5L, false);
        assertThat(addr.enabled()).isTrue();
        assertThat(addr.address()).startsWith("expenses+").endsWith("@replies.swirlit.dev");
        String firstToken = user.getExpenseForwardToken();
        assertThat(service.forwardingAddress(5L, true).address()).doesNotContain(firstToken);

        when(mailProperties.replies()).thenReturn(false);
        assertThat(service.forwardingAddress(5L, false).enabled()).isFalse();

        when(userRepo.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.forwardingAddress(99L, false)).isInstanceOf(ResourceNotFoundException.class);

        // Ingest edge cases: blank emailId, duplicate, missing freelance
        assertThat(service.ingestForwardedEmail(user, "  ", "a@b.fr", null)).isFalse();
        when(forwardedRepo.existsByInboundEmailId("dup")).thenReturn(true);
        assertThat(service.ingestForwardedEmail(user, "dup", "a@b.fr", null)).isFalse();
        when(forwardedRepo.existsByInboundEmailId("no-fl")).thenReturn(false);
        when(freelanceRepo.findByEmail("dev@indezy.test")).thenReturn(Optional.empty());
        assertThat(service.ingestForwardedEmail(user, "no-fl", "a@b.fr", null)).isFalse();

        // Ingest all inferred categories & amount patterns
        when(freelanceRepo.findByEmail("dev@indezy.test")).thenReturn(Optional.of(freelance));
        List<String[]> samples = List.of(
            new String[]{"e1", "Billet TGV SNCF", "Total: 89,50 €"},
            new String[]{"e2", "Uber course", "Montant 24.00 EUR"},
            new String[]{"e3", "Pass Navigo", "86.40 €"},
            new String[]{"e4", "Hôtel Ibis", "Facture 115 EUR"},
            new String[]{"e5", "Restaurant Midi", "Paid 18,90€"},
            new String[]{"e6", "Facture Orange Fibre", "Amount 39.99"},
            new String[]{"e7", "GitHub Pro SaaS", "19 EUR"},
            new String[]{"e8", "Qonto Banque", "9.00 €"},
            new String[]{"e9", "Hiscox RC Pro Assurance", "45 eur"},
            new String[]{"e10", "", "No amount here"},
            new String[]{"e11", "Facture n° 2026-0042", "Total TTC : 49,90 €"}
        );
        for (String[] s : samples) {
            when(forwardedRepo.existsByInboundEmailId(s[0])).thenReturn(false);
            boolean ok = service.ingestForwardedEmail(user, s[0], "vendor@test.fr",
                new ResendMailer.Received("vendor@test.fr", s[1], s[2]));
            assertThat(ok).isTrue();
        }
        ArgumentCaptor<ForwardedExpenseDraft> cap = ArgumentCaptor.forClass(ForwardedExpenseDraft.class);
        verify(forwardedRepo, atLeastOnce()).save(cap.capture());
        assertThat(cap.getAllValues()).extracting(ForwardedExpenseDraft::getCategory).contains(
            ExpenseCategory.TRAIN, ExpenseCategory.TAXI, ExpenseCategory.PUBLIC_TRANSPORT,
            ExpenseCategory.ACCOMMODATION, ExpenseCategory.MEALS, ExpenseCategory.PHONE_INTERNET,
            ExpenseCategory.SOFTWARE, ExpenseCategory.BANK_FEES, ExpenseCategory.INSURANCE, ExpenseCategory.OTHER);
        assertThat(cap.getAllValues()).filteredOn(d -> "e11".equals(d.getInboundEmailId()))
            .singleElement()
            .satisfies(d -> assertThat(d.getAmountTtc()).isEqualByComparingTo("49.90"));
    }

    @Test
    void confirmDismissForwardedMealAllowanceAndIsDueForMonth() {
        ForwardedExpenseDraft draft = new ForwardedExpenseDraft();
        draft.setId(30L);
        draft.setFreelanceId(1L);
        draft.setSpentOn(LocalDate.of(2026, 6, 10));
        draft.setLabel("SNCF");
        draft.setCategory(ExpenseCategory.TRAIN);
        draft.setAmountTtc(new BigDecimal("80.00"));
        draft.setVatRate(BigDecimal.ZERO);
        draft.setStatus(ForwardedExpenseDraft.Status.PENDING_REVIEW);

        when(forwardedRepo.findById(30L)).thenReturn(Optional.of(draft));
        when(forwardedRepo.findByFreelanceIdAndStatusOrderBySpentOnDescIdDesc(1L, ForwardedExpenseDraft.Status.PENDING_REVIEW))
            .thenReturn(List.of(draft));
        when(forwardedRepo.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(draft));

        assertThat(service.listPendingForwarded(1L)).hasSize(1);
        assertThat(service.exportForwarded(1L)).hasSize(1);

        // Zero amount rejected
        draft.setAmountTtc(null);
        assertThatThrownBy(() -> service.confirmForwarded(1L, 30L, null)).isInstanceOf(InvalidStateException.class);

        // Valid confirm with overrides
        when(projectRepo.findById(10L)).thenReturn(Optional.of(project));
        ConfirmForwardedRequest req = new ConfirmForwardedRequest(
            LocalDate.of(2026, 6, 11), "Train Lyon", ExpenseCategory.TRAIN,
            new BigDecimal("95.00"), BigDecimal.ZERO, 10L, true);
        ExpenseDtos.Expense saved = service.confirmForwarded(1L, 30L, req);
        assertThat(saved.label()).isEqualTo("Train Lyon");
        assertThat(draft.getStatus()).isEqualTo(ForwardedExpenseDraft.Status.CONFIRMED);

        // Already confirmed rejected for both confirm and dismiss
        assertThatThrownBy(() -> service.confirmForwarded(1L, 30L, req)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.dismissForwarded(1L, 30L)).isInstanceOf(InvalidStateException.class);

        // Dismiss succeeds on PENDING_REVIEW draft
        draft.setStatus(ForwardedExpenseDraft.Status.PENDING_REVIEW);
        service.dismissForwarded(1L, 30L);
        assertThat(draft.getStatus()).isEqualTo(ForwardedExpenseDraft.Status.DISMISSED);

        // Meal allowance
        MealAllowanceBreakdown meal = service.mealAllowance(new BigDecimal("18.00"));
        assertThat(meal.deductibleAmount()).isPositive();
        assertThat(service.mealAllowance(null).receiptTtc()).isEqualByComparingTo("0.00");

        // isDueForMonth branches
        RecurringExpense r = new RecurringExpense();
        r.setActive(false);
        assertThat(RecurringExpenseService.isDueForMonth(r, YearMonth.of(2026, 6))).isFalse();
        r.setActive(true);
        r.setLastGeneratedMonth(null);
        assertThat(RecurringExpenseService.isDueForMonth(r, YearMonth.of(2026, 6))).isTrue();
        r.setFrequency(ExpenseFrequency.QUARTERLY);
        r.setLastGeneratedMonth("2026-04");
        assertThat(RecurringExpenseService.isDueForMonth(r, YearMonth.of(2026, 6))).isFalse();
        assertThat(RecurringExpenseService.isDueForMonth(r, YearMonth.of(2026, 7))).isTrue();
        r.setFrequency(ExpenseFrequency.ANNUAL);
        r.setLastGeneratedMonth("2025-06");
        assertThat(RecurringExpenseService.isDueForMonth(r, YearMonth.of(2026, 6))).isTrue();
        r.setLastGeneratedMonth("invalid-ym");
        assertThat(RecurringExpenseService.isDueForMonth(r, YearMonth.of(2026, 6))).isTrue();
    }

    @Test
    void ingestParsesFrenchThousandsPrefixCurrencyAndAvoidsFreelanceOrTrainingFalseMatches() {
        User user = new User();
        user.setId(5L);
        user.setEmail("dev@indezy.test");
        when(freelanceRepo.findByEmail("dev@indezy.test")).thenReturn(Optional.of(freelance));
        when(forwardedRepo.existsByInboundEmailId(any())).thenReturn(false);

        // French space/NBSP thousands + "Freelance" must NOT misclassify GitHub/Qonto/Hiscox as PHONE_INTERNET
        assertThat(service.ingestForwardedEmail(user, "f1", "billing@github.com",
            new ResendMailer.Received("billing@github.com", "Facture GitHub Copilot — Freelance SASU", "Total TTC : 1\u00a0250,00 €"))).isTrue();
        // Prefix € / EUR without keyword + Qonto Freelance
        assertThat(service.ingestForwardedEmail(user, "f2", "noreply@qonto.com",
            new ResendMailer.Received("noreply@qonto.com", "Qonto Freelance receipt", "Charged €49.99 to card"))).isTrue();
        // "Training" must NOT match TRAIN; Freebox matches PHONE_INTERNET; null received & null from safe
        assertThat(service.ingestForwardedEmail(user, "f3", "edu@acme.io",
            new ResendMailer.Received("edu@acme.io", "Java Training Workshop", "EUR 1 500.50"))).isTrue();
        assertThat(service.ingestForwardedEmail(user, "f4", "facture@free.fr",
            new ResendMailer.Received("facture@free.fr", "Facture Freebox Pro", "39,99 €"))).isTrue();
        assertThat(service.ingestForwardedEmail(user, "f5", null, null)).isTrue();
        assertThat(service.ingestForwardedEmail(user, null, "a@b.fr", null)).isFalse();

        ArgumentCaptor<ForwardedExpenseDraft> cap = ArgumentCaptor.forClass(ForwardedExpenseDraft.class);
        verify(forwardedRepo, atLeastOnce()).save(cap.capture());
        List<ForwardedExpenseDraft> drafts = cap.getAllValues();
        assertThat(drafts).filteredOn(d -> "f1".equals(d.getInboundEmailId())).singleElement().satisfies(d -> {
            assertThat(d.getCategory()).isEqualTo(ExpenseCategory.SOFTWARE);
            assertThat(d.getAmountTtc()).isEqualByComparingTo("1250.00");
        });
        assertThat(drafts).filteredOn(d -> "f2".equals(d.getInboundEmailId())).singleElement().satisfies(d -> {
            assertThat(d.getCategory()).isEqualTo(ExpenseCategory.BANK_FEES);
            assertThat(d.getAmountTtc()).isEqualByComparingTo("49.99");
        });
        assertThat(drafts).filteredOn(d -> "f3".equals(d.getInboundEmailId())).singleElement().satisfies(d -> {
            assertThat(d.getCategory()).isEqualTo(ExpenseCategory.OTHER);
            assertThat(d.getAmountTtc()).isEqualByComparingTo("1500.50");
        });
        assertThat(drafts).filteredOn(d -> "f4".equals(d.getInboundEmailId())).singleElement()
            .satisfies(d -> assertThat(d.getCategory()).isEqualTo(ExpenseCategory.PHONE_INTERNET));
    }

    @Test
    void confirmRecurringAndForwardedHandleNullFieldsCrossTenantGuardsAndReceiptFiltering() {
        // Cross-tenant recurring & forwarded lookups fail with 404
        RecurringExpense foreign = new RecurringExpense();
        foreign.setId(77L);
        foreign.setFreelanceId(99L);
        when(recurringRepo.findById(77L)).thenReturn(Optional.of(foreign));
        assertThatThrownBy(() -> service.deleteRecurring(1L, 77L)).isInstanceOf(ResourceNotFoundException.class);

        ForwardedExpenseDraft foreignDraft = new ForwardedExpenseDraft();
        foreignDraft.setId(88L);
        foreignDraft.setFreelanceId(99L);
        when(forwardedRepo.findById(88L)).thenReturn(Optional.of(foreignDraft));
        assertThatThrownBy(() -> service.dismissForwarded(1L, 88L)).isInstanceOf(ResourceNotFoundException.class);

        // Confirm recurring with blank month, invalid previous lastGeneratedMonth, null active, and receipt owned by another workspace
        RecurringExpense stored = new RecurringExpense();
        stored.setId(8L);
        stored.setFreelanceId(1L);
        stored.setLabel("Domain");
        stored.setCategory(ExpenseCategory.SOFTWARE);
        stored.setAmountTtc(new BigDecimal("15.00"));
        stored.setVatRate(null);
        stored.setFrequency(ExpenseFrequency.ANNUAL);
        stored.setDayOfMonth(10);
        stored.setLastGeneratedMonth("not-a-month");
        stored.setActive(true);
        when(recurringRepo.findById(8L)).thenReturn(Optional.of(stored));
        when(receiptRepo.attachIfOwnedAndFree(91L, 1L, 50L)).thenReturn(0);

        ExpenseDtos.Expense confirmed = service.confirmRecurring(1L, 8L, new ConfirmRecurringRequest("  ", 91L));
        assertThat(confirmed.vat()).isEqualByComparingTo("0.00");
        assertThat(stored.getLastGeneratedMonth()).isEqualTo("2026-06");
        verify(receiptRepo).attachIfOwnedAndFree(91L, 1L, 50L);

        // confirmForwarded using all draft defaults (null request) + negative amount rejected + blank label keeps draft label
        ForwardedExpenseDraft draft = new ForwardedExpenseDraft();
        draft.setId(31L);
        draft.setFreelanceId(1L);
        draft.setSpentOn(LocalDate.of(2026, 6, 1));
        draft.setLabel("Default Label");
        draft.setCategory(ExpenseCategory.OTHER);
        draft.setAmountTtc(BigDecimal.ZERO);
        draft.setVatRate(new BigDecimal("20"));
        draft.setStatus(ForwardedExpenseDraft.Status.PENDING_REVIEW);
        when(forwardedRepo.findById(31L)).thenReturn(Optional.of(draft));
        assertThatThrownBy(() -> service.confirmForwarded(1L, 31L, null)).isInstanceOf(InvalidStateException.class);

        draft.setAmountTtc(new BigDecimal("42.00"));
        assertThatThrownBy(() -> service.confirmForwarded(1L, 31L,
            new ConfirmForwardedRequest(null, null, null, null, new BigDecimal("-1"), null, false)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.confirmForwarded(1L, 31L,
            new ConfirmForwardedRequest(null, null, null, null, new BigDecimal("101"), null, false)))
            .isInstanceOf(IllegalArgumentException.class);

        ExpenseDtos.Expense confirmedDraft = service.confirmForwarded(1L, 31L,
            new ConfirmForwardedRequest(null, "  ", null, null, null, null, false));
        assertThat(confirmedDraft.label()).isEqualTo("Default Label");
        assertThat(confirmedDraft.rebillable()).isFalse();

        // Confirm recurring with dayOfMonth=0 clamps safely to day 1 (no DateTimeException)
        stored.setDayOfMonth(0);
        stored.setLastGeneratedMonth(null);
        ExpenseDtos.Expense clampedDay = service.confirmRecurring(1L, 8L, new ConfirmRecurringRequest("2026-03", null));
        assertThat(clampedDay.spentOn()).isEqualTo(LocalDate.of(2026, 3, 1));

        // Forwarding address with blank reply domain
        User user = new User();
        user.setId(6L);
        user.setExpenseForwardToken("existing-token");
        when(userRepo.findById(6L)).thenReturn(Optional.of(user));
        when(mailProperties.replies()).thenReturn(true);
        when(mailProperties.replyDomain()).thenReturn("  ");
        assertThat(service.forwardingAddress(6L, false).enabled()).isFalse();
    }

    @Test
    void nullOwnerNullFrequencyBlankLabelAndLongSubjectAreHandledSafely() {
        assertThat(service.ingestForwardedEmail(null, "e-null", "a@b.fr", null)).isFalse();
        assertThat(service.ingestForwardedEmail(new User(), "e-no-mail", "a@b.fr", null)).isFalse();

        RecurringExpense nullFreq = new RecurringExpense();
        nullFreq.setActive(true);
        nullFreq.setFrequency(null);
        nullFreq.setLastGeneratedMonth("2026-05");
        assertThat(RecurringExpenseService.isDueForMonth(nullFreq, YearMonth.of(2026, 6))).isTrue();

        ForwardedExpenseDraft blankLabel = new ForwardedExpenseDraft();
        blankLabel.setId(32L);
        blankLabel.setFreelanceId(1L);
        blankLabel.setSpentOn(LocalDate.of(2026, 6, 2));
        blankLabel.setLabel("   ");
        blankLabel.setCategory(ExpenseCategory.OTHER);
        blankLabel.setAmountTtc(new BigDecimal("19.90"));
        blankLabel.setVatRate(BigDecimal.ZERO);
        blankLabel.setStatus(ForwardedExpenseDraft.Status.PENDING_REVIEW);
        when(forwardedRepo.findById(32L)).thenReturn(Optional.of(blankLabel));
        assertThat(service.confirmForwarded(1L, 32L, null).label()).isEqualTo("Forwarded receipt");

        User owner = new User();
        owner.setEmail("dev@indezy.test");
        when(forwardedRepo.existsByInboundEmailId("e-long")).thenReturn(false);
        when(freelanceRepo.findByEmail("dev@indezy.test")).thenReturn(Optional.of(freelance));
        String longSubject = "S".repeat(300);
        assertThat(service.ingestForwardedEmail(owner, "e-long", "x".repeat(300),
            new ResendMailer.Received("x@y.fr", longSubject, "12.00 €"))).isTrue();
    }

    @Test
    void coversCategoryInferenceVersionConflictBackfillMonotonicityAndDismissGuards() {
        User owner = new User();
        owner.setEmail("dev@indezy.test");
        when(freelanceRepo.findByEmail("dev@indezy.test")).thenReturn(Optional.of(freelance));
        java.util.List<ForwardedExpenseDraft> savedDrafts = new java.util.ArrayList<>();
        when(forwardedRepo.save(any(ForwardedExpenseDraft.class))).thenAnswer(inv -> {
            ForwardedExpenseDraft d = inv.getArgument(0);
            savedDrafts.add(d);
            return d;
        });

        String[][] samples = {
            {"e-tgv", "Billet TGV Paris", "EUR 85,50"},
            {"e-train", "Ticket train TER", "Total: 19,00 €"},
            {"e-taxi", "Course Taxi G7", "24 €"},
            {"e-bolt", "Facture Bolt", "15 €"},
            {"e-ratp", "Ticket RATP", "10 €"},
            {"e-hotel", "Facture Hôtel Ibis", "110 €"},
            {"e-airbnb", "Recu Airbnb", "95 €"},
            {"e-meal", "Boulangerie Paul", "8.50 €"},
            {"e-tel", "Facture Freebox Fibre", "39.99 €"},
            {"e-aws", "Invoice AWS Cloud", "45.00 €"},
            {"e-ovh", "Facture OVH", "12.00 €"},
            {"e-bank", "Frais banque Shine", "9.00 €"},
            {"e-ins", "Cotisation Hiscox RC Pro", "30.00 €"},
            {"e-other", "Divers fournitures", "No amount here"}
        };
        for (String[] s : samples) {
            when(forwardedRepo.existsByInboundEmailId(s[0])).thenReturn(false);
            assertThat(service.ingestForwardedEmail(owner, s[0], "bill@vendor.fr",
                new ResendMailer.Received("bill@vendor.fr", s[1], s[2]))).isTrue();
        }
        assertThat(savedDrafts).extracting(ForwardedExpenseDraft::getCategory).containsExactly(
            ExpenseCategory.TRAIN, ExpenseCategory.TRAIN, ExpenseCategory.TAXI, ExpenseCategory.TAXI,
            ExpenseCategory.PUBLIC_TRANSPORT, ExpenseCategory.ACCOMMODATION, ExpenseCategory.ACCOMMODATION,
            ExpenseCategory.MEALS, ExpenseCategory.PHONE_INTERNET, ExpenseCategory.SOFTWARE,
            ExpenseCategory.SOFTWARE, ExpenseCategory.BANK_FEES, ExpenseCategory.INSURANCE, ExpenseCategory.OTHER);

        // Version conflict on updateRecurring + backfilling earlier month preserves newer lastGeneratedMonth
        RecurringExpense existing = new RecurringExpense();
        existing.setId(44L);
        existing.setFreelanceId(1L);
        existing.setLabel("GitHub");
        existing.setCategory(ExpenseCategory.SOFTWARE);
        existing.setAmountTtc(new BigDecimal("20.00"));
        existing.setVatRate(new BigDecimal("20.0"));
        existing.setDayOfMonth(5);
        existing.setLastGeneratedMonth("2026-06");
        existing.setVersion(5L);
        when(recurringRepo.findById(44L)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.updateRecurring(1L, 44L,
            new RecurringWrite("GitHub", ExpenseCategory.SOFTWARE, new BigDecimal("20"), BigDecimal.ZERO,
                ExpenseFrequency.MONTHLY, 5, null, false, true, 4L)))
            .isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
        assertThatThrownBy(() -> service.confirmRecurring(1L, 44L, new ConfirmRecurringRequest("bad-month", null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.confirmRecurring(1L, 44L, new ConfirmRecurringRequest("2026-06", null)))
            .isInstanceOf(InvalidStateException.class);

        service.confirmRecurring(1L, 44L, new ConfirmRecurringRequest("2026-04", null));
        assertThat(existing.getLastGeneratedMonth()).isEqualTo("2026-06");

        // dismissForwarded rejects already-processed draft; mealAllowance(null) returns zero
        ForwardedExpenseDraft done = new ForwardedExpenseDraft();
        done.setId(55L);
        done.setFreelanceId(1L);
        done.setStatus(ForwardedExpenseDraft.Status.DISMISSED);
        when(forwardedRepo.findById(55L)).thenReturn(Optional.of(done));
        assertThatThrownBy(() -> service.dismissForwarded(1L, 55L)).isInstanceOf(InvalidStateException.class);
        assertThat(service.mealAllowance(null).deductibleAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    void coversRemainingCategoryKeywordsNullVersionsForeignReceiptAndNullReplyDomain() {
        // Remaining inferCategory branches: jetbrains, openai, anthropic, saas, abonnement, repas, hotel, assurance
        User owner = new User();
        owner.setId(5L);
        owner.setEmail("dev@indezy.test");
        when(freelanceRepo.findByEmail("dev@indezy.test")).thenReturn(Optional.of(freelance));
        when(forwardedRepo.existsByInboundEmailId(any())).thenReturn(false);
        java.util.List<ForwardedExpenseDraft> savedDrafts = new java.util.ArrayList<>();
        when(forwardedRepo.save(any(ForwardedExpenseDraft.class))).thenAnswer(inv -> {
            ForwardedExpenseDraft d = inv.getArgument(0);
            savedDrafts.add(d);
            return d;
        });

        String[][] extra = {
            {"k1", "JetBrains IntelliJ", "20 €"},
            {"k2", "OpenAI API", "30 €"},
            {"k3", "Anthropic Claude", "25 €"},
            {"k4", "Mon SaaS tool", "15 €"},
            {"k5", "Mon abonnement pro", "12 €"},
            {"k6", "Repas client", "18 €"},
            {"k7", "Hotel Mercure", "110 €"},
            {"k8", "Assurance pro", "40 €"},
            {"k9", null, null}
        };
        for (String[] s : extra) {
            assertThat(service.ingestForwardedEmail(owner, s[0], "v@x.fr",
                new ResendMailer.Received("v@x.fr", s[1], s[2]))).isTrue();
        }
        assertThat(savedDrafts).extracting(ForwardedExpenseDraft::getCategory).containsExactly(
            ExpenseCategory.SOFTWARE, ExpenseCategory.SOFTWARE, ExpenseCategory.SOFTWARE,
            ExpenseCategory.SOFTWARE, ExpenseCategory.SOFTWARE, ExpenseCategory.MEALS,
            ExpenseCategory.ACCOMMODATION, ExpenseCategory.INSURANCE, ExpenseCategory.OTHER);

        // forwardingAddress with blank existing token and null replyDomain
        owner.setExpenseForwardToken("   ");
        when(userRepo.findById(5L)).thenReturn(Optional.of(owner));
        when(mailProperties.replies()).thenReturn(true);
        when(mailProperties.replyDomain()).thenReturn(null);
        assertThat(service.forwardingAddress(5L, false).enabled()).isFalse();

        // updateRecurring with null version and null active, plus foreign project rejection
        Freelance other = new Freelance();
        other.setId(99L);
        Project foreignProj = new Project();
        foreignProj.setId(77L);
        foreignProj.setFreelance(other);
        when(projectRepo.findById(77L)).thenReturn(Optional.of(foreignProj));
        assertThatThrownBy(() -> service.createRecurring(1L, new RecurringWrite("X", ExpenseCategory.OTHER,
            BigDecimal.TEN, BigDecimal.ZERO, ExpenseFrequency.MONTHLY, 1, 77L, false, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);

        RecurringExpense noVer = new RecurringExpense();
        noVer.setId(45L);
        noVer.setFreelanceId(1L);
        noVer.setVersion(null);
        noVer.setActive(true);
        noVer.setLastGeneratedMonth("   ");
        noVer.setDayOfMonth(10);
        noVer.setLabel("Tool");
        noVer.setCategory(ExpenseCategory.SOFTWARE);
        noVer.setAmountTtc(BigDecimal.TEN);
        noVer.setVatRate(BigDecimal.ZERO);
        when(recurringRepo.findById(45L)).thenReturn(Optional.of(noVer));
        assertThat(service.updateRecurring(1L, 45L, new RecurringWrite("Tool", ExpenseCategory.SOFTWARE,
            BigDecimal.TEN, BigDecimal.ZERO, ExpenseFrequency.MONTHLY, 10, null, null, null, null)).active()).isTrue();

        // Foreign receipt ignored during confirmRecurring; blank lastGeneratedMonth treated as due
        when(receiptRepo.attachIfOwnedAndFree(95L, 1L, 50L)).thenReturn(0);
        service.confirmRecurring(1L, 45L, new ConfirmRecurringRequest(null, 95L));
        verify(receiptRepo).attachIfOwnedAndFree(95L, 1L, 50L);
    }

    @Test
    void coversNullVersionMatchNullLabelAndVatRebillableWithoutProjectDeletedProjectAndKeywords() {
        // updateRecurring with non-null req.version when entity.version is null succeeds; rebillable=true with null projectId -> false
        RecurringExpense entity = new RecurringExpense();
        entity.setId(60L);
        entity.setFreelanceId(1L);
        entity.setVersion(null);
        entity.setDayOfMonth(5);
        entity.setLabel("Sub");
        entity.setCategory(ExpenseCategory.SOFTWARE);
        entity.setAmountTtc(new BigDecimal("30.00"));
        entity.setVatRate(new BigDecimal("20.0"));
        entity.setProjectId(777L);
        entity.setRebillable(true);
        when(recurringRepo.findById(60L)).thenReturn(Optional.of(entity));
        RecurringView updated = service.updateRecurring(1L, 60L, new RecurringWrite("Sub", ExpenseCategory.SOFTWARE,
            new BigDecimal("30"), new BigDecimal("20"), ExpenseFrequency.MONTHLY, 5, null, true, true, 1L));
        assertThat(updated.rebillable()).isFalse();

        // confirmRecurring when linked project was deleted (projectRepo returns empty) still saves expense
        entity.setProjectId(777L);
        entity.setRebillable(true);
        when(projectRepo.findById(777L)).thenReturn(Optional.empty());
        assertThat(service.confirmRecurring(1L, 60L, new ConfirmRecurringRequest("2026-07", null)).projectRole()).isNull();

        // confirmRecurring with rebillable=true and null projectId
        entity.setProjectId(null);
        assertThat(service.confirmRecurring(1L, 60L, new ConfirmRecurringRequest("2026-08", null)).rebillable()).isFalse();

        // confirmForwarded with null label and null vatRate
        ForwardedExpenseDraft draft = new ForwardedExpenseDraft();
        draft.setId(61L);
        draft.setFreelanceId(1L);
        draft.setSpentOn(LocalDate.of(2026, 6, 15));
        draft.setLabel(null);
        draft.setCategory(ExpenseCategory.OTHER);
        draft.setAmountTtc(new BigDecimal("25.00"));
        draft.setVatRate(null);
        draft.setStatus(ForwardedExpenseDraft.Status.PENDING_REVIEW);
        when(forwardedRepo.findById(61L)).thenReturn(Optional.of(draft));
        ExpenseDtos.Expense confirmed = service.confirmForwarded(1L, 61L, null);
        assertThat(confirmed.label()).isEqualTo("Forwarded receipt");
        assertThat(confirmed.vat()).isEqualByComparingTo("0.00");

        // Project with null freelance rejected by validateProject
        Project orphan = new Project();
        orphan.setId(888L);
        orphan.setFreelance(null);
        when(projectRepo.findById(888L)).thenReturn(Optional.of(orphan));
        assertThatThrownBy(() -> service.createRecurring(1L, new RecurringWrite("X", ExpenseCategory.OTHER,
            BigDecimal.TEN, BigDecimal.ZERO, ExpenseFrequency.MONTHLY, 1, 888L, false, true, null)))
            .isInstanceOf(ResourceNotFoundException.class);

        // Standalone "banque" and "rc pro" keywords in inferCategory
        User owner = new User();
        owner.setEmail("dev@indezy.test");
        when(freelanceRepo.findByEmail("dev@indezy.test")).thenReturn(Optional.of(freelance));
        when(forwardedRepo.existsByInboundEmailId(any())).thenReturn(false);
        java.util.List<ForwardedExpenseDraft> captured = new java.util.ArrayList<>();
        when(forwardedRepo.save(any(ForwardedExpenseDraft.class))).thenAnswer(inv -> {
            ForwardedExpenseDraft d = inv.getArgument(0);
            captured.add(d);
            return d;
        });
        service.ingestForwardedEmail(owner, "b-only", "b@x.fr", new ResendMailer.Received("b@x.fr", "Frais banque", "5 €"));
        service.ingestForwardedEmail(owner, "rc-only", "r@x.fr", new ResendMailer.Received("r@x.fr", "Contrat RC Pro", "40 €"));
        assertThat(captured).extracting(ForwardedExpenseDraft::getCategory)
            .containsExactly(ExpenseCategory.BANK_FEES, ExpenseCategory.INSURANCE);
    }
}
