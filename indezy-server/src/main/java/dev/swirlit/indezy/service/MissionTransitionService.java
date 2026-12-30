package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.MissionTransitionDtos.PlanUpdate;
import dev.swirlit.indezy.dto.MissionTransitionDtos.PlanView;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.MissionTransitionPlan;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.MissionTransitionPlanRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Evaluates T-60 / T-30 mission-end countdown and Purchase Order >= 80% consumption playbooks,
 * auto-clearing cleanly when the mission is extended, amended, or succeeded by another WON mission.
 */
@Service
@RequiredArgsConstructor
public class MissionTransitionService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final long COUNTDOWN_WINDOW_DAYS = 60;
    private static final double PO_THRESHOLD_PCT = 80.0;

    private final MissionTransitionPlanRepository plans;
    private final ProjectRepository projects;
    private final PurchaseOrderService purchaseOrders;
    private final Clock clock;

    @Transactional(readOnly = true)
    public PlanView get(Long freelanceId, Long projectId) {
        Project project = requireProject(freelanceId, projectId);
        List<Project> wonProjects = projects.findByFreelanceId(freelanceId).stream()
            .filter(p -> p.getStatus() == ProjectStatus.WON && p.getArchivedAt() == null)
            .toList();
        return evaluate(freelanceId, project, wonProjects, plans.findByProjectId(projectId).orElse(null));
    }

    @Transactional(readOnly = true)
    public List<PlanView> activePlans(Long freelanceId) {
        List<Project> wonProjects = projects.findByFreelanceId(freelanceId).stream()
            .filter(p -> p.getStatus() == ProjectStatus.WON && p.getArchivedAt() == null)
            .toList();
        if (wonProjects.isEmpty()) {
            return List.of();
        }
        Map<Long, MissionTransitionPlan> plansByProject = plans.findByFreelanceIdOrderByIdDesc(freelanceId).stream()
            .filter(p -> p.getProject() != null)
            .collect(java.util.stream.Collectors.toMap(p -> p.getProject().getId(), p -> p, (a, b) -> a));
        Map<Long, List<PurchaseOrderDtos.Order>> ordersByProject = purchaseOrders.listByProject(freelanceId);
        return wonProjects.stream()
            .map(p -> {
                List<PurchaseOrderDtos.Order> projectOrders = ordersByProject != null ?
                    ordersByProject.getOrDefault(p.getId(), List.of()) : purchaseOrders.list(freelanceId, p.getId());
                return evaluate(p, wonProjects, plansByProject.get(p.getId()), projectOrders);
            })
            .filter(v -> v.triggered() && !v.dismissed())
            .toList();
    }

    @RetriedOnRace
    @Transactional
    public PlanView update(Long freelanceId, Long projectId, PlanUpdate req) {
        Project project = requireProject(freelanceId, projectId);
        MissionTransitionPlan plan = plans.findByProjectId(projectId).orElseGet(() -> {
            MissionTransitionPlan created = new MissionTransitionPlan();
            created.setProject(project);
            created.setFreelanceId(freelanceId);
            return created;
        });
        if (req.version() != null && plan.getVersion() != null && !req.version().equals(plan.getVersion())) {
            throw new OptimisticLockingFailureException("Transition plan was modified concurrently");
        }
        plan.setTargetEndDate(project.lastDay());
        if (req.scheduledAvailabilityFlipDate() != null) {
            plan.setScheduledAvailabilityFlipDate(req.scheduledAvailabilityFlipDate());
        }
        if (req.dismissed() != null) {
            plan.setDismissedAt(req.dismissed() ? LocalDateTime.now(clock.withZone(PARIS)) : null);
        }
        if (req.stepRenewalDone() != null) {
            plan.setStepRenewalDone(req.stepRenewalDone());
        }
        if (req.stepMissionLogDone() != null) {
            plan.setStepMissionLogDone(req.stepMissionLogDone());
        }
        if (req.stepOutreachDone() != null) {
            plan.setStepOutreachDone(req.stepOutreachDone());
        }
        if (req.stepAvailabilityDone() != null) {
            plan.setStepAvailabilityDone(req.stepAvailabilityDone());
        }
        if (req.stepAlertsDone() != null) {
            plan.setStepAlertsDone(req.stepAlertsDone());
        }
        MissionTransitionPlan saved = plans.saveAndFlush(plan);
        List<Project> wonProjects = projects.findByFreelanceId(freelanceId).stream()
            .filter(p -> p.getStatus() == ProjectStatus.WON && p.getArchivedAt() == null)
            .toList();
        return evaluate(freelanceId, project, wonProjects, saved);
    }

    @Transactional(readOnly = true)
    public List<PlanView> export(Long freelanceId) {
        return plans.findByFreelanceIdOrderByIdDesc(freelanceId).stream()
            .map(p -> new PlanView(p.getProject().getId(), p.getProject().getRole(), false, null,
                p.getTargetEndDate(), null, null, p.getDismissedAt() != null, p.getDismissedAt(),
                p.getScheduledAvailabilityFlipDate(), p.isStepRenewalDone(), p.isStepMissionLogDone(),
                p.isStepOutreachDone(), p.isStepAvailabilityDone(), p.isStepAlertsDone(), p.getVersion()))
            .toList();
    }

    private PlanView evaluate(Long freelanceId, Project project, List<Project> wonProjects, MissionTransitionPlan plan) {
        return evaluate(project, wonProjects, plan, purchaseOrders.list(freelanceId, project.getId()));
    }

    private PlanView evaluate(Project project, List<Project> wonProjects, MissionTransitionPlan plan,
                              List<PurchaseOrderDtos.Order> orders) {
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        LocalDate end = project.lastDay();
        Long daysRemaining = end != null ? ChronoUnit.DAYS.between(today, end) : null;
        Double poPct = highestPoConsumptionPct(orders, today);

        boolean hasNextWon = hasOverlappingOrSubsequentWon(project, wonProjects, end, today);
        boolean endingSoon = project.getStatus() == ProjectStatus.WON && project.getArchivedAt() == null &&
            end != null && !end.isBefore(today) && daysRemaining <= COUNTDOWN_WINDOW_DAYS;
        boolean poHigh = project.getStatus() == ProjectStatus.WON && project.getArchivedAt() == null &&
            poPct != null && poPct >= PO_THRESHOLD_PCT;

        boolean triggered = !hasNextWon && (endingSoon || poHigh);
        String reason = !triggered ? null : (endingSoon && poHigh ? "END_DATE_AND_PO" : (endingSoon ? "END_DATE" : "PO_CONSUMPTION"));

        return new PlanView(
            project.getId(),
            project.getRole(),
            triggered,
            reason,
            end,
            daysRemaining,
            poPct,
            plan != null && plan.getDismissedAt() != null,
            plan != null ? plan.getDismissedAt() : null,
            plan != null ? plan.getScheduledAvailabilityFlipDate() : null,
            plan != null && plan.isStepRenewalDone(),
            plan != null && plan.isStepMissionLogDone(),
            plan != null && plan.isStepOutreachDone(),
            plan != null && plan.isStepAvailabilityDone(),
            plan != null && plan.isStepAlertsDone(),
            plan != null ? plan.getVersion() : null
        );
    }

    private static Double highestPoConsumptionPct(List<PurchaseOrderDtos.Order> orders, LocalDate today) {
        if (orders == null || orders.isEmpty()) {
            return null;
        }
        double maxPct = -1;
        for (PurchaseOrderDtos.Order o : orders) {
            if (o.usage() == null || o.usage().share() == null) {
                continue;
            }
            if (o.periodStart() != null && o.periodStart().isAfter(today)) {
                continue;
            }
            LocalDate effectiveEnd = o.usage().periodEnd();
            boolean ended = effectiveEnd != null && effectiveEnd.isBefore(today);
            if (ended && o.usage().level() != PurchaseOrderDtos.Level.EXCEEDED) {
                continue;
            }
            double pct = o.usage().share().doubleValue() * 100.0;
            maxPct = Math.max(maxPct, pct);
        }
        return maxPct >= 0 ? Math.round(maxPct * 10.0) / 10.0 : null;
    }

    private static boolean hasOverlappingOrSubsequentWon(Project current, List<Project> wonProjects, LocalDate end, LocalDate today) {
        LocalDate ref = end != null ? end : today.plusDays(COUNTDOWN_WINDOW_DAYS);
        for (Project other : wonProjects) {
            if (Objects.equals(other.getId(), current.getId())) {
                continue;
            }
            LocalDate otherEnd = other.lastDay();
            boolean startsNearOrAfter = other.getStartDate() != null && !other.getStartDate().isBefore(today);
            boolean extendsPast = otherEnd == null || otherEnd.isAfter(ref);
            if (startsNearOrAfter && extendsPast) {
                return true;
            }
        }
        return false;
    }

    private Project requireProject(Long freelanceId, Long projectId) {
        return projects.findById(projectId)
            .filter(p -> p.getFreelance() != null && Objects.equals(p.getFreelance().getId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
    }
}
