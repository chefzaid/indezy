package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ForfaitTrackingDtos;
import dev.swirlit.indezy.dto.ProjectReferralDtos;
import dev.swirlit.indezy.dto.RecurringExpenseDtos;
import dev.swirlit.indezy.dto.UnavailabilityDtos;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.dto.WorkspaceImportReport.Kind;
import dev.swirlit.indezy.simulator.SimulatorDtos;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Restores Wave 1–5 and Mission Ops sections from a GDPR workspace export: simulation scenarios, recurring expenses,
 * unavailability periods, project referrals, forfait milestones &amp; time entries, mission log entries,
 * subcontractors &amp; entries, and mission transition playbooks.
 */
final class WorkspaceWaveImportSections {

    private final Long freelanceId;
    private final ImportExtendedWriters extended;
    private final Validator validator;
    private final boolean apply;
    private final Map<Long, Long> projectIds;
    private final WorkspaceSubcontractingImportHelper missionOps;

    WorkspaceWaveImportSections(Long freelanceId, ImportExtendedWriters extended, Validator validator, boolean apply,
                                Map<Long, Long> contactIds, Map<Long, Long> projectIds) {
        this.freelanceId = freelanceId;
        this.extended = extended;
        this.validator = validator;
        this.apply = apply;
        this.projectIds = projectIds;
        this.missionOps = new WorkspaceSubcontractingImportHelper(freelanceId, extended, validator, apply, contactIds, projectIds);
    }

    void run(List<WorkspaceImportReport.Section> sections, WorkspaceImportFile file) {
        if (extended.getSimulatorScenarios() != null) {
            sections.add(simulationScenarios(file.simulationScenarios()));
        }
        if (extended.getRecurringExpenses() != null) {
            sections.add(recurringExpenses(file.recurringExpenses()));
        }
        if (extended.getUnavailability() != null) {
            sections.add(unavailabilityPeriods(file.unavailabilityPeriods()));
        }
        if (extended.getProjectReferrals() != null) {
            sections.add(projectReferrals(file.projectReferrals()));
        }
        if (extended.getForfaitTracking() != null) {
            sections.add(projectMilestones(file.projectMilestones()));
            sections.add(projectTimeEntries(file.projectTimeEntries()));
        }
        if (extended.getMissionLogs() != null) {
            sections.add(missionOps.missionLogEntries(file.missionLogEntries()));
        }
        if (extended.getSubcontracting() != null) {
            sections.add(missionOps.projectSubcontractors(file.projectSubcontractors()));
            sections.add(missionOps.subcontractorEntries(file.subcontractorEntries()));
        }
        if (extended.getMissionTransitions() != null) {
            sections.add(missionOps.missionTransitionPlans(file.missionTransitionPlans()));
        }
    }

    private WorkspaceImportReport.Section simulationScenarios(List<SimulatorDtos.ScenarioDto> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.SIMULATION_SCENARIOS);
        Set<String> existing = extended.getSimulatorScenarios().list(freelanceId).stream()
            .map(s -> ImportWorkspaceIndex.name(s.name()) + "|" + s.taxYear())
            .collect(Collectors.toCollection(HashSet::new));
        for (SimulatorDtos.ScenarioDto item : items) {
            String label = Objects.toString(item.name(), "Scenario");
            String key = ImportWorkspaceIndex.name(item.name()) + "|" + item.taxYear();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            SimulatorDtos.ScenarioRequest req = new SimulatorDtos.ScenarioRequest(item.name(), item.description(),
                item.taxYear(), item.favorite(), item.input(), null);
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getSimulatorScenarios().create(freelanceId, req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section recurringExpenses(List<RecurringExpenseDtos.RecurringView> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.RECURRING_EXPENSES);
        Set<String> existing = extended.getRecurringExpenses().listRecurring(freelanceId).stream()
            .map(r -> ImportWorkspaceIndex.name(r.label()) + "|" + r.category() + "|" + r.frequency() + "|" + r.amountTtc())
            .collect(Collectors.toCollection(HashSet::new));
        for (RecurringExpenseDtos.RecurringView item : items) {
            String label = Objects.toString(item.label(), "Recurring expense");
            String key = ImportWorkspaceIndex.name(item.label()) + "|" + item.category() + "|" + item.frequency() + "|" + item.amountTtc();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            Long rawMappedProject = item.projectId() == null ? null : projectIds.get(item.projectId());
            boolean hasProject = rawMappedProject != null;
            Long mappedProject = Objects.equals(rawMappedProject, WorkspaceImportRun.PENDING) ? null : rawMappedProject;
            RecurringExpenseDtos.RecurringWrite req = new RecurringExpenseDtos.RecurringWrite(item.label(), item.category(),
                item.amountTtc(), item.vatRate(), item.frequency(), item.dayOfMonth() > 0 ? item.dayOfMonth() : 1,
                mappedProject, item.rebillable() && hasProject, item.active(), null);
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getRecurringExpenses().createRecurring(freelanceId, req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section unavailabilityPeriods(List<UnavailabilityDtos.PeriodView> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.UNAVAILABILITY_PERIODS);
        Set<String> existing = extended.getUnavailability().list(freelanceId).stream()
            .map(p -> p.startDate() + "|" + p.endDate() + "|" + p.kind())
            .collect(Collectors.toCollection(HashSet::new));
        for (UnavailabilityDtos.PeriodView item : items) {
            String label = blank(item.label()) != null ? item.label() : (item.startDate() + " – " + item.endDate());
            String key = item.startDate() + "|" + item.endDate() + "|" + item.kind();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            UnavailabilityDtos.PeriodWrite req = new UnavailabilityDtos.PeriodWrite(item.startDate(), item.endDate(),
                item.kind(), item.label(), item.blockBooking(), item.prefillCraAbsence(), null);
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (item.startDate() != null && item.endDate() != null && item.endDate().isBefore(item.startDate())) {
                section.invalid(label, "End date is before start date");
                continue;
            }
            if (apply) {
                extended.getUnavailability().create(freelanceId, req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section projectReferrals(List<ProjectReferralDtos.View> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.PROJECT_REFERRALS);
        Set<Long> existingProjects = extended.getProjectReferrals().summary(freelanceId).referrals().stream()
            .map(ProjectReferralDtos.View::projectId).filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
        Set<String> seenKeys = new HashSet<>();
        for (ProjectReferralDtos.View item : items) {
            String label = item.referral() != null && blank(item.referral().referrer()) != null ?
                item.referral().referrer() : Objects.toString(item.role(), "Referral");
            Long mappedProject = item.projectId() == null ? null : projectIds.get(item.projectId());
            if (mappedProject == null) {
                section.invalid(label, "Its opportunity is not in the file");
                continue;
            }
            if (item.referral() == null) {
                section.invalid(label, "Missing referral details");
                continue;
            }
            String key = keyId(item.projectId(), mappedProject);
            if (existingProjects.contains(mappedProject) || seenKeys.contains(key)) {
                section.duplicate(label);
                continue;
            }
            ProjectReferralDtos.Referral req = new ProjectReferralDtos.Referral(item.referral().referrer(),
                item.referral().direction(), item.referral().bonusKind(), item.referral().bonusAmount(),
                item.referral().status(), item.referral().paidOn(), item.referral().note(), null);
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getProjectReferrals().save(mappedProject, req);
            }
            seenKeys.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section projectMilestones(List<ForfaitTrackingDtos.MilestoneView> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.PROJECT_MILESTONES);
        Set<String> existing = extended.getForfaitTracking().exportMilestones(freelanceId).stream()
            .map(m -> m.projectId() + "|" + ImportWorkspaceIndex.name(m.title()) + "|" + m.amountHt())
            .collect(Collectors.toCollection(HashSet::new));
        for (ForfaitTrackingDtos.MilestoneView item : items) {
            String label = Objects.toString(item.title(), "Milestone");
            Long mappedProject = item.projectId() == null ? null : projectIds.get(item.projectId());
            if (mappedProject == null) {
                section.invalid(label, "Its opportunity is not in the file");
                continue;
            }
            String key = keyId(item.projectId(), mappedProject) + "|" + ImportWorkspaceIndex.name(item.title()) + "|" + item.amountHt();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            ForfaitTrackingDtos.MilestoneWrite req = new ForfaitTrackingDtos.MilestoneWrite(item.title(),
                item.percentage(), item.amountHt(), item.dueDate(), item.status(), item.sortOrder(), true, null);
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getForfaitTracking().createMilestone(freelanceId, mappedProject, req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section projectTimeEntries(List<ForfaitTrackingDtos.TimeEntryView> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.PROJECT_TIME_ENTRIES);
        Set<String> existing = extended.getForfaitTracking().exportTimeEntries(freelanceId).stream()
            .map(t -> t.projectId() + "|" + t.workedOn() + "|" + t.days() + "|" + ImportWorkspaceIndex.name(t.note()))
            .collect(Collectors.toCollection(HashSet::new));
        for (ForfaitTrackingDtos.TimeEntryView item : items) {
            String label = Objects.toString(item.workedOn(), "") + " (" + item.days() + "j)";
            Long mappedProject = item.projectId() == null ? null : projectIds.get(item.projectId());
            if (mappedProject == null) {
                section.invalid(label, "Its opportunity is not in the file");
                continue;
            }
            String key = keyId(item.projectId(), mappedProject) + "|" + item.workedOn() + "|" + item.days() + "|" +
                ImportWorkspaceIndex.name(item.note());
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            ForfaitTrackingDtos.TimeEntryWrite req = new ForfaitTrackingDtos.TimeEntryWrite(item.workedOn(), item.days(), item.note());
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getForfaitTracking().addTimeEntry(freelanceId, mappedProject, req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private static String keyId(Long fileId, Long mappedId) {
        return mappedId == WorkspaceImportRun.PENDING ? "new:" + fileId : String.valueOf(mappedId);
    }

    private <T> String violations(T item) {
        Set<ConstraintViolation<T>> found = validator.validate(item);
        return found.stream().map(ConstraintViolation::getMessage).sorted().collect(Collectors.joining(", "));
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
