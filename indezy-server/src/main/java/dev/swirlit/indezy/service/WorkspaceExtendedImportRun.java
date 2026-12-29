package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.ActivityReportUpdateRequest;
import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.ContactRelationDto;
import dev.swirlit.indezy.dto.ContactRelationRequest;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.EmailTemplateDto;
import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.dto.MissionLogDtos;
import dev.swirlit.indezy.dto.PipelineTemplateDto;
import dev.swirlit.indezy.dto.PipelineTemplateStepsRequest;
import dev.swirlit.indezy.dto.ProjectReferralDtos;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.dto.QuoteDtos;
import dev.swirlit.indezy.dto.RecurringExpenseDtos;
import dev.swirlit.indezy.dto.SavedOfferSearchDto;
import dev.swirlit.indezy.dto.SavedOfferSearchRequest;
import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.dto.TrainingDtos;
import dev.swirlit.indezy.dto.UnavailabilityDtos;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.dto.WorkspaceImportReport.Kind;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos;
import dev.swirlit.indezy.util.BillingText;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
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
    private final Map<Long, Long> experienceIds = new HashMap<>();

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
        sections.add(billing(file));
        sections.add(invoices(file.invoices()));
        sections.add(quotes(file.quotes()));
        sections.add(expenses(file.expenses()));
        sections.add(activityReports(file.activityReports()));
        sections.add(purchaseOrders(file.purchaseOrders()));
        sections.add(contactInteractions(file.contactInteractions()));
        sections.add(contactRelations(file.contactRelations()));
        sections.add(experiences(file.experiences()));
        sections.add(educations(file.educations()));
        sections.add(trainings(file.trainings()));
        sections.add(cvProfiles(file.cvProfiles()));
        sections.add(testimonials(file.testimonials()));
        sections.add(emailTemplates(file.emailTemplates()));
        sections.add(pipelineTemplates(file.pipelineTemplates()));
        sections.add(offerSearches(file.offerSearches()));
        addWaveSections(sections, file);
        return sections;
    }

    private void addWaveSections(List<WorkspaceImportReport.Section> sections, WorkspaceImportFile file) {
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
    }

    private WorkspaceImportReport.Section billing(WorkspaceImportFile file) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.BILLING);
        if (!file.hasBillingData()) {
            return section.build();
        }
        BillingIdentityDto incoming = file.billing();
        String label = blank(incoming.legalName()) != null ? incoming.legalName() : "Billing identity";
        BillingIdentityDto existing = extended.getBilling().get(freelanceId);
        if (blank(existing.legalName()) != null || blank(existing.siret()) != null) {
            section.duplicate(label);
            return section.build();
        }
        if (blank(incoming.iban()) != null && !BillingText.isIban(incoming.iban())) {
            section.invalid(label, "Invalid IBAN");
            return section.build();
        }
        String err = violations(incoming);
        if (!err.isEmpty()) {
            section.invalid(label, err);
            return section.build();
        }
        if (apply) {
            extended.getBilling().importIdentity(freelanceId, incoming);
        }
        section.add(label);
        return section.build();
    }

    private WorkspaceImportReport.Section invoices(List<InvoiceDtos.Invoice> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.INVOICES);
        Set<String> existing = new HashSet<>();
        for (InvoiceDtos.Invoice current : extended.getInvoices().list(freelanceId)) {
            if (blank(current.number()) != null) {
                existing.add("num:" + current.number().strip());
            }
            existing.add(invoiceStructKey(String.valueOf(current.clientId()), current.periodStart(), current.periodEnd(), current.lines()));
        }
        for (InvoiceDtos.Invoice inv : items) {
            String label = blank(inv.number()) != null ? inv.number() : Objects.toString(inv.clientName(), "Invoice");
            if (inv.kind() == InvoiceKind.CREDIT_NOTE) {
                section.invalid(label, "Credit notes are linked to issued invoices and cannot be imported standalone");
                continue;
            }
            Long mappedClient = inv.clientId() == null ? null : clientIds.get(inv.clientId());
            if (mappedClient == null) {
                section.invalid(label, "Its client is not in the file");
                continue;
            }
            String structKey = invoiceStructKey(keyId(inv.clientId(), mappedClient), inv.periodStart(), inv.periodEnd(), inv.lines());
            boolean dup = (blank(inv.number()) != null && existing.contains("num:" + inv.number().strip())) || existing.contains(structKey);
            if (dup) {
                section.duplicate(label);
                continue;
            }
            Long mappedProject = inv.projectId() == null ? null : projectIds.get(inv.projectId());
            InvoiceDtos.Draft draft = new InvoiceDtos.Draft(mappedClient, mappedProject, inv.periodStart(), inv.periodEnd(),
                inv.language(), inv.notes(), inv.lines(), inv.currency(), inv.exchangeRate(), null, null, inv.vatTreatment());
            String err = violations(draft);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getInvoices().create(freelanceId, draft);
            }
            if (blank(inv.number()) != null) {
                existing.add("num:" + inv.number().strip());
            }
            existing.add(structKey);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section quotes(List<QuoteDtos.Quote> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.QUOTES);
        Set<String> existing = new HashSet<>();
        for (QuoteDtos.Quote current : extended.getQuotes().list(freelanceId)) {
            if (blank(current.number()) != null) {
                existing.add("num:" + current.number().strip());
            }
            existing.add(quoteStructKey(String.valueOf(current.clientId()), current.validityDays(), current.lines()));
        }
        for (QuoteDtos.Quote quote : items) {
            String label = blank(quote.number()) != null ? quote.number() : Objects.toString(quote.clientName(), "Quote");
            Long mappedClient = quote.clientId() == null ? null : clientIds.get(quote.clientId());
            if (mappedClient == null) {
                section.invalid(label, "Its client is not in the file");
                continue;
            }
            String structKey = quoteStructKey(keyId(quote.clientId(), mappedClient), quote.validityDays(), quote.lines());
            boolean dup = (blank(quote.number()) != null && existing.contains("num:" + quote.number().strip())) || existing.contains(structKey);
            if (dup) {
                section.duplicate(label);
                continue;
            }
            Long mappedProject = quote.projectId() == null ? null : projectIds.get(quote.projectId());
            QuoteDtos.Draft draft = new QuoteDtos.Draft(mappedClient, mappedProject, quote.language(),
                quote.validityDays() > 0 ? quote.validityDays() : null, quote.depositPercent(), quote.notes(),
                quote.lines(), null, quote.currency());
            String err = violations(draft);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getQuotes().create(freelanceId, draft);
            }
            if (blank(quote.number()) != null) {
                existing.add("num:" + quote.number().strip());
            }
            existing.add(structKey);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section expenses(List<ExpenseDtos.Expense> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.EXPENSES);
        Set<String> existing = extended.getExpenses().list(freelanceId, null).stream()
            .map(WorkspaceExtendedImportRun::expenseKey).collect(Collectors.toCollection(HashSet::new));
        for (ExpenseDtos.Expense expense : items) {
            String label = blank(expense.label()) != null ? expense.label() :
                (expense.category() + " " + Objects.toString(expense.spentOn(), ""));
            String key = expenseKey(expense);
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            Long mappedProject = expense.projectId() == null ? null : projectIds.get(expense.projectId());
            ExpenseDtos.Draft draft = new ExpenseDtos.Draft(expense.spentOn(), expense.label(), expense.category(),
                expense.amount(), expense.vat(), expense.vatRate(), mappedProject, expense.notes(), null,
                expense.rebillable(), expense.distanceKm(), null);
            String err = violations(draft);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getExpenses().importExpense(freelanceId, draft);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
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

    private WorkspaceImportReport.Section experiences(List<CareerDtos.Experience> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.EXPERIENCES);
        Map<String, Long> existing = new HashMap<>();
        for (CareerDtos.Experience e : extended.getCareer().experiences(freelanceId)) {
            existing.put(ImportWorkspaceIndex.name(e.employer()) + "|" + ImportWorkspaceIndex.name(e.title()) + "|" + e.startsOn(), e.id());
        }
        for (CareerDtos.Experience exp : items) {
            String label = Objects.toString(exp.title(), "") + " · " + Objects.toString(exp.employer(), "");
            String key = ImportWorkspaceIndex.name(exp.employer()) + "|" + ImportWorkspaceIndex.name(exp.title()) + "|" + exp.startsOn();
            if (existing.containsKey(key)) {
                if (exp.id() != null) {
                    experienceIds.put(exp.id(), existing.get(key));
                }
                section.duplicate(label);
                continue;
            }
            CareerDtos.ExperienceDetails details = new CareerDtos.ExperienceDetails(exp.employer(), exp.title(),
                exp.startsOn(), exp.endsOn(), exp.description(), exp.stack(), exp.shownPublicly());
            String err = violations(details);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            Long createdId = WorkspaceImportRun.PENDING;
            if (apply) {
                CareerDtos.Experience created = extended.getCareer().createExperience(freelanceId, details);
                createdId = created.id();
            }
            if (exp.id() != null && createdId != null) {
                experienceIds.put(exp.id(), createdId);
            }
            existing.put(key, createdId);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section educations(List<CareerDtos.Education> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.EDUCATIONS);
        Set<String> existing = extended.getCareer().educations(freelanceId).stream()
            .map(e -> ImportWorkspaceIndex.name(e.school()) + "|" + ImportWorkspaceIndex.name(e.degree()) + "|" + e.endYear())
            .collect(Collectors.toCollection(HashSet::new));
        for (CareerDtos.Education edu : items) {
            String label = Objects.toString(edu.school(), "School");
            String key = ImportWorkspaceIndex.name(edu.school()) + "|" + ImportWorkspaceIndex.name(edu.degree()) + "|" + edu.endYear();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            CareerDtos.EducationDetails details = new CareerDtos.EducationDetails(edu.school(), edu.degree(),
                edu.startYear(), edu.endYear(), edu.shownPublicly());
            String err = violations(details);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getCareer().createEducation(freelanceId, details);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section trainings(List<TrainingDtos.Training> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.TRAININGS);
        Set<String> existing = extended.getTrainings().list(freelanceId).stream()
            .map(t -> ImportWorkspaceIndex.name(t.title()) + "|" + ImportWorkspaceIndex.name(t.provider()) + "|" + t.startsOn())
            .collect(Collectors.toCollection(HashSet::new));
        for (TrainingDtos.Training training : items) {
            String label = Objects.toString(training.title(), "Training");
            String key = ImportWorkspaceIndex.name(training.title()) + "|" + ImportWorkspaceIndex.name(training.provider()) + "|" + training.startsOn();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            TrainingDtos.Details details = new TrainingDtos.Details(training.title(), training.provider(),
                training.startsOn(), training.endsOn(), training.hours(), training.cost(), training.certification(),
                training.certifiedOn(), training.certificationExpiresOn(), training.fund(), training.fundingStatus(),
                training.fundingDeadline(), training.fundedAmount(), training.notes(), null);
            String err = violations(details);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getTrainings().create(freelanceId, details);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section cvProfiles(List<CvProfileDtos.Profile> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.CV_PROFILES);
        List<CvProfileDtos.Profile> current = extended.getCvProfiles().list(freelanceId);
        Set<String> existing = current.stream()
            .map(p -> ImportWorkspaceIndex.name(p.name())).collect(Collectors.toCollection(HashSet::new));
        int activeCount = (int) current.stream().filter(p -> !p.archived()).count();
        boolean hasArchived = items.stream().anyMatch(CvProfileDtos.Profile::archived);
        long incomingActive = items.stream().filter(p -> !p.archived()).count();
        boolean archivedFirst = hasArchived && activeCount < CvProfileService.PROFILES_MAX &&
            activeCount + incomingActive >= CvProfileService.PROFILES_MAX;
        List<Integer> order = new ArrayList<>();
        if (archivedFirst) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).archived()) {
                    order.add(i);
                }
            }
            for (int i = 0; i < items.size(); i++) {
                if (!items.get(i).archived()) {
                    order.add(i);
                }
            }
        } else {
            for (int i = 0; i < items.size(); i++) {
                order.add(i);
            }
        }
        Long userId = extended.userIdFor(freelanceId);
        Long defaultImportedId = null;
        Map<Integer, Long> importedByIndex = new java.util.TreeMap<>();
        for (int index : order) {
            CvProfileDtos.Profile profile = items.get(index);
            String label = Objects.toString(profile.name(), "CV profile");
            if (userId == null) {
                section.invalid(label, "No account found for workspace");
                continue;
            }
            String key = ImportWorkspaceIndex.name(profile.name());
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            if (!profile.archived() && activeCount >= CvProfileService.PROFILES_MAX) {
                section.invalid(label, CvProfileService.LIMIT_REACHED);
                continue;
            }
            List<CvProfileDtos.Item> missions = remapCvItems(profile.missions(), projectIds);
            List<CvProfileDtos.Item> positions = remapCvItems(profile.positions(), experienceIds);
            CvProfileDtos.Details details = new CvProfileDtos.Details(profile.name(), profile.language(), profile.headline(),
                profile.summary(), profile.skills(), missions, positions, profile.style(), profile.accent(), profile.photo(),
                profile.availability(), profile.dailyRate(), null, profile.showEducation(), profile.showCertifications(),
                profile.showLanguages(), profile.showSummary());
            String err = violations(details);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                CvProfileDtos.Profile created;
                if (profile.archived() && activeCount >= CvProfileService.PROFILES_MAX) {
                    created = extended.getCvProfiles().createArchived(userId, freelanceId, details);
                } else {
                    created = extended.getCvProfiles().create(userId, freelanceId, details);
                    if (profile.archived()) {
                        extended.getCvProfiles().archive(freelanceId, created.id(), true);
                    }
                }
                importedByIndex.put(index, created.id());
                if (!profile.archived()) {
                    activeCount++;
                    if (profile.isDefault()) {
                        defaultImportedId = created.id();
                    }
                }
            } else if (!profile.archived()) {
                activeCount++;
            }
            existing.add(key);
            section.add(label);
        }
        List<Long> orderedImportedIds = new ArrayList<>(importedByIndex.values());
        if (apply) {
            if (defaultImportedId != null) {
                extended.getCvProfiles().makeDefault(freelanceId, defaultImportedId);
            }
            if (orderedImportedIds.size() > 1) {
                List<Long> allOrdered = new ArrayList<>();
                current.forEach(p -> allOrdered.add(p.id()));
                allOrdered.addAll(orderedImportedIds);
                extended.getCvProfiles().reorder(freelanceId, allOrdered);
            }
        }
        return section.build();
    }

    private static List<CvProfileDtos.Item> remapCvItems(List<CvProfileDtos.Item> items, Map<Long, Long> idMap) {
        if (items == null) {
            return null;
        }
        List<CvProfileDtos.Item> remapped = new ArrayList<>();
        for (CvProfileDtos.Item item : items) {
            if (item.id() == null) {
                continue;
            }
            Long targetId = idMap.get(item.id());
            if (targetId != null) {
                remapped.add(new CvProfileDtos.Item(targetId, item.text()));
            }
        }
        return remapped;
    }

    private WorkspaceImportReport.Section testimonials(List<TestimonialDtos.Testimonial> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.TESTIMONIALS);
        Set<String> existing = extended.getTestimonials().list(freelanceId).stream()
            .filter(t -> t.authorName() != null && t.text() != null)
            .map(t -> ImportWorkspaceIndex.name(t.authorName()) + "|" + t.text().strip())
            .collect(Collectors.toCollection(HashSet::new));
        for (TestimonialDtos.Testimonial testimonial : items) {
            if (testimonial.status() == TestimonialStatus.REQUESTED || blank(testimonial.authorName()) == null || blank(testimonial.text()) == null) {
                continue;
            }
            String label = testimonial.authorName();
            String key = ImportWorkspaceIndex.name(testimonial.authorName()) + "|" + testimonial.text().strip();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            TestimonialDtos.ImportRequest req = new TestimonialDtos.ImportRequest(testimonial.authorName(),
                testimonial.authorTitle(), testimonial.text());
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                TestimonialDtos.Testimonial saved = extended.getTestimonials().importRecommendation(freelanceId, req);
                if (testimonial.status() == TestimonialStatus.APPROVED) {
                    extended.getTestimonials().setStatus(freelanceId, saved.id(), TestimonialStatus.APPROVED);
                }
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

    private static String keyId(Long fileId, Long mappedId) {
        return mappedId == WorkspaceImportRun.PENDING ? "new:" + fileId : String.valueOf(mappedId);
    }

    private static String invoiceStructKey(String clientKey, java.time.LocalDate periodStart, java.time.LocalDate periodEnd,
                                           List<InvoiceDtos.Line> lines) {
        String lineSig = lines.stream()
            .map(l -> ImportWorkspaceIndex.name(l.description()) + ":" + l.quantity() + ":" + l.unitPrice())
            .collect(Collectors.joining(";"));
        return clientKey + "|" + periodStart + "|" + periodEnd + "|" + lineSig;
    }

    private static String quoteStructKey(String clientKey, int validityDays, List<InvoiceDtos.Line> lines) {
        String lineSig = lines.stream()
            .map(l -> ImportWorkspaceIndex.name(l.description()) + ":" + l.quantity() + ":" + l.unitPrice())
            .collect(Collectors.joining(";"));
        return clientKey + "|" + validityDays + "|" + lineSig;
    }

    private static String expenseKey(ExpenseDtos.Expense expense) {
        return expense.spentOn() + "|" + expense.category() + "|" + expense.amount() + "|" + ImportWorkspaceIndex.name(expense.label());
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

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
