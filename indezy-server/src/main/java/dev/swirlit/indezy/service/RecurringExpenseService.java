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
import dev.swirlit.indezy.model.ForwardedExpenseDraft;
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
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manages recurring business subscriptions (abonnements), forwarded email receipt drafts, and French
 * DGFiP/URSSAF solo-meal deductible breakdowns.
 */
@Service
@RequiredArgsConstructor
public class RecurringExpenseService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String AMOUNT_NUM = "((?:\\d{1,3}(?:[\\s\\u00a0\\u202f]\\d{3})+|\\d{1,5})(?:[.,]\\d{1,2})?)";
    private static final Pattern AMOUNT_PAT = Pattern.compile(
        "(?i)(?:total|ttc|montant|amount|paid)[^\\d]{0,20}" + AMOUNT_NUM + "\\s*(?:€|eur)?");
    private static final Pattern ANY_EUR_PAT = Pattern.compile("(?i)" + AMOUNT_NUM + "\\s*(?:€|EUR)");
    private static final Pattern PREFIX_EUR_PAT = Pattern.compile("(?i)(?:€|EUR)\\s*" + AMOUNT_NUM);
    private static final Pattern TRAIN_WORD = Pattern.compile("(?<![\\p{L}])train(?![\\p{L}])");
    private static final Pattern TELECOM_PAT = Pattern.compile(
        "(?<![\\p{L}])(?:orange|sfr|bouygues|freebox|free\\s+mobile|free\\s+pro|free\\.fr|iliad)(?![\\p{L}])");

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
        recurringRepo.delete(requireRecurring(freelanceId, id));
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

    @Transactional
    public ForwardingAddress forwardingAddress(Long userId, boolean rotate) {
        User user = userRepo.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        if (rotate || user.getExpenseForwardToken() == null || user.getExpenseForwardToken().isBlank()) {
            byte[] bytes = new byte[20];
            RANDOM.nextBytes(bytes);
            user.setExpenseForwardToken(HexFormat.of().formatHex(bytes));
            userRepo.saveAndFlush(user);
        }
        String domain = mailProperties.replyDomain();
        boolean enabled = mailProperties.replies() && domain != null && !domain.isBlank();
        String address = enabled ? "expenses+" + user.getExpenseForwardToken() + "@" + domain.strip().toLowerCase(Locale.ROOT) :
            "expenses+" + user.getExpenseForwardToken() + "@replies.swirlit.dev";
        return new ForwardingAddress(enabled, address);
    }

    /** Ingests an email forwarded to {@code expenses+<token>@<replyDomain>} into a PENDING_REVIEW draft. */
    @Transactional
    public boolean ingestForwardedEmail(User owner, String emailId, String from, ResendMailer.Received received) {
        if (owner == null || owner.getEmail() == null || emailId == null || emailId.isBlank() ||
                forwardedRepo.existsByInboundEmailId(emailId)) {
            return false;
        }
        Long freelanceId = freelanceRepo.findByEmail(owner.getEmail())
            .map(f -> f.getId())
            .orElse(null);
        if (freelanceId == null) {
            return false;
        }
        String subject = received != null && received.subject() != null ? received.subject().strip() : "";
        String body = received != null && received.text() != null ? received.text() : "";
        String combined = subject + "\n" + body;

        BigDecimal amount = extractAmount(combined);
        ExpenseCategory category = inferCategory(combined);
        String label = !subject.isBlank() ? truncate(subject, 200) : truncate("Receipt from " + (from == null ? "" : from), 200);

        ForwardedExpenseDraft draft = new ForwardedExpenseDraft();
        draft.setFreelanceId(freelanceId);
        draft.setInboundEmailId(emailId);
        draft.setSenderEmail(truncate(from, 255));
        draft.setSubject(truncate(subject, 255));
        draft.setSpentOn(LocalDate.now(clock.withZone(PARIS)));
        draft.setLabel(label);
        draft.setCategory(category);
        draft.setAmountTtc(amount);
        draft.setVatRate(new BigDecimal("20.0"));
        draft.setStatus(ForwardedExpenseDraft.Status.PENDING_REVIEW);
        forwardedRepo.save(draft);
        return true;
    }

    @Transactional(readOnly = true)
    public List<ForwardedDraftView> listPendingForwarded(Long freelanceId) {
        return forwardedRepo.findByFreelanceIdAndStatusOrderBySpentOnDescIdDesc(
            freelanceId, ForwardedExpenseDraft.Status.PENDING_REVIEW).stream().map(this::toDraftView).toList();
    }

    @Transactional(readOnly = true)
    public List<ForwardedDraftView> exportForwarded(Long freelanceId) {
        return forwardedRepo.findByFreelanceIdOrderBySpentOnDescIdDesc(freelanceId).stream()
            .map(this::toDraftView).toList();
    }

    @Transactional
    public ExpenseDtos.Expense confirmForwarded(Long freelanceId, Long draftId, ConfirmForwardedRequest req) {
        ForwardedExpenseDraft draft = requireDraft(freelanceId, draftId);
        if (req != null) {
            OptimisticLocks.check(ForwardedExpenseDraft.class, draftId, req.version(), draft.getVersion());
        }
        if (draft.getStatus() != ForwardedExpenseDraft.Status.PENDING_REVIEW) {
            throw new InvalidStateException("This forwarded receipt has already been processed");
        }
        LocalDate spentOn = req != null && req.spentOn() != null ? req.spentOn() : draft.getSpentOn();
        String label = req != null && req.label() != null && !req.label().isBlank() ? req.label().strip() : draft.getLabel();
        if (label == null || label.isBlank()) {
            label = "Forwarded receipt";
        }
        ExpenseCategory category = req != null && req.category() != null ? req.category() : draft.getCategory();
        BigDecimal amount = req != null && req.amountTtc() != null ? req.amountTtc() : draft.getAmountTtc();
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidStateException("An amount greater than 0 is required to confirm this forwarded expense");
        }
        BigDecimal vatRate = req != null && req.vatRate() != null ? req.vatRate() : draft.getVatRate();
        if (vatRate != null && (vatRate.compareTo(BigDecimal.ZERO) < 0 || vatRate.compareTo(HUNDRED) > 0)) {
            throw new IllegalArgumentException("VAT rate must be between 0 and 100");
        }
        Long projectId = req != null ? req.projectId() : null;
        validateProject(freelanceId, projectId);
        boolean rebillable = req != null && Boolean.TRUE.equals(req.rebillable());

        Expense saved = saveExpenseFromFields(new ExpenseSpec(freelanceId, spentOn, label, category, amount, vatRate,
            projectId, rebillable, draft.getReceiptId(), "Forwarded receipt"));
        draft.setStatus(ForwardedExpenseDraft.Status.CONFIRMED);
        forwardedRepo.saveAndFlush(draft);
        return toExpenseDto(saved, draft.getReceiptId());
    }

    @Transactional
    public void dismissForwarded(Long freelanceId, Long draftId) {
        dismissForwarded(freelanceId, draftId, null);
    }

    @Transactional
    public void dismissForwarded(Long freelanceId, Long draftId, Long version) {
        ForwardedExpenseDraft draft = requireDraft(freelanceId, draftId);
        OptimisticLocks.check(ForwardedExpenseDraft.class, draftId, version, draft.getVersion());
        if (draft.getStatus() != ForwardedExpenseDraft.Status.PENDING_REVIEW) {
            throw new InvalidStateException("This forwarded receipt has already been processed");
        }
        Long receiptId = draft.getReceiptId();
        if (receiptId != null) {
            receiptRepo.findByIdAndFreelanceId(receiptId, freelanceId)
                .filter(receipt -> receipt.getExpenseId() == null)
                .ifPresent(receiptRepo::delete);
            draft.setReceiptId(null);
        }
        draft.setStatus(ForwardedExpenseDraft.Status.DISMISSED);
        forwardedRepo.saveAndFlush(draft);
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

    private record ExpenseSpec(Long freelanceId, LocalDate spentOn, String label, ExpenseCategory category,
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

    private static BigDecimal extractAmount(String text) {
        Matcher m = AMOUNT_PAT.matcher(text);
        if (!m.find()) {
            m = ANY_EUR_PAT.matcher(text);
            if (!m.find()) {
                m = PREFIX_EUR_PAT.matcher(text);
                if (!m.find()) {
                    return null;
                }
            }
        }
        try {
            String normalized = m.group(1).replaceAll("[\\s\\u00a0\\u202f]", "").replace(',', '.');
            return new BigDecimal(normalized).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static ExpenseCategory inferCategory(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("sncf") || lower.contains("tgv") || TRAIN_WORD.matcher(lower).find()) {
            return ExpenseCategory.TRAIN;
        }
        if (lower.contains("uber") || lower.contains("taxi") || lower.contains("bolt")) {
            return ExpenseCategory.TAXI;
        }
        if (lower.contains("navigo") || lower.contains("ratp")) {
            return ExpenseCategory.PUBLIC_TRANSPORT;
        }
        if (lower.contains("hotel") || lower.contains("hôtel") || lower.contains("airbnb")) {
            return ExpenseCategory.ACCOMMODATION;
        }
        if (lower.contains("restaurant") || lower.contains("repas") || lower.contains("boulangerie")) {
            return ExpenseCategory.MEALS;
        }
        if (TELECOM_PAT.matcher(lower).find()) {
            return ExpenseCategory.PHONE_INTERNET;
        }
        if (lower.contains("github") || lower.contains("aws") || lower.contains("ovh") || lower.contains("jetbrains") ||
                lower.contains("openai") || lower.contains("anthropic") || lower.contains("saas") || lower.contains("abonnement")) {
            return ExpenseCategory.SOFTWARE;
        }
        if (lower.contains("qonto") || lower.contains("shine") || lower.contains("banque")) {
            return ExpenseCategory.BANK_FEES;
        }
        if (lower.contains("assurance") || lower.contains("rc pro") || lower.contains("hiscox")) {
            return ExpenseCategory.INSURANCE;
        }
        return ExpenseCategory.OTHER;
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

    private ForwardedExpenseDraft requireDraft(Long freelanceId, Long id) {
        return forwardedRepo.findById(id)
            .filter(d -> Objects.equals(d.getFreelanceId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Forwarded expense draft not found"));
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

    private ForwardedDraftView toDraftView(ForwardedExpenseDraft d) {
        return new ForwardedDraftView(d.getId(), d.getSenderEmail(), d.getSubject(), d.getSpentOn(),
            d.getLabel(), d.getCategory(), d.getAmountTtc(), d.getVatRate(), d.getReceiptId(), d.getStatus(), d.getVersion());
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

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        String trimmed = s.strip();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }
}
