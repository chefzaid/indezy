package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Services backing the extended GDPR workspace import sections (billing, career, CRM relations, templates, searches). */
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

    /** Resolves the authentication user ID owning workspace {@code freelanceId}, when present. */
    Long userIdFor(Long freelanceId) {
        return freelances.findById(freelanceId)
            .map(Freelance::getEmail)
            .flatMap(users::findByEmail)
            .map(User::getId)
            .orElse(null);
    }
}
