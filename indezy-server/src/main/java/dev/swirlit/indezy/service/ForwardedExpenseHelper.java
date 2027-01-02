package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ConfirmForwardedRequest;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ForwardedDraftView;
import dev.swirlit.indezy.dto.RecurringExpenseDtos.ForwardingAddress;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.ForwardedExpenseDraft;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.repository.ForwardedExpenseDraftRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Handles forwarded receipt email ingestion, amount/category extraction, confirmation, dismissal, and forwarding
 * address rotation for {@link RecurringExpenseService}.
 */
final class ForwardedExpenseHelper {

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

    record Deps(ForwardedExpenseDraftRepository forwardedRepo, ExpenseReceiptRepository receiptRepo,
                UserRepository userRepo, FreelanceRepository freelanceRepo, MailProperties mailProperties, Clock clock) {
    }

    private final Deps deps;

    ForwardedExpenseHelper(Deps deps) {
        this.deps = deps;
    }

    ForwardingAddress forwardingAddress(Long userId, boolean rotate) {
        return forwardingAddress(userId, rotate, null);
    }

    ForwardingAddress forwardingAddress(Long userId, boolean rotate, Long version) {
        User user = deps.userRepo().findById(userId).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        if (rotate) {
            OptimisticLocks.check(User.class, userId, version, user.getVersion());
        }
        if (rotate || user.getExpenseForwardToken() == null || user.getExpenseForwardToken().isBlank()) {
            byte[] bytes = new byte[20];
            RANDOM.nextBytes(bytes);
            user.setExpenseForwardToken(HexFormat.of().formatHex(bytes));
            deps.userRepo().saveAndFlush(user);
        }
        String domain = deps.mailProperties().replyDomain();
        boolean enabled = deps.mailProperties().replies() && domain != null && !domain.isBlank();
        String address = enabled ? "expenses+" + user.getExpenseForwardToken() + "@" + domain.strip().toLowerCase(Locale.ROOT) :
            "expenses+" + user.getExpenseForwardToken() + "@replies.swirlit.dev";
        return new ForwardingAddress(enabled, address);
    }

    boolean ingestForwardedEmail(User owner, String emailId, String from, ResendMailer.Received received) {
        if (owner == null || owner.getEmail() == null || emailId == null || emailId.isBlank() ||
                deps.forwardedRepo().existsByInboundEmailId(emailId)) {
            return false;
        }
        Long freelanceId = deps.freelanceRepo().findByEmail(owner.getEmail())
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
        draft.setSpentOn(LocalDate.now(deps.clock().withZone(PARIS)));
        draft.setLabel(label);
        draft.setCategory(category);
        draft.setAmountTtc(amount);
        draft.setVatRate(new BigDecimal("20.0"));
        draft.setStatus(ForwardedExpenseDraft.Status.PENDING_REVIEW);
        deps.forwardedRepo().save(draft);
        return true;
    }

    List<ForwardedDraftView> listPendingForwarded(Long freelanceId) {
        return deps.forwardedRepo().findByFreelanceIdAndStatusOrderBySpentOnDescIdDesc(
            freelanceId, ForwardedExpenseDraft.Status.PENDING_REVIEW).stream().map(ForwardedExpenseHelper::toDraftView).toList();
    }

    List<ForwardedDraftView> exportForwarded(Long freelanceId) {
        return deps.forwardedRepo().findByFreelanceIdOrderBySpentOnDescIdDesc(freelanceId).stream()
            .map(ForwardedExpenseHelper::toDraftView).toList();
    }

    ExpenseDtos.Expense confirmForwarded(Long freelanceId, Long draftId, ConfirmForwardedRequest req,
                                         BiConsumer<Long, Long> projectValidator,
                                         Function<RecurringExpenseService.ExpenseSpec, Expense> expenseSaver,
                                         java.util.function.BiFunction<Expense, Long, ExpenseDtos.Expense> mapper) {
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
        projectValidator.accept(freelanceId, projectId);
        boolean rebillable = req != null && Boolean.TRUE.equals(req.rebillable());

        Expense saved = expenseSaver.apply(new RecurringExpenseService.ExpenseSpec(freelanceId, spentOn, label, category, amount, vatRate,
            projectId, rebillable, draft.getReceiptId(), "Forwarded receipt"));
        draft.setStatus(ForwardedExpenseDraft.Status.CONFIRMED);
        deps.forwardedRepo().saveAndFlush(draft);
        return mapper.apply(saved, draft.getReceiptId());
    }

    void dismissForwarded(Long freelanceId, Long draftId, Long version) {
        ForwardedExpenseDraft draft = requireDraft(freelanceId, draftId);
        OptimisticLocks.check(ForwardedExpenseDraft.class, draftId, version, draft.getVersion());
        if (draft.getStatus() != ForwardedExpenseDraft.Status.PENDING_REVIEW) {
            throw new InvalidStateException("This forwarded receipt has already been processed");
        }
        Long receiptId = draft.getReceiptId();
        if (receiptId != null) {
            deps.receiptRepo().findByIdAndFreelanceId(receiptId, freelanceId)
                .filter(receipt -> receipt.getExpenseId() == null)
                .ifPresent(deps.receiptRepo()::delete);
            draft.setReceiptId(null);
        }
        draft.setStatus(ForwardedExpenseDraft.Status.DISMISSED);
        deps.forwardedRepo().saveAndFlush(draft);
    }

    private ForwardedExpenseDraft requireDraft(Long freelanceId, Long id) {
        return deps.forwardedRepo().findById(id)
            .filter(d -> Objects.equals(d.getFreelanceId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Forwarded expense draft not found"));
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

    private static ForwardedDraftView toDraftView(ForwardedExpenseDraft d) {
        return new ForwardedDraftView(d.getId(), d.getSenderEmail(), d.getSubject(), d.getSpentOn(),
            d.getLabel(), d.getCategory(), d.getAmountTtc(), d.getVatRate(), d.getReceiptId(), d.getStatus(), d.getVersion());
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        String trimmed = s.strip();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }
}
