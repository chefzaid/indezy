package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ProjectReferralDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectReferral;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ReferralBonusKind;
import dev.swirlit.indezy.model.enums.ReferralDirection;
import dev.swirlit.indezy.model.enums.ReferralStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ProjectReferralRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProjectReferralServiceTest {

    @Mock
    private ProjectRepository projects;
    @Mock
    private ProjectReferralRepository referrals;
    @Mock
    private ActivityReportRepository reports;

    private ProjectReferralService service;

    @BeforeEach
    void setUp() {
        service = new ProjectReferralService(projects, referrals, reports);
    }

    private ActivityReport cra(Project p, ActivityReportStatus status, int fullDays) {
        ActivityReport r = new ActivityReport();
        r.setProject(p);
        r.setStatus(status);
        r.setDays(java.util.stream.IntStream.rangeClosed(1, fullDays)
            .mapToObj(d -> new ActivityDay(LocalDate.of(2026, 5, d), ActivityDayType.WORKED, false))
            .toList());
        return r;
    }

    @Test
    void saveValidatesBonusAndExcludesRejectedCrasFromEarnedAndBonusCalculation() {
        Client client = new Client();
        client.setCompanyName("Acme");
        Project regie = new Project();
        regie.setId(10L);
        regie.setRole("Lead Java");
        regie.setClient(client);
        regie.setDailyRate(700);
        regie.setPricingKind(OfferPricingKind.REGIE);

        when(projects.findById(10L)).thenReturn(Optional.of(regie));

        // Validation guards: mismatched kind/amount and percent > 100
        assertThatThrownBy(() -> service.save(10L, new ProjectReferralDtos.Referral(
            "Alice", ReferralDirection.I_PAY, ReferralBonusKind.FIXED, null, ReferralStatus.DUE, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.save(10L, new ProjectReferralDtos.Referral(
            "Alice", ReferralDirection.I_PAY, ReferralBonusKind.PERCENT, new BigDecimal("101"), ReferralStatus.DUE, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);

        when(referrals.findByProjectId(10L)).thenReturn(Optional.empty());
        when(referrals.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        // 10 validated days + 5 rejected days -> only 10 days must count!
        ActivityReport validated = cra(regie, ActivityReportStatus.VALIDATED, 10);
        ActivityReport rejected = cra(regie, ActivityReportStatus.REJECTED, 5);
        when(reports.findByProjectIdOrderByReportYearDescReportMonthDesc(10L)).thenReturn(List.of(validated, rejected));

        ProjectReferralDtos.View saved = service.save(10L, new ProjectReferralDtos.Referral(
            "  Alice  ", ReferralDirection.I_PAY, ReferralBonusKind.PERCENT, new BigDecimal("10"),
            ReferralStatus.DUE, LocalDate.of(2026, 6, 1), "  Note  ", null));

        assertThat(saved.workedDays()).isEqualTo(10.0);
        assertThat(saved.earned()).isEqualByComparingTo("7000.00");
        assertThat(saved.bonus()).isEqualByComparingTo("700.00");
        assertThat(saved.referral().paidOn()).isNull(); // non-PAID clears paidOn

        // Summary excludes rejected CRAs and handles FORFAIT + PER_DAY + FIXED + PAID
        Project forfait = new Project();
        forfait.setId(11L);
        forfait.setRole("Audit");
        forfait.setPricingKind(OfferPricingKind.FORFAIT);
        forfait.setFixedBudget(20_000);

        ProjectReferral ref1 = new ProjectReferral();
        ref1.setProjectId(10L);
        ref1.setReferrer("Alice");
        ref1.setDirection(ReferralDirection.I_PAY);
        ref1.setBonusKind(ReferralBonusKind.PER_DAY);
        ref1.setBonusAmount(new BigDecimal("50"));
        ref1.setStatus(ReferralStatus.DUE);

        ProjectReferral ref2 = new ProjectReferral();
        ref2.setProjectId(11L);
        ref2.setReferrer("Bob");
        ref2.setDirection(ReferralDirection.I_RECEIVE);
        ref2.setBonusKind(ReferralBonusKind.FIXED);
        ref2.setBonusAmount(new BigDecimal("1000"));
        ref2.setStatus(ReferralStatus.PROMISED);

        when(projects.findByFreelanceId(1L)).thenReturn(List.of(regie, forfait));
        when(referrals.findByProjectIdIn(Set.of(10L, 11L))).thenReturn(List.of(ref1, ref2));
        when(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(validated, rejected));

        ProjectReferralDtos.Summary summary = service.summary(1L);
        assertThat(summary.toPay()).isEqualByComparingTo("500.00"); // 10 validated days * 50 EUR (not 15!)
        assertThat(summary.toReceive()).isEqualByComparingTo("1000.00");

        when(referrals.findByProjectId(10L)).thenReturn(Optional.of(ref1));
        assertThat(service.get(10L)).isPresent();
        service.delete(10L);
        verify(referrals).delete(ref1);

        when(projects.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(99L)).isInstanceOf(ResourceNotFoundException.class);

        // Blank note -> null; FORFAIT with null fixedBudget and REGIE with null dailyRate yield 0 earned
        Project forfaitNullBudget = new Project();
        forfaitNullBudget.setId(12L);
        forfaitNullBudget.setRole("Forfait Null");
        forfaitNullBudget.setPricingKind(OfferPricingKind.FORFAIT);
        forfaitNullBudget.setFixedBudget(null);
        when(projects.findById(12L)).thenReturn(Optional.of(forfaitNullBudget));
        when(referrals.findByProjectId(12L)).thenReturn(Optional.empty());
        when(reports.findByProjectIdOrderByReportYearDescReportMonthDesc(12L)).thenReturn(List.of());
        ProjectReferralDtos.View savedForfait = service.save(12L, new ProjectReferralDtos.Referral(
            "Bob", ReferralDirection.I_RECEIVE, ReferralBonusKind.PERCENT, new BigDecimal("10"),
            ReferralStatus.DUE, null, "   ", null));
        assertThat(savedForfait.earned()).isEqualByComparingTo("0");
        assertThat(savedForfait.referral().note()).isNull();

        Project regieNullRate = new Project();
        regieNullRate.setId(13L);
        regieNullRate.setRole("Regie Null");
        regieNullRate.setPricingKind(OfferPricingKind.REGIE);
        regieNullRate.setDailyRate(null);
        when(projects.findById(13L)).thenReturn(Optional.of(regieNullRate));
        when(referrals.findByProjectId(13L)).thenReturn(Optional.empty());
        when(reports.findByProjectIdOrderByReportYearDescReportMonthDesc(13L)).thenReturn(List.of());
        ProjectReferralDtos.View savedRegie = service.save(13L, new ProjectReferralDtos.Referral(
            "Bob", ReferralDirection.I_RECEIVE, ReferralBonusKind.PERCENT, new BigDecimal("10"),
            ReferralStatus.DUE, null, null, null));
        assertThat(savedRegie.earned()).isEqualByComparingTo("0");
    }
}
