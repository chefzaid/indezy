package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ForfaitTrackingDtos;
import dev.swirlit.indezy.dto.MissionLogDtos;
import dev.swirlit.indezy.dto.MissionTransitionDtos;
import dev.swirlit.indezy.dto.ProjectReferralDtos;
import dev.swirlit.indezy.dto.RecurringExpenseDtos;
import dev.swirlit.indezy.dto.SubcontractingDtos;
import dev.swirlit.indezy.dto.UnavailabilityDtos;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.dto.WorkspaceImportReport.Kind;
import dev.swirlit.indezy.simulator.SimulatorDtos;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import java.util.HashMap;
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
    private final Map<Long, Long> contactIds;
    private final Map<Long, Long> projectIds;
    private final Map<Long, Long> subcontractorIds = new HashMap<>();
    private final Map<Long, Long> subcontractorProjects = new HashMap<>();

    WorkspaceWaveImportSections(Long freelanceId, ImportExtendedWriters extended, Validator validator, boolean apply,
                                Map<Long, Long> contactIds, Map<Long, Long> projectIds) {
        this.freelanceId = freelanceId;
        this.extended = extended;
        this.validator = validator;
        this.apply = apply;
        this.contactIds = contactIds;
        this.projectIds = projectIds;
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
            sections.add(missionLogEntries(file.missionLogEntries()));
        }
        if (extended.getSubcontracting() != null) {
            sections.add(projectSubcontractors(file.projectSubcontractors()));
            sections.add(subcontractorEntries(file.subcontractorEntries()));
        }
        if (extended.getMissionTransitions() != null) {
            sections.add(missionTransitionPlans(file.missionTransitionPlans()));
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
            Long mappedProject = item.projectId() == null ? null : projectIds.get(item.projectId());
            if (Objects.equals(mappedProject, WorkspaceImportRun.PENDING)) {
                mappedProject = null;
            }
            RecurringExpenseDtos.RecurringWrite req = new RecurringExpenseDtos.RecurringWrite(item.label(), item.category(),
                item.amountTtc(), item.vatRate(), item.frequency(), item.dayOfMonth() > 0 ? item.dayOfMonth() : 1,
                mappedProject, item.rebillable() && mappedProject != null, item.active(), null);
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

    private WorkspaceImportReport.Section missionLogEntries(List<MissionLogDtos.EntryView> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.MISSION_LOG_ENTRIES);
        Set<String> existing = extended.getMissionLogs().export(freelanceId).stream()
            .map(e -> e.projectId() + "|" + e.weekStart() + "|" + ImportWorkspaceIndex.name(e.summary()))
            .collect(Collectors.toCollection(HashSet::new));
        for (MissionLogDtos.EntryView item : items) {
            String label = Objects.toString(item.weekStart(), "Mission log");
            Long mappedProject = item.projectId() == null ? null : projectIds.get(item.projectId());
            if (mappedProject == null) {
                section.invalid(label, "Its opportunity is not in the file");
                continue;
            }
            String key = keyId(item.projectId(), mappedProject) + "|" + item.weekStart() + "|" + ImportWorkspaceIndex.name(item.summary());
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            MissionLogDtos.EntryWrite req = new MissionLogDtos.EntryWrite(item.weekStart(), item.summary(),
                item.impactTags(), item.includeInCra(), null);
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getMissionLogs().create(freelanceId, mappedProject, req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section projectSubcontractors(List<SubcontractingDtos.SubcontractorView> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.PROJECT_SUBCONTRACTORS);
        Map<String, SubcontractingDtos.SubcontractorView> existingByKey = new HashMap<>();
        for (SubcontractingDtos.SubcontractorView ex : extended.getSubcontracting().exportSubcontractors(freelanceId)) {
            existingByKey.put(ex.projectId() + "|" + ImportWorkspaceIndex.name(ex.partnerName()), ex);
        }
        for (SubcontractingDtos.SubcontractorView item : items) {
            String label = Objects.toString(item.partnerName(), "Subcontractor");
            Long mappedProject = item.projectId() == null ? null : projectIds.get(item.projectId());
            if (mappedProject == null) {
                section.invalid(label, "Its opportunity is not in the file");
                continue;
            }
            String key = keyId(item.projectId(), mappedProject) + "|" + ImportWorkspaceIndex.name(item.partnerName());
            SubcontractingDtos.SubcontractorView already = existingByKey.get(key);
            if (already != null) {
                if (item.id() != null) {
                    subcontractorIds.put(item.id(), already.id());
                    subcontractorProjects.put(item.id(), mappedProject);
                }
                section.duplicate(label);
                continue;
            }
            Long mappedContact = item.contactId() == null ? null : contactIds.get(item.contactId());
            if (Objects.equals(mappedContact, WorkspaceImportRun.PENDING)) {
                mappedContact = null;
            }
            SubcontractingDtos.SubcontractorWrite req = new SubcontractingDtos.SubcontractorWrite(mappedContact,
                item.networkMemberId(), item.partnerName(), item.dailyCostHt(), item.fixedCostHt(),
                item.role(), item.notes(), null);
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                SubcontractingDtos.SubcontractorView created = extended.getSubcontracting()
                    .createSubcontractor(freelanceId, mappedProject, req);
                if (item.id() != null) {
                    subcontractorIds.put(item.id(), created.id());
                    subcontractorProjects.put(item.id(), mappedProject);
                }
                existingByKey.put(key, created);
            } else {
                if (item.id() != null) {
                    subcontractorIds.put(item.id(), WorkspaceImportRun.PENDING);
                    subcontractorProjects.put(item.id(), mappedProject);
                }
                existingByKey.put(key, item);
            }
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section subcontractorEntries(List<SubcontractingDtos.EntryView> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.SUBCONTRACTOR_ENTRIES);
        Set<String> existing = extended.getSubcontracting().exportEntries(freelanceId).stream()
            .map(e -> e.subcontractorId() + "|" + e.month() + "|" + e.costHt() + "|" + ImportWorkspaceIndex.name(e.supplierInvoiceRef()))
            .collect(Collectors.toCollection(HashSet::new));
        for (SubcontractingDtos.EntryView item : items) {
            String label = Objects.toString(item.month(), "Entry");
            Long mappedSub = item.subcontractorId() == null ? null : subcontractorIds.get(item.subcontractorId());
            Long mappedProject = item.subcontractorId() == null ? null : subcontractorProjects.get(item.subcontractorId());
            if (mappedSub == null || mappedProject == null) {
                section.invalid(label, "Its subcontractor is not in the file");
                continue;
            }
            String key = keyId(item.subcontractorId(), mappedSub) + "|" + item.month() + "|" + item.costHt() + "|" +
                ImportWorkspaceIndex.name(item.supplierInvoiceRef());
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            SubcontractingDtos.EntryWrite req = new SubcontractingDtos.EntryWrite(item.month(), item.days(),
                item.costHt(), item.supplierInvoiceRef(), item.paidOn(), false, null);
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getSubcontracting().addEntry(freelanceId, mappedProject, mappedSub, req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section missionTransitionPlans(List<MissionTransitionDtos.PlanView> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.MISSION_TRANSITION_PLANS);
        Set<Long> existingProjects = extended.getMissionTransitions().export(freelanceId).stream()
            .map(MissionTransitionDtos.PlanView::projectId).filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
        Set<String> seenKeys = new HashSet<>();
        for (MissionTransitionDtos.PlanView item : items) {
            String label = blank(item.projectRole()) != null ? item.projectRole() : "Transition plan";
            Long mappedProject = item.projectId() == null ? null : projectIds.get(item.projectId());
            if (mappedProject == null) {
                section.invalid(label, "Its opportunity is not in the file");
                continue;
            }
            String key = keyId(item.projectId(), mappedProject);
            if (existingProjects.contains(mappedProject) || seenKeys.contains(key)) {
                section.duplicate(label);
                continue;
            }
            MissionTransitionDtos.PlanUpdate req = new MissionTransitionDtos.PlanUpdate(
                item.scheduledAvailabilityFlipDate(), item.dismissed(), item.stepRenewalDone(),
                item.stepMissionLogDone(), item.stepOutreachDone(), item.stepAvailabilityDone(),
                item.stepAlertsDone(), null);
            if (apply) {
                extended.getMissionTransitions().update(freelanceId, mappedProject, req);
            }
            seenKeys.add(key);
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
