package dev.swirlit.indezy.admin;

import dev.swirlit.indezy.ai.AiFeature;
import dev.swirlit.indezy.config.FeatureAdoptionMetrics;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T12:00:00Z"), ZoneOffset.UTC);

    @Mock
    private UserRepository users;
    @Mock
    private AdminProperties admins;
    @Mock
    private FeatureAdoptionMetrics adoption;
    @Mock
    private FeatureFlagService flags;
    @Mock
    private AccountSessionService sessions;
    @Mock
    private AccountEventService events;
    @Mock
    private ApiTokenService apiTokens;
    @Mock
    private AccountSessionRepository sessionRepository;
    @Mock
    private AccountEmailService accountEmails;
    @Mock
    private AiUsageRepository aiUsage;
    @Mock
    private OfferSiteHealthService offerSiteHealth;

    private AdminService service;

    @BeforeEach
    void setUp() {
        service = new AdminService(users, admins, adoption, flags, sessions, events, FIXED_CLOCK);
        service.setApiTokens(apiTokens);
        service.setExtendedAdminServices(sessionRepository, accountEmails, aiUsage, offerSiteHealth);
    }

    @Test
    void adminGuardsOverviewAccountsDisableForceSignOutReset2faAndResendVerification() {
        User adminUser = new User();
        adminUser.setId(1L);
        adminUser.setEmail("admin@swirlit.dev");
        User member = new User();
        member.setId(2L);
        member.setEmail("member@test.fr");
        member.setEmailVerified(false);
        member.setTwoFactorEnabled(true);

        when(users.findById(1L)).thenReturn(Optional.of(adminUser));
        when(users.findById(2L)).thenReturn(Optional.of(member));
        when(users.findById(99L)).thenReturn(Optional.empty());
        when(admins.isAdmin("admin@swirlit.dev")).thenReturn(true);
        when(admins.isAdmin("member@test.fr")).thenReturn(false);

        service.requireAdmin(1L);
        assertThatThrownBy(() -> service.requireAdmin(2L)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.requireAdmin(99L)).isInstanceOf(AccessDeniedException.class);

        when(adoption.counts()).thenReturn(Map.of("accounts", 10L, "invoices", 4L));
        when(users.countByDisabledAtIsNotNull()).thenReturn(1L);
        when(users.countByCreatedAtAfter(any())).thenReturn(3L);
        AdminDtos.Overview ov = service.overview();
        assertThat(ov.accounts()).isEqualTo(10L);

        when(users.search(any(), any())).thenReturn(new PageImpl<>(List.of(member)));
        when(users.searchByStatus(any(), eq("disabled"), any())).thenReturn(new PageImpl<>(List.of(member)));
        when(sessionRepository.findLastSeenByUserIds(any()))
            .thenReturn(List.<Object[]>of(new Object[]{2L, LocalDateTime.of(2026, 6, 10, 9, 0)}));
        assertThat(service.accounts("mem", 0).accounts()).hasSize(1);
        assertThat(service.accounts("mem", "disabled", -1).accounts().getFirst().lastLoginAt()).isNotNull();

        // Cannot disable an admin; can disable/enable member
        assertThatThrownBy(() -> service.setDisabled(1L, 1L, true)).isInstanceOf(InvalidStateException.class);
        service.setDisabled(1L, 2L, true);
        verify(sessions).endAll(2L);
        verify(apiTokens).revokeAll(2L);
        verify(events).record(2L, AccountEventType.ACCOUNT_DISABLED, null);

        service.setDisabled(1L, 2L, false);
        assertThat(member.getDisabledAt()).isNull();

        service.forceSignOut(1L, 2L);
        service.resetTwoFactor(1L, 2L);
        assertThat(member.getTwoFactorEnabled()).isFalse();

        // Resend verification: unverified succeeds, verified throws
        service.resendVerification(1L, 2L);
        verify(accountEmails).resendVerification("member@test.fr");
        member.setEmailVerified(true);
        assertThatThrownBy(() -> service.resendVerification(1L, 2L)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.forceSignOut(1L, 99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void aiSpendSiteHealthAndFeatureFlags() {
        AiUsage u1 = new AiUsage();
        u1.setUserId(2L);
        u1.setFeature(AiFeature.FIT);
        u1.setOwnKey(false);
        u1.setRequests(5);
        u1.setInputTokens(1000);
        u1.setOutputTokens(500);
        u1.setCostMicros(250_000);

        AiUsage u2 = new AiUsage();
        u2.setUserId(3L);
        u2.setFeature(null);
        u2.setOwnKey(true);
        u2.setRequests(2);
        u2.setCostMicros(100_000);

        User member = new User();
        member.setId(2L);
        member.setEmail("member@test.fr");
        when(aiUsage.findByMonthOrderByCostMicrosDesc("2026-06")).thenReturn(List.of(u1, u2));
        when(users.findAllById(List.of(2L, 3L))).thenReturn(List.of(member));

        AdminDtos.AiSpendSummary spend = service.aiSpend("2026-06");
        assertThat(spend.totalRequests()).isEqualTo(7);
        assertThat(spend.indezyKeyCostMicros()).isEqualTo(250_000);
        assertThat(spend.ownKeyCostMicros()).isEqualTo(100_000);
        assertThat(spend.byFeature()).hasSize(2);
        assertThat(spend.topAccounts()).hasSize(2);

        when(offerSiteHealth.health(null)).thenReturn(new OfferSiteHealthDto(List.of(), List.of(), true));
        assertThat(service.offerSiteHealth(1L).refreshEnabled()).isTrue();

        when(flags.all()).thenReturn(Map.of(FeatureFlag.AI, true));
        when(flags.set(FeatureFlag.AI, false, null)).thenReturn(Map.of(FeatureFlag.AI, false));
        assertThat(service.features()).hasSize(1);
        assertThat(service.setFeature(1L, FeatureFlag.AI, false).getFirst().enabled()).isFalse();

        // Fallback when extended services not wired
        AdminService minimal = new AdminService(users, admins, adoption, flags, sessions, events, FIXED_CLOCK);
        assertThat(minimal.aiSpend("bad").totalRequests()).isZero();
        assertThat(minimal.offerSiteHealth(1L).refreshEnabled()).isFalse();
    }

    @Test
    void coversBlankAllStatusDeletedFlagInvalidLastSeenRowsNullMonthAndMinimalFallbacks() {
        User deleted = new User();
        deleted.setId(5L);
        deleted.setEmail("del@test.fr");
        deleted.setDeletedAt(LocalDateTime.of(2026, 5, 1, 0, 0));
        deleted.setEmailVerified(false);
        when(users.findById(5L)).thenReturn(Optional.of(deleted));
        when(admins.isAdmin("del@test.fr")).thenReturn(false);

        // Blank status, "ALL" status, empty page, and malformed last-seen rows (non-Long id & null timestamp)
        when(users.search(any(), any())).thenReturn(new PageImpl<>(List.of(deleted)), new PageImpl<>(List.of()));
        when(sessionRepository.findLastSeenByUserIds(List.of(5L))).thenReturn(List.<Object[]>of(
            new Object[]{"bad-id", LocalDateTime.of(2026, 6, 1, 0, 0)},
            new Object[]{5L, "not-a-date"}));
        AdminDtos.AccountPage p1 = service.accounts(null, "   ", 0);
        assertThat(p1.accounts()).singleElement().satisfies(a -> {
            assertThat(a.deleted()).isTrue();
            assertThat(a.lastLoginAt()).isNull();
        });
        assertThat(service.accounts("x", "ALL", 0).accounts()).isEmpty();

        // aiSpend(null) falls back to current Paris month
        when(aiUsage.findByMonthOrderByCostMicrosDesc("2026-06")).thenReturn(List.of());
        assertThat(service.aiSpend(null).month()).isEqualTo("2026-06");

        // Minimal AdminService without optional dependencies: setDisabled, accounts, forceSignOut, resendVerification
        AdminService minimal = new AdminService(users, admins, adoption, flags, sessions, events, FIXED_CLOCK);
        when(users.search(any(), any())).thenReturn(new PageImpl<>(List.of(deleted)));
        assertThat(minimal.accounts("", 0).accounts().getFirst().lastLoginAt()).isNull();
        assertThat(minimal.setDisabled(1L, 5L, true).lastLoginAt()).isNull();
        assertThat(minimal.forceSignOut(1L, 5L).lastLoginAt()).isNull();
        assertThatThrownBy(() -> minimal.resendVerification(1L, 5L))
            .isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("unavailable");
    }
}
