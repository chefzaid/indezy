package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.simulator.SimulatorScenarioService;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Services backing the extended GDPR workspace import sections (billing, career, CRM relations, templates, searches, Wave 1-5). */
@Component
@RequiredArgsConstructor
@Getter
class ImportExtendedWriters {

    private final BillingIdentityService billing;
    private final InvoiceService invoices;
    private final QuoteService quotes;
    private final ExpenseService expenses;
    private final ActivityReportService activityReports;
    private final PurchaseOrderService purchaseOrders;
    private final ContactInteractionService contactInteractions;
    private final ContactRelationService contactRelations;
    private final CareerService career;
    private final TrainingService trainings;
    private final CvProfileService cvProfiles;
    private final TestimonialService testimonials;
    private final EmailTemplateService emailTemplates;
    private final PipelineTemplateService pipelineTemplates;
    private final SavedOfferSearchService offerSearches;
    private final FreelanceRepository freelances;
    private final UserRepository users;
    private SimulatorScenarioService simulatorScenarios;
    private RecurringExpenseService recurringExpenses;
    private UnavailabilityService unavailability;
    private ProjectReferralService projectReferrals;
    private ForfaitTrackingService forfaitTracking;
    private MissionLogService missionLogs;
    private SubcontractingService subcontracting;
    private MissionTransitionService missionTransitions;

    @Autowired(required = false)
    void setSimulatorScenarios(SimulatorScenarioService simulatorScenarios) {
        this.simulatorScenarios = simulatorScenarios;
    }

    @Autowired(required = false)
    void setRecurringExpenses(RecurringExpenseService recurringExpenses) {
        this.recurringExpenses = recurringExpenses;
    }

    @Autowired(required = false)
    void setUnavailability(UnavailabilityService unavailability) {
        this.unavailability = unavailability;
    }

    @Autowired(required = false)
    void setProjectReferrals(ProjectReferralService projectReferrals) {
        this.projectReferrals = projectReferrals;
    }

    @Autowired(required = false)
    void setForfaitTracking(ForfaitTrackingService forfaitTracking) {
        this.forfaitTracking = forfaitTracking;
    }

    @Autowired(required = false)
    void setMissionLogs(MissionLogService missionLogs) {
        this.missionLogs = missionLogs;
    }

    @Autowired(required = false)
    void setSubcontracting(SubcontractingService subcontracting) {
        this.subcontracting = subcontracting;
    }

    @Autowired(required = false)
    void setMissionTransitions(MissionTransitionService missionTransitions) {
        this.missionTransitions = missionTransitions;
    }

    /** Resolves the authentication user ID owning workspace {@code freelanceId}, when present. */
    Long userIdFor(Long freelanceId) {
        return freelances.findById(freelanceId)
            .map(Freelance::getEmail)
            .flatMap(users::findByEmail)
            .map(User::getId)
            .orElse(null);
    }
}
