package dev.swirlit.indezy.admin;

import dev.swirlit.indezy.config.FeatureAdoptionMetrics;
import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.AdminDtos;
import dev.swirlit.indezy.dto.OfferSiteHealthDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.AiUsage;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.repository.AccountSessionRepository;
import dev.swirlit.indezy.repository.AiUsageRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.AccountEmailService;
import dev.swirlit.indezy.service.AccountEventService;
import dev.swirlit.indezy.service.AccountSessionService;
import dev.swirlit.indezy.service.ApiTokenService;
import dev.swirlit.indezy.service.FeatureFlagService;
import dev.swirlit.indezy.service.OfferSiteHealthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The admin console: usage figures, accounts to look up and manage, AI spend, offer-site health, and features to turn on or off.
 * Every call needs an administrator ({@link AdminProperties}); each change is logged with ids only.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class AdminService {

    static final int PAGE_SIZE = 20;
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final UserRepository users;
    private final AdminProperties admins;
    private final FeatureAdoptionMetrics adoption;
    private final FeatureFlagService flags;
    private final AccountSessionService sessions;
    private final AccountEventService events;
    private final Clock clock;
    private ApiTokenService apiTokens;
    private AccountSessionRepository sessionRepository;
    private AccountEmailService accountEmails;
    private dev.swirlit.indezy.service.Transactions transactions = dev.swirlit.indezy.service.Transactions.inline();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTransactions(dev.swirlit.indezy.service.Transactions tx) {
        this.transactions = tx == null ? dev.swirlit.indezy.service.Transactions.inline() : tx;
    }
    private AiUsageRepository aiUsage;
    private OfferSiteHealthService offerSiteHealth;

    @Autowired(required = false)
    void setApiTokens(ApiTokenService apiTokens) {
        this.apiTokens = apiTokens;
    }

    @Autowired(required = false)
    void setExtendedAdminServices(AccountSessionRepository sessionRepo, AccountEmailService emailService,
                                  AiUsageRepository aiUsageRepo, OfferSiteHealthService siteHealthService) {
        this.sessionRepository = sessionRepo;
        this.accountEmails = emailService;
        this.aiUsage = aiUsageRepo;
        this.offerSiteHealth = siteHealthService;
    }

    @Transactional(readOnly = true)
    public boolean isAdmin(Long userId) {
        return users.findById(userId).map(user -> admins.isAdmin(user.getEmail())).orElse(false);
    }

    @Transactional(readOnly = true)
    public void requireAdmin(Long userId) {
        if (!isAdmin(userId)) {
            throw new AccessDeniedException("Administrators only");
        }
    }

    @Transactional(readOnly = true)
    public AdminDtos.Overview overview() {
        Map<String, Long> features = new LinkedHashMap<>(adoption.counts());
        long accounts = features.getOrDefault("accounts", 0L);
        features.remove("accounts");
        return new AdminDtos.Overview(accounts, users.countByDisabledAtIsNotNull(),
            users.countByCreatedAtAfter(LocalDateTime.now(clock.withZone(java.time.ZoneId.systemDefault())).minusDays(30)), features);
    }

    @Transactional(readOnly = true)
    public AdminDtos.AccountPage accounts(String query, int page) {
        return accounts(query, null, page);
    }

    @Transactional(readOnly = true)
    public AdminDtos.AccountPage accounts(String query, String status, int page) {
        PageRequest request = PageRequest.of(Math.max(page, 0), PAGE_SIZE, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        String text = query == null ? "" : query.strip();
        String pattern = "%" + dev.swirlit.indezy.repository.JobOfferSpecifications.escapeLike(text) + "%";
        String normalizedStatus = status == null || status.isBlank() ? null : status.strip().toLowerCase(Locale.ROOT);
        Page<User> found = normalizedStatus == null || "all".equals(normalizedStatus) ?
            users.search(pattern, request) :
            users.searchByStatus(pattern, normalizedStatus, request);
        Map<Long, LocalDateTime> lastLogins = lastLoginsOf(found.getContent());
        List<AdminDtos.Account> list = found.getContent().stream()
            .map(user -> toDto(user, lastLogins.get(user.getId())))
            .toList();
        return new AdminDtos.AccountPage(list, found.getTotalElements(), request.getPageNumber(), PAGE_SIZE);
    }

    /** Disables or enables again an account; an administrator's own account and other administrators' stay as they are. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public AdminDtos.Account setDisabled(Long adminId, Long accountId, boolean disabled) {
        return setDisabled(adminId, accountId, disabled, null);
    }

    /** Disables or enables again an account, enforcing an optional optimistic-lock version. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public AdminDtos.Account setDisabled(Long adminId, Long accountId, boolean disabled, Long version) {
        AdminDtos.Account result = transactions.write(() -> {
            User account = requireAccount(accountId);
            dev.swirlit.indezy.service.OptimisticLocks.check(User.class, accountId, version, account.getVersion());
            if (admins.isAdmin(account.getEmail())) {
                throw new InvalidStateException("An administrator's account cannot be disabled here");
            }
            account.setDisabledAt(disabled ? LocalDateTime.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)) : null);
            users.saveAndFlush(account);
            if (disabled) {
                sessions.endAll(accountId);
                if (apiTokens != null) {
                    apiTokens.revokeAll(accountId);
                }
            }
            return toDto(account, lastLoginOf(accountId));
        });
        events.record(accountId, disabled ? AccountEventType.ACCOUNT_DISABLED : AccountEventType.ACCOUNT_ENABLED, null);
        log.info("Administrator {} {} account {}", adminId, disabled ? "disabled" : "enabled", accountId);
        return result;
    }

    /** Revokes all active sessions for the account so it must sign in again. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public AdminDtos.Account forceSignOut(Long adminId, Long accountId) {
        return forceSignOut(adminId, accountId, null);
    }

    /** Revokes all active sessions for the account, enforcing an optional optimistic-lock version. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public AdminDtos.Account forceSignOut(Long adminId, Long accountId, Long version) {
        AdminDtos.Account result = transactions.write(() -> {
            User account = requireAccount(accountId);
            dev.swirlit.indezy.service.OptimisticLocks.check(User.class, accountId, version, account.getVersion());
            sessions.endAll(accountId);
            return toDto(account, lastLoginOf(accountId));
        });
        events.record(accountId, AccountEventType.SESSION_REVOKED, null);
        log.info("Administrator {} forced sign-out for account {}", adminId, accountId);
        return result;
    }

    /** Resets TOTP two-factor authentication (secret, enabled flag, recovery codes) for an account locked out of 2FA. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public AdminDtos.Account resetTwoFactor(Long adminId, Long accountId) {
        return resetTwoFactor(adminId, accountId, null);
    }

    /** Resets TOTP two-factor authentication for an account, enforcing an optional optimistic-lock version. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public AdminDtos.Account resetTwoFactor(Long adminId, Long accountId, Long version) {
        AdminDtos.Account result = transactions.write(() -> {
            User account = requireAccount(accountId);
            dev.swirlit.indezy.service.OptimisticLocks.check(User.class, accountId, version, account.getVersion());
            account.setTwoFactorEnabled(false);
            account.setTwoFactorSecret(null);
            account.setTwoFactorRecoveryCodes(null);
            account.setLastTotpStep(null);
            users.saveAndFlush(account);
            return toDto(account, lastLoginOf(accountId));
        });
        events.record(accountId, AccountEventType.TWO_FACTOR_DISABLED, null);
        log.info("Administrator {} reset 2FA for account {}", adminId, accountId);
        return result;
    }

    /** Triggers a fresh email verification link for an unverified account outside any open DB transaction. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void resendVerification(Long adminId, Long accountId) {
        User account = requireAccount(accountId);
        if (!Boolean.FALSE.equals(account.getEmailVerified())) {
            throw new InvalidStateException("Account email is already verified");
        }
        if (accountEmails == null) {
            throw new InvalidStateException("Email verification service unavailable");
        }
        accountEmails.resendVerification(account.getEmail());
        log.info("Administrator {} resent email verification for account {}", adminId, accountId);
    }

    /** Aggregates monthly AI spend across all accounts by feature and top accounts. */
    @Transactional(readOnly = true)
    public AdminDtos.AiSpendSummary aiSpend(String month) {
        String targetMonth = month != null && month.matches("\\d{4}-\\d{2}") ? month : YearMonth.now(clock.withZone(PARIS)).toString();
        if (aiUsage == null) {
            return new AdminDtos.AiSpendSummary(targetMonth, 0, 0, 0, 0, List.of(), List.of());
        }
        List<AiUsage> rows = aiUsage.findByMonthOrderByCostMicrosDesc(targetMonth);
        long totalRequests = 0;
        long totalCost = 0;
        long indezyCost = 0;
        long ownKeyCost = 0;
        Map<String, long[]> featureTotals = new HashMap<>();
        Map<String, long[]> accountTotals = new HashMap<>();
        for (AiUsage row : rows) {
            totalRequests += row.getRequests();
            totalCost += row.getCostMicros();
            if (row.isOwnKey()) {
                ownKeyCost += row.getCostMicros();
            } else {
                indezyCost += row.getCostMicros();
            }
            String featureName = row.getFeature() == null ? "UNKNOWN" : row.getFeature().name();
            long[] feat = featureTotals.computeIfAbsent(featureName, k -> new long[4]);
            feat[0] += row.getRequests();
            feat[1] += row.getInputTokens();
            feat[2] += row.getOutputTokens();
            feat[3] += row.getCostMicros();

            String accountKey = row.getUserId() + ":" + (row.isOwnKey() ? "1" : "0");
            long[] acc = accountTotals.computeIfAbsent(accountKey, k -> new long[3]);
            acc[0] = row.getUserId();
            acc[1] += row.getRequests();
            acc[2] += row.getCostMicros();
        }
        List<AdminDtos.AiFeatureSpend> byFeature = featureTotals.entrySet().stream()
            .map(e -> new AdminDtos.AiFeatureSpend(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2], e.getValue()[3]))
            .sorted(Comparator.comparingLong(AdminDtos.AiFeatureSpend::costMicros).reversed())
            .toList();
        List<Long> userIds = rows.stream().map(AiUsage::getUserId).distinct().toList();
        Map<Long, String> emails = new HashMap<>();
        users.findAllById(userIds).forEach(u -> emails.put(u.getId(), u.getEmail()));
        List<AdminDtos.AiAccountSpend> topAccounts = accountTotals.entrySet().stream()
            .map(e -> new AdminDtos.AiAccountSpend(
                e.getValue()[0], emails.getOrDefault(e.getValue()[0], "#" + e.getValue()[0]),
                e.getValue()[1], e.getValue()[2], e.getKey().endsWith(":1")))
            .sorted(Comparator.comparingLong(AdminDtos.AiAccountSpend::costMicros).reversed())
            .limit(20)
            .toList();
        return new AdminDtos.AiSpendSummary(targetMonth, totalRequests, totalCost, indezyCost, ownKeyCost, byFeature, topAccounts);
    }

    /** Global offer scraper / job board site health for the admin console (no tenant exclusions). */
    @Transactional(readOnly = true)
    public OfferSiteHealthDto offerSiteHealth(Long adminId) {
        if (offerSiteHealth == null) {
            return new OfferSiteHealthDto(List.of(), List.of(), false);
        }
        return offerSiteHealth.health(null);
    }

    @Transactional(readOnly = true)
    public List<AdminDtos.FeatureState> features() {
        List<AdminDtos.FeatureState> persisted = flags.states();
        return persisted != null && !persisted.isEmpty() ? persisted : toFeatureStates(flags.all());
    }

    /** Turns a feature on or off; {@link FeatureFlagService#set} owns the transaction and race retry. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public List<AdminDtos.FeatureState> setFeature(Long adminId, FeatureFlag flag, boolean enabled) {
        return setFeature(adminId, flag, enabled, null);
    }

    /** Turns a feature on or off, enforcing an optional optimistic-lock version. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public List<AdminDtos.FeatureState> setFeature(Long adminId, FeatureFlag flag, boolean enabled, Long version) {
        Map<FeatureFlag, Boolean> updated = flags.set(flag, enabled, version);
        log.info("Administrator {} turned {} {}", adminId, flag, enabled ? "on" : "off");
        List<AdminDtos.FeatureState> persisted = flags.states();
        return persisted != null && !persisted.isEmpty() ? persisted : toFeatureStates(updated);
    }

    private User requireAccount(Long accountId) {
        return users.findById(accountId)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, accountId)));
    }

    private Map<Long, LocalDateTime> lastLoginsOf(List<User> list) {
        Map<Long, LocalDateTime> map = new HashMap<>();
        if (sessionRepository == null || list.isEmpty()) {
            return map;
        }
        List<Long> ids = list.stream().map(User::getId).toList();
        for (Object[] row : sessionRepository.findLastSeenByUserIds(ids)) {
            if (row[0] instanceof Long id && row[1] instanceof LocalDateTime seen) {
                map.put(id, seen);
            }
        }
        return map;
    }

    private LocalDateTime lastLoginOf(Long accountId) {
        if (sessionRepository == null) {
            return null;
        }
        return sessionRepository.findLastSeenByUserIds(List.of(accountId)).stream()
            .filter(row -> row[1] instanceof LocalDateTime)
            .map(row -> (LocalDateTime) row[1])
            .findFirst().orElse(null);
    }

    private static List<AdminDtos.FeatureState> toFeatureStates(Map<FeatureFlag, Boolean> states) {
        return states.entrySet().stream().sorted(Map.Entry.comparingByKey())
            .map(entry -> new AdminDtos.FeatureState(entry.getKey(), entry.getValue())).toList();
    }

    private AdminDtos.Account toDto(User user, LocalDateTime lastLoginAt) {
        return new AdminDtos.Account(user.getId(), user.getEmail(), user.getFirstName(), user.getLastName(), user.getCreatedAt(),
            user.getDisabledAt(), user.getDeletedAt() != null, admins.isAdmin(user.getEmail()),
            !Boolean.FALSE.equals(user.getEmailVerified()), Boolean.TRUE.equals(user.getTwoFactorEnabled()), lastLoginAt, user.getVersion());
    }
}
