package dev.swirlit.indezy.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.swirlit.indezy.simulator.SimulatorDtos;

import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * The sections of an Indezy account export that an import brings into a workspace.
 * Unrecognized sections are ignored so older or newer exports still import cleanly.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WorkspaceImportFile(
    List<SourceDto> sources,
    List<ClientDto> clients,
    List<ContactDto> contacts,
    List<SeasonDto> seasons,
    List<ProjectDto> projects,
    List<ProjectNoteDto> projectNotes,
    BillingIdentityDto billing,
    List<InvoiceDtos.Invoice> invoices,
    List<QuoteDtos.Quote> quotes,
    List<ExpenseDtos.Expense> expenses,
    List<ActivityReportDto> activityReports,
    List<PurchaseOrderDtos.Order> purchaseOrders,
    List<ContactInteractionDto> contactInteractions,
    List<ContactRelationDto> contactRelations,
    List<CareerDtos.Experience> experiences,
    List<CareerDtos.Education> educations,
    List<TrainingDtos.Training> trainings,
    List<CvProfileDtos.Profile> cvProfiles,
    List<TestimonialDtos.Testimonial> testimonials,
    List<EmailTemplateDto> emailTemplates,
    List<PipelineTemplateDto> pipelineTemplates,
    List<SavedOfferSearchDto> offerSearches,
    List<SimulatorDtos.ScenarioDto> simulationScenarios,
    List<RecurringExpenseDtos.RecurringView> recurringExpenses,
    List<UnavailabilityDtos.PeriodView> unavailabilityPeriods,
    List<ProjectReferralDtos.View> projectReferrals,
    List<ForfaitTrackingDtos.MilestoneView> projectMilestones,
    List<ForfaitTrackingDtos.TimeEntryView> projectTimeEntries,
    List<MissionLogDtos.EntryView> missionLogEntries,
    List<SubcontractingDtos.SubcontractorView> projectSubcontractors,
    List<SubcontractingDtos.EntryView> subcontractorEntries,
    List<MissionTransitionDtos.PlanView> missionTransitionPlans) {

    public WorkspaceImportFile {
        sources = List.copyOf(present(sources));
        clients = List.copyOf(present(clients));
        contacts = List.copyOf(present(contacts));
        seasons = List.copyOf(present(seasons));
        projects = List.copyOf(present(projects));
        projectNotes = List.copyOf(present(projectNotes));
        invoices = List.copyOf(present(invoices));
        quotes = List.copyOf(present(quotes));
        expenses = List.copyOf(present(expenses));
        activityReports = List.copyOf(present(activityReports));
        purchaseOrders = List.copyOf(present(purchaseOrders));
        contactInteractions = List.copyOf(present(contactInteractions));
        contactRelations = List.copyOf(present(contactRelations));
        experiences = List.copyOf(present(experiences));
        educations = List.copyOf(present(educations));
        trainings = List.copyOf(present(trainings));
        cvProfiles = List.copyOf(present(cvProfiles));
        testimonials = List.copyOf(present(testimonials));
        emailTemplates = List.copyOf(present(emailTemplates));
        pipelineTemplates = List.copyOf(present(pipelineTemplates));
        offerSearches = List.copyOf(present(offerSearches));
        simulationScenarios = List.copyOf(present(simulationScenarios));
        recurringExpenses = List.copyOf(present(recurringExpenses));
        unavailabilityPeriods = List.copyOf(present(unavailabilityPeriods));
        projectReferrals = List.copyOf(present(projectReferrals));
        projectMilestones = List.copyOf(present(projectMilestones));
        projectTimeEntries = List.copyOf(present(projectTimeEntries));
        missionLogEntries = List.copyOf(present(missionLogEntries));
        projectSubcontractors = List.copyOf(present(projectSubcontractors));
        subcontractorEntries = List.copyOf(present(subcontractorEntries));
        missionTransitionPlans = List.copyOf(present(missionTransitionPlans));
    }

    /** Whether the billing identity object in the file carries any non-blank settings to restore. */
    public boolean hasBillingData() {
        if (billing == null) {
            return false;
        }
        return Stream.of(billing.legalName(), billing.siret(), billing.vatNumber(), billing.address(),
                billing.iban(), billing.bic(), billing.registration(), billing.invoicePrefix(), billing.quoteTerms())
            .anyMatch(value -> value != null && !value.isBlank());
    }

    /** Whether the file holds none of the sections an import reads. */
    public boolean isEmpty() {
        return sources.isEmpty() && clients.isEmpty() && contacts.isEmpty() && seasons.isEmpty() && projects.isEmpty() &&
            projectNotes.isEmpty() && !hasBillingData() && invoices.isEmpty() && quotes.isEmpty() && expenses.isEmpty() &&
            activityReports.isEmpty() && purchaseOrders.isEmpty() && contactInteractions.isEmpty() &&
            contactRelations.isEmpty() && experiences.isEmpty() && educations.isEmpty() && trainings.isEmpty() &&
            cvProfiles.isEmpty() && testimonials.isEmpty() && emailTemplates.isEmpty() && pipelineTemplates.isEmpty() &&
            offerSearches.isEmpty() && simulationScenarios.isEmpty() && recurringExpenses.isEmpty() &&
            unavailabilityPeriods.isEmpty() && projectReferrals.isEmpty() && projectMilestones.isEmpty() &&
            projectTimeEntries.isEmpty() && missionLogEntries.isEmpty() && projectSubcontractors.isEmpty() &&
            subcontractorEntries.isEmpty() && missionTransitionPlans.isEmpty();
    }

    /** The section's records, a missing section and null entries aside. */
    private static <T> List<T> present(List<T> items) {
        return items == null ? List.of() : items.stream().filter(Objects::nonNull).toList();
    }
}
