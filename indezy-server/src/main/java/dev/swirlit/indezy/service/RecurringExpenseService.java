package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ConfirmForwardedRequest;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ConfirmRecurringRequest;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ForwardedDraftView;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ForwardingAddress;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.MealAllowanceBreakdown;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.RecurringView;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.RecurringWrite;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.RecurringExpense;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.ForwardedExpenseDraftRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.RecurringExpenseRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.tax.FrenchFigures;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

/**
 * Manages recurring business subscriptions (abonnements), forwarded email receipt drafts, and French
 * DGFiP/URSSAF solo-meal deductible breakdowns.
 */
@Service
@RequiredArgsConstructor
public class RecurringExpenseService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final RecurringExpenseRepository recurringRepo;
    private final ForwardedExpenseDraftRepository forwardedRepo;
    private final ExpenseRepository expenseRepo;
    private final ExpenseReceiptRepository receiptRepo;
    private final ProjectRepository projectRepo;
    private final UserRepository userRepo;
    private final FreelanceRepository freelanceRepo;
    private final MailProperties mailProperties;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<RecurringView> listRecurring(Long freelanceId) {
        YearMonth current = YearMonth.now(clock.withZone(PARIS));
        return recurringRepo.findByFreelanceIdOrderByActiveDescLabelAsc(freelanceId).stream()
            .map(r -> toView(r, current))
            .toList();
    }

    @Transactional(readOnly = true)
    public List<RecurringExpense> activeForCashflow(Long freelanceId) {
        return recurringRepo.findByFreelanceIdAndActiveTrue(freelanceId);
    }

    @Transactional
    public RecurringView createRecurring(Long freelanceId, RecurringWrite req) {
        validateProject(freelanceId, req.projectId());
        RecurringExpense entity = new RecurringExpense();
        entity.setFreelanceId(freelanceId);
        applyWrite(entity, req);
        YearMonth current = YearMonth.now(clock.withZone(PARIS));
        return toView(recurringRepo.saveAndFlush(entity), current);
    }

    @Transactional
    public RecurringView updateRecurring(Long freelanceId, Long id, RecurringWrite req) {
        RecurringExpense entity = requireRecurring(freelanceId, id);
        if (req.version() != null && entity.getVersion() != null && !req.version().equals(entity.getVersion())) {
            throw new OptimisticLockingFailureException("Recurring expense was modified concurrently");
        }
        validateProject(freelanceId, req.projectId());
        applyWrite(entity, req);
        YearMonth current = YearMonth.now(clock.withZone(PARIS));
        return toView(recurringRepo.saveAndFlush(entity), current);
    }

    @Transactional
    public void deleteRecurring(Long freelanceId, Long id) {
        deleteRecurring(freelanceId, id, null);
    }

    @Transactional
    public void deleteRecurring(Long freelanceId, Long id, Long version) {
        RecurringExpense entity = requireRecurring(freelanceId, id);
        OptimisticLocks.check(entity, version);
        recurringRepo.delete(entity);
    }

    /** Idempotently confirms a recurring subscription for the requested month (defaults to current month). */
    @Transactional
    public ExpenseDtos.Expense confirmRecurring(Long freelanceId, Long id, ConfirmRecurringRequest req) {
        RecurringExpense template = recurringRepo.lockByIdAndFreelanceId(id, freelanceId)
            .orElseGet(() -> requireRecurring(freelanceId, id));
        if (req != null) {
            OptimisticLocks.check(RecurringExpense.class, id, req.version(), template.getVersion());
        }
        YearMonth target;
        if (req != null && req.month() != null && !req.month().isBlank()) {
            try {
                target = YearMonth.parse(req.month().strip());
            } catch (java.time.format.DateTimeParseException e) {
                throw new IllegalArgumentException("Invalid month format (expected YYYY-MM)");
            }
        } else {
            target = YearMonth.now(clock.withZone(PARIS));
        }
        String monthKey = target.toString();
        String note = "Abonnement " + monthKey;
        if (monthKey.equals(template.getLastGeneratedMonth()) ||
                expenseRepo.existsByFreelanceIdAndLabelAndNotes(freelanceId, template.getLabel(), note)) {
            throw new InvalidStateException("This recurring expense has already been confirmed for " + monthKey);
        }

        int day = Math.max(1, Math.min(template.getDayOfMonth(), target.lengthOfMonth()));
        Long receiptId = req != null ? req.receiptId() : null;
        Expense expense = saveExpenseFromFields(new ExpenseSpec(freelanceId, target.atDay(day), template.getLabel(),
            template.getCategory(), template.getAmountTtc(), template.getVatRate(),
            template.getProjectId(), template.isRebillable(), receiptId,
            note));

        // Keep lastGeneratedMonth monotonic so backfilling an earlier month never makes the current month due again.
        YearMonth previous = null;
        if (template.getLastGeneratedMonth() != null && !template.getLastGeneratedMonth().isBlank()) {
            try {
                previous = YearMonth.parse(template.getLastGeneratedMonth());
            } catch (java.time.format.DateTimeParseException ignored) {
                previous = null;
            }
        }
        if (previous == null || target.isAfter(previous)) {
            template.setLastGeneratedMonth(monthKey);
        }
        recurringRepo.saveAndFlush(template);
        return toExpenseDto(expense, receiptId);
    }

    private ForwardedExpenseHelper forwardedHelper() {
        return new ForwardedExpenseHelper(new ForwardedExpenseHelper.Deps(
            forwardedRepo, receiptRepo, userRepo, freelanceRepo, mailProperties, clock));
    }

    @Transactional
    public ForwardingAddress forwardingAddress(Long userId, boolean rotate) {
        return forwardingAddress(userId, rotate, null);
    }

    @Transactional
    public ForwardingAddress forwardingAddress(Long userId, boolean rotate, Long version) {
        return forwardedHelper().forwardingAddress(userId, rotate, version);
    }

    /** Ingests an email forwarded to {@code expenses+<token>@<replyDomain>} into a PENDING_REVIEW draft. */
    @Transactional
    public boolean ingestForwardedEmail(User owner, String emailId, String from, ResendMailer.Received received) {
        return forwardedHelper().ingestForwardedEmail(owner, emailId, from, received);
    }

    @Transactional(readOnly = true)
    public List<ForwardedDraftView> listPendingForwarded(Long freelanceId) {
        return forwardedHelper().listPendingForwarded(freelanceId);
    }

    @Transactional(readOnly = true)
    public List<ForwardedDraftView> exportForwarded(Long freelanceId) {
        return forwardedHelper().exportForwarded(freelanceId);
    }

    @Transactional
    public ExpenseDtos.Expense confirmForwarded(Long freelanceId, Long draftId, ConfirmForwardedRequest req) {
        return forwardedHelper().confirmForwarded(freelanceId, draftId, req,
            this::validateProject, this::saveExpenseFromFields, this::toExpenseDto);
    }

    @Transactional
    public void dismissForwarded(Long freelanceId, Long draftId) {
        dismissForwarded(freelanceId, draftId, null);
    }

    @Transactional
    public void dismissForwarded(Long freelanceId, Long draftId, Long version) {
        forwardedHelper().dismissForwarded(freelanceId, draftId, version);
    }

    /** Official 2026 French solo meal allowance breakdown (DGFiP / URSSAF). */
    public MealAllowanceBreakdown mealAllowance(BigDecimal receiptTtc) {
        BigDecimal total = receiptTtc == null ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) :
            receiptTtc.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        BigDecimal deductible = FrenchFigures.mealDeductible(total);
        BigDecimal nonDeductible = total.subtract(deductible).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        return new MealAllowanceBreakdown(total, FrenchFigures.MEAL_HOME_VALUE_2026,
            FrenchFigures.MEAL_DAILY_CAP_2026, deductible, nonDeductible);
    }

    static boolean isDueForMonth(RecurringExpense r, YearMonth current) {
        if (!r.isActive()) {
            return false;
        }
        if (r.getLastGeneratedMonth() == null || r.getLastGeneratedMonth().isBlank()) {
            return true;
        }
        try {
            YearMonth last = YearMonth.parse(r.getLastGeneratedMonth());
            int gapMonths = r.getFrequency() == null ? 1 : switch (r.getFrequency()) {
                case MONTHLY -> 1;
                case QUARTERLY -> 3;
                case ANNUAL -> 12;
            };
            return !current.isBefore(last.plusMonths(gapMonths));
        } catch (RuntimeException e) {
            return true;
        }
    }

    record ExpenseSpec(Long freelanceId, LocalDate spentOn, String label, ExpenseCategory category,
                       BigDecimal amountTtc, BigDecimal vatRate, Long projectId, boolean rebillable,
                       Long receiptId, String notes) {
    }

    private Expense saveExpenseFromFields(ExpenseSpec spec) {
        Expense expense = new Expense();
        expense.setFreelanceId(spec.freelanceId());
        expense.setSpentOn(spec.spentOn());
        expense.setLabel(spec.label());
        expense.setCategory(spec.category());
        BigDecimal roundedAmount = spec.amountTtc().setScale(2, RoundingMode.HALF_UP);
        expense.setAmount(roundedAmount);
        expense.setVatRate(spec.vatRate());
        expense.setVat(computeVat(roundedAmount, spec.vatRate()));
        if (spec.projectId() != null) {
            Project project = projectRepo.findById(spec.projectId()).orElse(null);
            if (project != null) {
                expense.setProjectId(project.getId());
                expense.setProjectRole(project.getRole());
            }
        }
        expense.setRebillable(spec.rebillable() && spec.projectId() != null);
        expense.setNotes(spec.notes());
        Expense saved = expenseRepo.save(expense);
        if (spec.receiptId() != null) {
            receiptRepo.attachIfOwnedAndFree(spec.receiptId(), spec.freelanceId(), saved.getId());
        }
        return saved;
    }

    private static BigDecimal computeVat(BigDecimal amountTtc, BigDecimal vatRate) {
        if (vatRate == null || vatRate.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return amountTtc.multiply(vatRate).divide(HUNDRED.add(vatRate), 2, RoundingMode.HALF_UP);
    }

    private void validateProject(Long freelanceId, Long projectId) {
        if (projectId == null) {
            return;
        }
        boolean owned = projectRepo.findById(projectId)
            .filter(p -> p.getFreelance() != null && Objects.equals(p.getFreelance().getId(), freelanceId))
            .isPresent();
        if (!owned) {
            throw new ResourceNotFoundException("Project not found");
        }
    }

    private RecurringExpense requireRecurring(Long freelanceId, Long id) {
        return recurringRepo.findById(id)
            .filter(r -> Objects.equals(r.getFreelanceId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Recurring expense not found"));
    }

    private static void applyWrite(RecurringExpense entity, RecurringWrite req) {
        entity.setLabel(req.label().strip());
        entity.setCategory(req.category());
        entity.setAmountTtc(req.amountTtc().setScale(2, RoundingMode.HALF_UP));
        entity.setVatRate(req.vatRate());
        entity.setFrequency(req.frequency());
        entity.setDayOfMonth(req.dayOfMonth() != null ? req.dayOfMonth() : 1);
        entity.setProjectId(req.projectId());
        entity.setRebillable(Boolean.TRUE.equals(req.rebillable()) && req.projectId() != null);
        if (req.active() != null) {
            entity.setActive(req.active());
        }
    }

    private RecurringView toView(RecurringExpense r, YearMonth current) {
        return new RecurringView(r.getId(), r.getLabel(), r.getCategory(), r.getAmountTtc(), r.getVatRate(),
            r.getFrequency(), r.getDayOfMonth(), r.getProjectId(), r.isRebillable(), r.isActive(),
            r.getLastGeneratedMonth(), isDueForMonth(r, current), r.getVersion());
    }

    private ExpenseDtos.Expense toExpenseDto(Expense e, Long receiptId) {
        ExpenseDtos.Receipt receipt = receiptId == null ? null :
            receiptRepo.findSummary(receiptId, e.getFreelanceId())
                .map(r -> new ExpenseDtos.Receipt(r.getId(), r.getFileName(), r.getContentType(), r.getSizeBytes()))
                .orElse(null);
        return new ExpenseDtos.Expense(e.getId(), e.getSpentOn(), e.getLabel(), e.getCategory(), e.getAmount(),
            e.getVat(), e.getVatRate(), e.getProjectId(), e.getProjectRole(), e.getNotes(), receipt,
            e.isRebillable(), e.getInvoiceId(), e.getDistanceKm(), e.getVehicleHorsepower(), e.isVehicleElectric(),
            e.getVehicleType(), e.getVersion());
    }
}
