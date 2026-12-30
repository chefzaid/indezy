package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.MissionTransitionDtos.PlanUpdate;
import dev.swirlit.indezy.dto.MissionTransitionDtos.PlanView;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.MissionTransitionPlan;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.MissionTransitionPlanRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MissionTransitionServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-01T10:00:00Z"), ZoneId.of("Europe/Paris"));

    @Mock
    private MissionTransitionPlanRepository plans;
    @Mock
    private ProjectRepository projects;
    @Mock
    private PurchaseOrderService purchaseOrders;

    private MissionTransitionService service;
    private Freelance freelance;

    @BeforeEach
    void setUp() {
        service = new MissionTransitionService(plans, projects, purchaseOrders, FIXED_CLOCK);
        freelance = new Freelance();
        freelance.setId(1L);
        lenient().when(purchaseOrders.list(any(), any())).thenReturn(List.of());
        lenient().when(plans.findByProjectId(any())).thenReturn(Optional.empty());
        lenient().when(plans.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(plans.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private Project wonProject(long id, LocalDate start, LocalDate end) {
        Project p = new Project();
        p.setId(id);
        p.setFreelance(freelance);
        p.setRole("Mission " + id);
        p.setStatus(ProjectStatus.WON);
        p.setStartDate(start);
        p.setEndedOn(end);
        return p;
    }

    private PurchaseOrderDtos.Order poWithShare(long projectId, String share) {
        return new PurchaseOrderDtos.Order(
            1L, projectId, "PO-1", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
            new BigDecimal("100"), new BigDecimal("70000"), null, List.of(),
            new PurchaseOrderDtos.Usage(new BigDecimal("100"), new BigDecimal("70000"), LocalDate.of(2026, 12, 31),
                new BigDecimal("85"), new BigDecimal("59500"), new BigDecimal(share), new BigDecimal("15"),
                PurchaseOrderDtos.Level.NEAR), 0L);
    }

    @Test
    void evaluatesEndDatePoConsumptionBothAndAutoClearsWhenNextWonExists() {
        // Ending in 30 days -> END_DATE
        Project endingSoon = wonProject(10L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 7, 1));
        when(projects.findById(10L)).thenReturn(Optional.of(endingSoon));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(endingSoon));

        PlanView endOnly = service.get(1L, 10L);
        assertThat(endOnly.triggered()).isTrue();
        assertThat(endOnly.triggerReason()).isEqualTo("END_DATE");
        assertThat(endOnly.daysRemaining()).isEqualTo(30L);

        // Ending in 30 days + PO >= 80% -> END_DATE_AND_PO
        when(purchaseOrders.list(1L, 10L)).thenReturn(List.of(poWithShare(10L, "0.85")));
        PlanView both = service.get(1L, 10L);
        assertThat(both.triggerReason()).isEqualTo("END_DATE_AND_PO");
        assertThat(both.poConsumptionPct()).isEqualTo(85.0);

        // Far end date + PO >= 80% -> PO_CONSUMPTION
        endingSoon.setEndedOn(LocalDate.of(2027, 1, 1));
        PlanView poOnly = service.get(1L, 10L);
        assertThat(poOnly.triggerReason()).isEqualTo("PO_CONSUMPTION");

        // Auto-clears when a succeeding WON mission starts >= today and extends past ref
        Project nextWon = wonProject(11L, LocalDate.of(2026, 7, 1), null);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(endingSoon, nextWon));
        assertThat(service.get(1L, 10L).triggered()).isFalse();
        assertThat(service.activePlans(1L)).isEmpty();
    }

    @Test
    void updateActivePlansExportOptimisticLockAndMissingProject() {
        Project p = wonProject(10L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 25));
        when(projects.findById(10L)).thenReturn(Optional.of(p));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(p));

        PlanView created = service.update(1L, 10L, new PlanUpdate(
            LocalDate.of(2026, 6, 20), false, true, true, true, true, true, null));
        assertThat(created.stepRenewalDone()).isTrue();
        assertThat(created.stepAlertsDone()).isTrue();
        assertThat(created.dismissed()).isFalse();
        assertThat(service.activePlans(1L)).hasSize(1);

        // Dismiss + optimistic lock conflict
        MissionTransitionPlan existing = new MissionTransitionPlan();
        existing.setId(5L);
        existing.setProject(p);
        existing.setFreelanceId(1L);
        existing.setVersion(3L);
        when(plans.findByProjectId(10L)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(1L, 10L, new PlanUpdate(null, true, null, null, null, null, null, 1L)))
            .isInstanceOf(OptimisticLockingFailureException.class);

        PlanView dismissed = service.update(1L, 10L, new PlanUpdate(null, true, false, false, false, false, false, 3L));
        assertThat(dismissed.dismissed()).isTrue();
        when(plans.findByFreelanceIdOrderByIdDesc(1L)).thenReturn(List.of(existing));
        assertThat(service.activePlans(1L)).isEmpty();
        assertThat(service.export(1L)).hasSize(1);

        when(projects.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(1L, 99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void ignoresEndedNonExceededAndFuturePurchaseOrdersWhenEvaluatingConsumption() {
        Project mission = wonProject(12L, LocalDate.of(2025, 1, 1), LocalDate.of(2027, 6, 1));
        when(projects.findById(12L)).thenReturn(Optional.of(mission));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(mission));

        // Completed 2025 PO (100% used, ended 2025-12-31, NOT exceeded) + active 2026 PO (25% used) + future 2027 PO (95% mock)
        PurchaseOrderDtos.Order endedFull = new PurchaseOrderDtos.Order(
            1L, 12L, "PO-2025", LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31),
            new BigDecimal("100"), null, null, List.of(),
            new PurchaseOrderDtos.Usage(new BigDecimal("100"), null, LocalDate.of(2025, 12, 31),
                new BigDecimal("100"), null, new BigDecimal("1.00"), BigDecimal.ZERO, PurchaseOrderDtos.Level.NEAR), 0L);
        PurchaseOrderDtos.Order activeLow = new PurchaseOrderDtos.Order(
            2L, 12L, "PO-2026", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
            new BigDecimal("100"), null, null, List.of(),
            new PurchaseOrderDtos.Usage(new BigDecimal("100"), null, LocalDate.of(2026, 12, 31),
                new BigDecimal("25"), null, new BigDecimal("0.25"), new BigDecimal("75"), PurchaseOrderDtos.Level.OK), 0L);
        PurchaseOrderDtos.Order futurePo = new PurchaseOrderDtos.Order(
            3L, 12L, "PO-2027", LocalDate.of(2027, 1, 1), LocalDate.of(2027, 6, 1),
            new BigDecimal("100"), null, null, List.of(),
            new PurchaseOrderDtos.Usage(new BigDecimal("100"), null, LocalDate.of(2027, 6, 1),
                new BigDecimal("95"), null, new BigDecimal("0.95"), new BigDecimal("5"), PurchaseOrderDtos.Level.NEAR), 0L);
        when(purchaseOrders.list(1L, 12L)).thenReturn(List.of(endedFull, activeLow, futurePo));

        PlanView view = service.get(1L, 12L);
        assertThat(view.triggered()).isFalse();
        assertThat(view.poConsumptionPct()).isEqualTo(25.0);

        // An ended PO that WAS exceeded (>100%) still triggers PO_CONSUMPTION so overruns aren't hidden
        PurchaseOrderDtos.Order endedExceeded = new PurchaseOrderDtos.Order(
            4L, 12L, "PO-OVER", LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31),
            new BigDecimal("100"), null, null, List.of(),
            new PurchaseOrderDtos.Usage(new BigDecimal("100"), null, LocalDate.of(2025, 12, 31),
                new BigDecimal("110"), null, new BigDecimal("1.10"), new BigDecimal("-10"), PurchaseOrderDtos.Level.EXCEEDED), 0L);
        when(purchaseOrders.list(1L, 12L)).thenReturn(List.of(endedExceeded, activeLow));
        PlanView overrun = service.get(1L, 12L);
        assertThat(overrun.triggered()).isTrue();
        assertThat(overrun.triggerReason()).isEqualTo("PO_CONSUMPTION");
        assertThat(overrun.poConsumptionPct()).isEqualTo(110.0);
    }

    @Test
    void coversNonWonArchivedPastEndNullUsageSucceedingWonEdgeCasesAndOwnershipGuards() {
        // Non-WON, archived, past end date, and null end date do not trigger
        Project lost = wonProject(20L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 15));
        lost.setStatus(ProjectStatus.LOST);
        Project archived = wonProject(21L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 15));
        archived.setArchivedAt(java.time.LocalDateTime.of(2026, 5, 1, 9, 0));
        Project pastEnd = wonProject(22L, LocalDate.of(2025, 1, 1), LocalDate.of(2026, 5, 1));
        Project noEnd = wonProject(23L, LocalDate.of(2026, 1, 1), null);

        when(projects.findByFreelanceId(1L)).thenReturn(List.of(lost, archived, pastEnd, noEnd));
        when(projects.findById(20L)).thenReturn(Optional.of(lost));
        when(projects.findById(21L)).thenReturn(Optional.of(archived));
        when(projects.findById(22L)).thenReturn(Optional.of(pastEnd));
        when(projects.findById(23L)).thenReturn(Optional.of(noEnd));

        assertThat(service.get(1L, 20L).triggered()).isFalse();
        assertThat(service.get(1L, 21L).triggered()).isFalse();
        assertThat(service.get(1L, 22L).triggered()).isFalse();
        assertThat(service.get(1L, 23L).daysRemaining()).isNull();

        // PO with null usage, null share, null periodStart/periodEnd
        PurchaseOrderDtos.Order nullUsage = new PurchaseOrderDtos.Order(
            1L, 23L, "PO-N", null, null, null, null, null, List.of(), null, 0L);
        PurchaseOrderDtos.Order nullShare = new PurchaseOrderDtos.Order(
            2L, 23L, "PO-S", null, null, null, null, null, List.of(),
            new PurchaseOrderDtos.Usage(null, null, null, BigDecimal.ZERO, null, null, null, PurchaseOrderDtos.Level.OK), 0L);
        PurchaseOrderDtos.Order openEndHigh = new PurchaseOrderDtos.Order(
            3L, 23L, "PO-O", null, null, new BigDecimal("10"), null, null, List.of(),
            new PurchaseOrderDtos.Usage(new BigDecimal("10"), null, null, new BigDecimal("9"), null, new BigDecimal("0.90"),
                BigDecimal.ONE, PurchaseOrderDtos.Level.NEAR), 0L);
        when(purchaseOrders.list(1L, 23L)).thenReturn(List.of(nullUsage, nullShare, openEndHigh));
        assertThat(service.get(1L, 23L).triggerReason()).isEqualTo("PO_CONSUMPTION");

        // hasOverlappingOrSubsequentWon false cases: other has null startDate, earlier startDate, or ends before ref
        Project endingSoon = wonProject(30L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 7, 1));
        Project otherNullStart = wonProject(31L, null, LocalDate.of(2027, 1, 1));
        Project otherEarlyStart = wonProject(32L, LocalDate.of(2026, 5, 1), LocalDate.of(2027, 1, 1));
        Project otherShortEnd = wonProject(33L, LocalDate.of(2026, 6, 10), LocalDate.of(2026, 6, 20));
        Project otherLongEnd = wonProject(34L, LocalDate.of(2026, 6, 15), LocalDate.of(2027, 1, 1));
        when(projects.findById(30L)).thenReturn(Optional.of(endingSoon));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(endingSoon, otherNullStart, otherEarlyStart, otherShortEnd));
        assertThat(service.get(1L, 30L).triggered()).isTrue();
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(endingSoon, otherLongEnd));
        assertThat(service.get(1L, 30L).triggered()).isFalse();

        // Ownership checks: null freelance & wrong freelance
        Project orphan = new Project();
        orphan.setId(40L);
        Project foreign = new Project();
        foreign.setId(41L);
        Freelance otherFl = new Freelance();
        otherFl.setId(99L);
        foreign.setFreelance(otherFl);
        when(projects.findById(40L)).thenReturn(Optional.of(orphan));
        when(projects.findById(41L)).thenReturn(Optional.of(foreign));
        assertThatThrownBy(() -> service.get(1L, 40L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get(1L, 41L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversNoOpUpdateNewPlanWithVersionMixedProjectsInActivePlansAndNonDismissedExport() {
        Project endingSoon = wonProject(50L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 25));
        Project archivedWon = wonProject(51L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 25));
        archivedWon.setArchivedAt(java.time.LocalDateTime.of(2026, 5, 1, 8, 0));
        Project lost = wonProject(52L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 25));
        lost.setStatus(ProjectStatus.LOST);
        Project farWon = wonProject(53L, LocalDate.of(2025, 1, 1), LocalDate.of(2027, 6, 1));

        when(projects.findById(50L)).thenReturn(Optional.of(endingSoon));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(endingSoon, archivedWon, lost, farWon));

        // activePlans filters out archived WON, LOST, and non-triggered WON
        assertThat(service.activePlans(1L)).singleElement().satisfies(v -> assertThat(v.projectId()).isEqualTo(50L));

        // update() with all optional fields null and req.version != null while new plan has plan.version == null
        PlanView untouched = service.update(1L, 50L, new PlanUpdate(null, null, null, null, null, null, null, 7L));
        assertThat(untouched.dismissed()).isFalse();
        assertThat(untouched.stepRenewalDone()).isFalse();

        // export() with a non-dismissed plan (dismissedAt == null)
        MissionTransitionPlan nonDismissed = new MissionTransitionPlan();
        nonDismissed.setId(9L);
        nonDismissed.setProject(endingSoon);
        nonDismissed.setFreelanceId(1L);
        when(plans.findByFreelanceIdOrderByIdDesc(1L)).thenReturn(List.of(nonDismissed));
        assertThat(service.export(1L)).singleElement().satisfies(v -> assertThat(v.dismissed()).isFalse());
    }
}
