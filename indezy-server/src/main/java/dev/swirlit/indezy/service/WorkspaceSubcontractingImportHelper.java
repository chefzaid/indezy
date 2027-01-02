package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.MissionLogDtos;
import dev.swirlit.indezy.dto.MissionTransitionDtos;
import dev.swirlit.indezy.dto.SubcontractingDtos;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.dto.WorkspaceImportReport.Kind;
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
 * Restores Mission Ops sections from a GDPR workspace export: mission log entries, project subcontractors,
 * subcontractor monthly entries, and mission transition playbooks.
 */
final class WorkspaceSubcontractingImportHelper {

    private final Long freelanceId;
    private final ImportExtendedWriters extended;
    private final Validator validator;
    private final boolean apply;
    private final Map<Long, Long> contactIds;
    private final Map<Long, Long> projectIds;
    private final Map<Long, Long> subcontractorIds = new HashMap<>();
    private final Map<Long, Long> subcontractorProjects = new HashMap<>();

    WorkspaceSubcontractingImportHelper(Long freelanceId, ImportExtendedWriters extended, Validator validator,
                                        boolean apply, Map<Long, Long> contactIds, Map<Long, Long> projectIds) {
        this.freelanceId = freelanceId;
        this.extended = extended;
        this.validator = validator;
        this.apply = apply;
        this.contactIds = contactIds;
        this.projectIds = projectIds;
    }

    WorkspaceImportReport.Section missionLogEntries(List<MissionLogDtos.EntryView> items) {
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

    WorkspaceImportReport.Section projectSubcontractors(List<SubcontractingDtos.SubcontractorView> items) {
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

    WorkspaceImportReport.Section subcontractorEntries(List<SubcontractingDtos.EntryView> items) {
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

    WorkspaceImportReport.Section missionTransitionPlans(List<MissionTransitionDtos.PlanView> items) {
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
