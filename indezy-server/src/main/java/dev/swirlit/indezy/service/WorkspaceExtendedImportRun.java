package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.ActivityReportUpdateRequest;
import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.ContactRelationDto;
import dev.swirlit.indezy.dto.ContactRelationRequest;
import dev.swirlit.indezy.dto.EmailTemplateDto;
import dev.swirlit.indezy.dto.PipelineTemplateDto;
import dev.swirlit.indezy.dto.PipelineTemplateStepsRequest;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.dto.SavedOfferSearchDto;
import dev.swirlit.indezy.dto.SavedOfferSearchRequest;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.dto.WorkspaceImportReport.Kind;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Restores the 16 extended GDPR export sections (billing, invoices, quotes, expenses, activity reports, purchase
 * orders, contact interactions, contact relations, career experiences &amp; educations, trainings, CV profiles,
 * testimonials, email templates, pipeline templates, and saved offer searches) idempotently with per-section counts.
 */
final class WorkspaceExtendedImportRun {

    private final Long freelanceId;
    private final ImportExtendedWriters extended;
    private final Validator validator;
    private final boolean apply;
    private final Map<Long, Long> clientIds;
    private final Map<Long, Long> contactIds;
    private final Map<Long, Long> projectIds;

    WorkspaceExtendedImportRun(Long freelanceId, ImportExtendedWriters extended, Validator validator, boolean apply,
                               Map<Long, Long> clientIds, Map<Long, Long> contactIds, Map<Long, Long> projectIds) {
        this.freelanceId = freelanceId;
        this.extended = extended;
        this.validator = validator;
        this.apply = apply;
        this.clientIds = clientIds;
        this.contactIds = contactIds;
        this.projectIds = projectIds;
    }

    List<WorkspaceImportReport.Section> run(WorkspaceImportFile file) {
        if (extended == null) {
            return List.of();
        }
        List<WorkspaceImportReport.Section> sections = new ArrayList<>();
        new WorkspaceBillingImportSections(freelanceId, extended, validator, apply, clientIds, projectIds).run(sections, file);
        sections.add(activityReports(file.activityReports()));
        sections.add(purchaseOrders(file.purchaseOrders()));
        sections.add(contactInteractions(file.contactInteractions()));
        sections.add(contactRelations(file.contactRelations()));
        new WorkspaceCareerImportSections(freelanceId, extended, validator, apply, projectIds).run(sections, file);
        sections.add(emailTemplates(file.emailTemplates()));
        sections.add(pipelineTemplates(file.pipelineTemplates()));
        sections.add(offerSearches(file.offerSearches()));
        new WorkspaceWaveImportSections(freelanceId, extended, validator, apply, contactIds, projectIds).run(sections, file);
        return sections;
    }

    private WorkspaceImportReport.Section activityReports(List<ActivityReportDto> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.ACTIVITY_REPORTS);
        Set<String> existing = extended.getActivityReports().findByFreelanceId(freelanceId).stream()
            .map(r -> r.getProjectId() + "|" + r.getYear() + "|" + r.getMonth())
            .collect(Collectors.toCollection(HashSet::new));
        for (ActivityReportDto report : items) {
            String label = report.getYear() + "-" + String.format("%02d", Math.max(1, report.getMonth()));
            Long mappedProject = report.getProjectId() == null ? null : projectIds.get(report.getProjectId());
            if (mappedProject == null) {
                section.invalid(label, "Its opportunity is not in the file");
                continue;
            }
            if (report.getYear() < 2000 || report.getYear() > 2100 || report.getMonth() < 1 || report.getMonth() > 12) {
                section.invalid(label, "Invalid month");
                continue;
            }
            String key = keyId(report.getProjectId(), mappedProject) + "|" + report.getYear() + "|" + report.getMonth();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            ActivityReportUpdateRequest req = new ActivityReportUpdateRequest();
            req.setComment(report.getComment());
            req.setDays(report.getDays() == null ? List.of() : report.getDays());
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getActivityReports().saveReport(mappedProject, YearMonth.of(report.getYear(), report.getMonth()), req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section purchaseOrders(List<PurchaseOrderDtos.Order> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.PURCHASE_ORDERS);
        Set<String> existing = extended.getPurchaseOrders().export(freelanceId).stream()
            .map(po -> po.projectId() + "|" + ImportWorkspaceIndex.name(po.number()))
            .collect(Collectors.toCollection(HashSet::new));
        for (PurchaseOrderDtos.Order po : items) {
            String label = Objects.toString(po.number(), "PO");
            Long mappedProject = po.projectId() == null ? null : projectIds.get(po.projectId());
            if (mappedProject == null) {
                section.invalid(label, "Its opportunity is not in the file");
                continue;
            }
            String key = keyId(po.projectId(), mappedProject) + "|" + ImportWorkspaceIndex.name(po.number());
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            PurchaseOrderDtos.Write write = new PurchaseOrderDtos.Write(null, po.number(), po.periodStart(), po.periodEnd(),
                po.dayCeiling(), po.amountCeiling(), po.notes());
            String err = violations(write);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                PurchaseOrderDtos.Order created = extended.getPurchaseOrders().create(freelanceId, mappedProject, write);
                for (PurchaseOrderDtos.Amendment amend : po.amendments()) {
                    PurchaseOrderDtos.Write amendWrite = new PurchaseOrderDtos.Write(created.id(), amend.number(),
                        null, amend.periodEnd(), amend.dayCeiling(), amend.amountCeiling(), amend.notes());
                    if (violations(amendWrite).isEmpty()) {
                        extended.getPurchaseOrders().create(freelanceId, mappedProject, amendWrite);
                    }
                }
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section contactInteractions(List<ContactInteractionDto> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.CONTACT_INTERACTIONS);
        Set<String> existing = extended.getContactInteractions().export(freelanceId).stream()
            .map(i -> interactionKey(String.valueOf(i.contactId()), i)).collect(Collectors.toCollection(HashSet::new));
        for (ContactInteractionDto item : items) {
            String label = Objects.toString(item.occurredOn(), "") + " " + Objects.toString(item.channel(), "");
            Long mappedContact = item.contactId() == null ? null : contactIds.get(item.contactId());
            if (mappedContact == null) {
                section.invalid(label, "Its contact is not in the file");
                continue;
            }
            Long mappedProject = item.projectId() == null ? null : projectIds.get(item.projectId());
            ContactInteractionDto dto = new ContactInteractionDto(null, mappedContact, null, item.occurredOn(),
                item.channel(), item.direction(), item.replied(), item.summary(), mappedProject, null, null, null, null, null);
            String key = interactionKey(keyId(item.contactId(), mappedContact), dto);
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            String err = violations(dto);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getContactInteractions().create(mappedContact, dto);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section contactRelations(List<ContactRelationDto> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.CONTACT_RELATIONS);
        Set<String> existing = extended.getContactRelations().export(freelanceId).stream()
            .map(r -> relationKey(String.valueOf(r.contactId()), String.valueOf(r.otherId())))
            .collect(Collectors.toCollection(HashSet::new));
        for (ContactRelationDto rel : items) {
            String label = Objects.toString(rel.otherName(), "Relation");
            Long c1 = rel.contactId() == null ? null : contactIds.get(rel.contactId());
            Long c2 = rel.otherId() == null ? null : contactIds.get(rel.otherId());
            if (c1 == null || c2 == null || rel.contactId().equals(rel.otherId()) ||
                (c1 != WorkspaceImportRun.PENDING && c1.equals(c2))) {
                section.invalid(label, "Its contacts are not in the file");
                continue;
            }
            String key = relationKey(keyId(rel.contactId(), c1), keyId(rel.otherId(), c2));
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            ContactRelationRequest req = new ContactRelationRequest(c2, rel.note());
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getContactRelations().link(c1, req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section emailTemplates(List<EmailTemplateDto> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.EMAIL_TEMPLATES);
        Set<String> existing = extended.getEmailTemplates().list(freelanceId).stream()
            .map(t -> ImportWorkspaceIndex.name(t.name())).collect(Collectors.toCollection(HashSet::new));
        for (EmailTemplateDto template : items) {
            String label = Objects.toString(template.name(), "Template");
            String key = ImportWorkspaceIndex.name(template.name());
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            EmailTemplateDto clean = new EmailTemplateDto(null, template.name(), template.subject(), template.body());
            String err = violations(clean);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getEmailTemplates().create(freelanceId, clean);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section pipelineTemplates(List<PipelineTemplateDto> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.PIPELINE_TEMPLATES);
        Set<String> existing = extended.getPipelineTemplates().list(freelanceId).stream()
            .map(t -> ImportWorkspaceIndex.name(t.name())).collect(Collectors.toCollection(HashSet::new));
        for (PipelineTemplateDto template : items) {
            String label = Objects.toString(template.name(), "Pipeline");
            String key = ImportWorkspaceIndex.name(template.name());
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            List<PipelineTemplateStepsRequest.Step> steps = template.steps().stream()
                .map(s -> new PipelineTemplateStepsRequest.Step(s.title(), s.checklist())).toList();
            PipelineTemplateStepsRequest req = new PipelineTemplateStepsRequest(template.name(), freelanceId, steps);
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getPipelineTemplates().createFromSteps(freelanceId, req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section offerSearches(List<SavedOfferSearchDto> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.OFFER_SEARCHES);
        Set<String> existing = extended.getOfferSearches().export(freelanceId).stream()
            .map(s -> ImportWorkspaceIndex.name(s.getName())).collect(Collectors.toCollection(HashSet::new));
        for (SavedOfferSearchDto search : items) {
            String label = Objects.toString(search.getName(), "Search");
            String key = ImportWorkspaceIndex.name(search.getName());
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            SavedOfferSearchRequest req = new SavedOfferSearchRequest(search.getName(), search.getFilters());
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getOfferSearches().create(freelanceId, req);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private static String keyId(Long fileId, Long mappedId) {
        return mappedId == WorkspaceImportRun.PENDING ? "new:" + fileId : String.valueOf(mappedId);
    }

    private static String interactionKey(String contactKey, ContactInteractionDto item) {
        return contactKey + "|" + item.occurredOn() + "|" + item.channel() + "|" + item.direction() + "|" +
            ImportWorkspaceIndex.name(item.summary());
    }

    private static String relationKey(String a, String b) {
        return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
    }

    private <T> String violations(T item) {
        Set<ConstraintViolation<T>> found = validator.validate(item);
        return found.stream().map(v -> v.getMessage()).sorted().collect(Collectors.joining(", "));
    }
}
