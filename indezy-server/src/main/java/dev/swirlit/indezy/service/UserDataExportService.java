package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.ChatAiService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Assembles a full GDPR (droit à la portabilité) export of a user's account: their profile plus
 * every project, client, contact, source, activity report and job offer they acted on, serialised as pretty-printed JSON. Reuses
 * the existing DTO-returning services so the export stays in sync with the rest of the API.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class UserDataExportService {

    private final UserService userService;
    private final ProjectService projectService;
    private final ClientService clientService;
    private final ContactService contactService;
    private final ContactInteractionService contactInteractionService;
    private final ContactRelationService contactRelationService;
    private final ProspectionCampaignService prospectionCampaignService;
    private final ContactEmailScheduleService contactEmailScheduleService;
    private final SourceService sourceService;
    private final ActivityReportService activityReportService;
    private final OfferStateService offerStateService;
    private final SavedOfferSearchService savedOfferSearchService;
    private final OfferSearchSuggestionService offerSearchSuggestionService;
    private final OfferSiteHealthService offerSiteHealthService;
    private final OfferPublisherBlockService offerPublisherBlockService;
    private final PipelineTemplateService pipelineTemplateService;
    private final ProjectAttachmentService projectAttachmentService;
    private final EmailTemplateService emailTemplateService;
    private final ProjectNoteService projectNoteService;
    private final ChatAiService chatAiService;
    private final SeasonService seasonService;
    private final FreelanceService freelanceService;
    private final PublicProfileService publicProfileService;
    private final AccountSessionService accountSessionService;
    private final AccountEventService accountEventService;
    private final BillingIdentityService billingIdentityService;
    private final InvoiceService invoiceService;
    private final QuoteService quoteService;
    private final ExpenseService expenseService;
    private final NetworkService networkService;
    private final NetworkPostService networkPostService;
    private final NetworkConversationService networkConversationService;
    private final PurchaseOrderService purchaseOrderService;
    private final ComplianceDocumentService complianceDocumentService;
    private final CompliancePackService compliancePackService;
    private final TrainingService trainingService;
    private final CareerService careerService;
    private final ProfileCvService profileCvService;
    private final CvProfileService cvProfileService;
    private final ProjectReferralService projectReferralService;
    private final NetworkReviewService networkReviewService;
    private final NetworkDraftService networkDraftService;
    private final ApiTokenService apiTokenService;
    private final WebhookService webhookService;
    private final CvShareService cvShareService;
    private final NetworkDataExport networkDataExport;
    private final AiDataExport aiDataExport;
    private final CvVersionService cvVersionService;
    private final TestimonialService testimonialService;
    private final BookingService bookingService;
    private final SupportService supportService;
    private final JsonMapper jsonMapper;
    private dev.swirlit.indezy.simulator.SimulatorScenarioService simulatorScenarioService;
    private MissionPortalService missionPortalService;
    private MissionLogService missionLogService;
    private RecurringExpenseService recurringExpenseService;
    private ForfaitTrackingService forfaitTrackingService;
    private SubcontractingService subcontractingService;
    private ProspectionSequenceService prospectionSequenceService;
    private MissionTransitionService missionTransitionService;
    private UnavailabilityService unavailabilityService;
    private ExternalBenchmarksService externalBenchmarksService;
    private dev.swirlit.indezy.repository.PushSubscriptionRepository pushSubscriptions;
    private dev.swirlit.indezy.repository.AiUsageRepository aiUsage;
    private dev.swirlit.indezy.repository.DocumentTemplateRepository documentTemplates;
    private dev.swirlit.indezy.repository.DocumentLogoRepository documentLogos;
    private dev.swirlit.indezy.repository.DocumentFontFileRepository documentFonts;
    private dev.swirlit.indezy.repository.DocumentLetterheadRepository documentLetterheads;
    private dev.swirlit.indezy.repository.DocumentTermsFileRepository documentTermsFiles;
    private dev.swirlit.indezy.repository.NetworkNotificationRepository networkNotifications;

    @Autowired(required = false)
    void setSimulatorScenarioService(dev.swirlit.indezy.simulator.SimulatorScenarioService service) {
        this.simulatorScenarioService = service;
    }

    @Autowired(required = false)
    void setMissionPortalService(MissionPortalService service) {
        this.missionPortalService = service;
    }

    @Autowired(required = false)
    void setMissionLogService(MissionLogService service) {
        this.missionLogService = service;
    }

    @Autowired(required = false)
    void setRecurringExpenseService(RecurringExpenseService service) {
        this.recurringExpenseService = service;
    }

    @Autowired(required = false)
    void setForfaitTrackingService(ForfaitTrackingService service) {
        this.forfaitTrackingService = service;
    }

    @Autowired(required = false)
    void setSubcontractingService(SubcontractingService service) {
        this.subcontractingService = service;
    }

    @Autowired(required = false)
    void setProspectionSequenceService(ProspectionSequenceService service) {
        this.prospectionSequenceService = service;
    }

    @Autowired(required = false)
    void setMissionTransitionService(MissionTransitionService service) {
        this.missionTransitionService = service;
    }

    @Autowired(required = false)
    void setUnavailabilityService(UnavailabilityService service) {
        this.unavailabilityService = service;
    }

    @Autowired(required = false)
    void setExternalBenchmarksService(ExternalBenchmarksService service) {
        this.externalBenchmarksService = service;
    }

    @Autowired(required = false)
    void setExtraExportRepositories(dev.swirlit.indezy.repository.PushSubscriptionRepository pushRepo,
                                    dev.swirlit.indezy.repository.AiUsageRepository aiUsageRepo,
                                    dev.swirlit.indezy.repository.DocumentTemplateRepository templateRepo) {
        this.pushSubscriptions = pushRepo;
        this.aiUsage = aiUsageRepo;
        this.documentTemplates = templateRepo;
    }

    private Transactions transactions = Transactions.inline();

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        if (transactions != null) {
            this.transactions = transactions;
        }
    }

    @Autowired(required = false)
    void setBrandingAndNotificationRepositories(dev.swirlit.indezy.repository.DocumentLogoRepository logoRepo,
                                                dev.swirlit.indezy.repository.DocumentFontFileRepository fontRepo,
                                                dev.swirlit.indezy.repository.DocumentLetterheadRepository letterheadRepo,
                                                dev.swirlit.indezy.repository.DocumentTermsFileRepository termsRepo,
                                                dev.swirlit.indezy.repository.NetworkNotificationRepository notificationRepo) {
        this.documentLogos = logoRepo;
        this.documentFonts = fontRepo;
        this.documentLetterheads = letterheadRepo;
        this.documentTermsFiles = termsRepo;
        this.networkNotifications = notificationRepo;
    }

    /** The profile of account {@code userId} and the records of its workspace {@code freelanceId}. */
    public byte[] exportUserData(Long userId, Long freelanceId) {
        log.debug("Exporting account data for user ID: {}", userId);

        Map<String, Object> export = transactions.read(() -> {
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("profile", userService.getUserProfile(userId));
            snapshot.put("preferences", userService.getUserPreferences(userId));
            snapshot.put("notificationSettings", userService.getNotificationSettings(userId));
            snapshot.put("publicProfile", publicProfileService.settings(userId));
            snapshot.put("networkMembership", networkService.membership(userId));
            snapshot.put("networkPosts", networkPostService.export(userId));
            snapshot.put("networkActivity", networkPostService.activity(userId));
            snapshot.put("networkMessagesSent", networkConversationService.export(userId));
            snapshot.put("networkReviews", networkReviewService.export(userId));
            snapshot.put("networkDrafts", networkDraftService.export(userId));
            snapshot.put("networkOtherActivity", networkDataExport.export(userId));
            exportNetworkNotifications(userId, snapshot);
            if (freelanceId != null) {
                exportWorkspaceData(freelanceId, snapshot);
            }
            exportAccountMetadata(userId, snapshot);
            return snapshot;
        });

        try {
            // Dates are ISO-8601 text, Jackson 3's default; each record's properties keep their declaration order, as
            // files exported before Jackson 3 have them, where Jackson 3 sorts them by name.
            return jsonMapper.rebuild().disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY).build()
                .writerWithDefaultPrettyPrinter()
                .writeValueAsBytes(export);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize user data export", e);
        }
    }

    private void exportWorkspaceData(Long freelanceId, Map<String, Object> export) {
        // Employment status, notice period, reversion and tax rates: the workspace's own record.
        export.put("freelance", freelanceService.findById(freelanceId));
        export.put("billing", billingIdentityService.get(freelanceId));
        export.put("invoices", invoiceService.list(freelanceId));
        export.put("quotes", quoteService.list(freelanceId));
        export.put("expenses", expenseService.list(freelanceId, null));
        export.put("projects", projectService.findByFreelanceId(freelanceId));
        export.put("projectNotes", projectNoteService.export(freelanceId));
        export.put("projectReferrals", projectReferralService.summary(freelanceId).referrals());
        export.put("aiConversations", chatAiService.export(freelanceId));
        export.put("seasons", seasonService.findByFreelanceId(freelanceId));
        export.put("clients", clientService.findByFreelanceId(freelanceId));
        export.put("contacts", contactService.findByFreelanceId(freelanceId));
        export.put("contactInteractions", contactInteractionService.export(freelanceId));
        export.put("contactRelations", contactRelationService.export(freelanceId));
        export.put("prospectionCampaigns", prospectionCampaignService.export(freelanceId));
        export.put("scheduledEmails", contactEmailScheduleService.export(freelanceId));
        export.put("sources", sourceService.findByFreelanceId(freelanceId));
        export.put("activityReports", activityReportService.findByFreelanceId(freelanceId));
        export.put("purchaseOrders", purchaseOrderService.export(freelanceId));
        export.put("complianceDocuments", complianceDocumentService.list(freelanceId));
        export.put("trainings", trainingService.list(freelanceId));
        export.put("experiences", careerService.experiences(freelanceId));
        export.put("educations", careerService.educations(freelanceId));
        profileCvService.info(freelanceId).ifPresent(cv -> export.put("cv", cv));
        export.put("cvProfiles", cvProfileService.list(freelanceId));
        export.put("cvProfileRevisions", cvProfileService.exportHistory(freelanceId));
        export.put("cvVersions", cvVersionService.export(freelanceId));
        export.put("testimonials", testimonialService.list(freelanceId));
        export.put("compliancePacks", compliancePackService.list(freelanceId));
        export.put("bookingPage", bookingService.page(freelanceId));
        export.put("bookings", bookingService.export(freelanceId));
        export.put("jobOffers", offerStateService.export(freelanceId));
        export.put("offerSearches", savedOfferSearchService.export(freelanceId));
        export.put("dismissedOfferSearchSuggestions", offerSearchSuggestionService.export(freelanceId));
        export.put("excludedOfferSites", offerSiteHealthService.excludedSites(freelanceId));
        export.put("offerSiteVisits", offerSiteHealthService.visits(freelanceId));
        export.put("blockedOfferPublishers", offerPublisherBlockService.list(freelanceId));
        export.put("pipelineTemplates", pipelineTemplateService.list(freelanceId));
        // The files themselves are downloaded from their opportunity's page.
        export.put("projectAttachments", projectAttachmentService.export(freelanceId));
        export.put("emailTemplates", emailTemplateService.list(freelanceId));
        export.put("webhooks", webhookService.list(freelanceId));
        export.put("webhookDeliveries", webhookService.exportDeliveries(freelanceId));
        export.put("cvShares", cvShareService.list(freelanceId));
        export.put("ai", aiDataExport.export(freelanceId));
        var simulatorService = this.simulatorScenarioService;
        if (simulatorService != null) {
            export.put("simulationScenarios", simulatorService.list(freelanceId));
        }
        var portalService = this.missionPortalService;
        if (portalService != null) {
            export.put("missionPortalLinks", portalService.export(freelanceId));
        }
        var logService = this.missionLogService;
        if (logService != null) {
            export.put("missionLogEntries", logService.export(freelanceId));
        }
        var recService = this.recurringExpenseService;
        if (recService != null) {
            export.put("recurringExpenses", recService.listRecurring(freelanceId));
            export.put("forwardedExpenseDrafts", recService.exportForwarded(freelanceId));
        }
        var forfaitService = this.forfaitTrackingService;
        if (forfaitService != null) {
            export.put("projectMilestones", forfaitService.exportMilestones(freelanceId));
            export.put("projectTimeEntries", forfaitService.exportTimeEntries(freelanceId));
        }
        var subService = this.subcontractingService;
        if (subService != null) {
            export.put("projectSubcontractors", subService.exportSubcontractors(freelanceId));
            export.put("subcontractorEntries", subService.exportEntries(freelanceId));
        }
        var seqService = this.prospectionSequenceService;
        if (seqService != null) {
            export.put("prospectionSequences", seqService.list(freelanceId));
        }
        var transitionService = this.missionTransitionService;
        if (transitionService != null) {
            export.put("missionTransitionPlans", transitionService.export(freelanceId));
        }
        var unavailService = this.unavailabilityService;
        if (unavailService != null) {
            export.put("unavailabilityPeriods", unavailService.list(freelanceId));
        }
        var extBenchService = this.externalBenchmarksService;
        if (extBenchService != null) {
            export.put("externalCompanySnapshots", extBenchService.exportForWorkspace(freelanceId));
        }
        exportDocumentSummaries(freelanceId, export);
    }

    private void exportDocumentSummaries(Long freelanceId, Map<String, Object> export) {
        var templatesRepo = this.documentTemplates;
        if (templatesRepo != null) {
            export.put("documentTemplates", templatesRepo.findSummariesByFreelanceId(freelanceId).stream()
                .map(row -> orderedMap("id", row[0], "kind", row[1], "fileName", row[2], "createdAt", row[3]))
                .toList());
        }
        Map<String, Object> branding = new LinkedHashMap<>();
        var logoRepo = this.documentLogos;
        if (logoRepo != null) {
            branding.put("logos", logoRepo.findSummariesByFreelanceId(freelanceId).stream()
                .map(row -> orderedMap("id", row[0], "contentType", row[1], "width", row[2], "height", row[3], "createdAt", row[4]))
                .toList());
        }
        var fontRepo = this.documentFonts;
        if (fontRepo != null) {
            branding.put("fonts", fontRepo.findSummariesByFreelanceId(freelanceId).stream()
                .map(row -> orderedMap("id", row[0], "family", row[1], "createdAt", row[2]))
                .toList());
        }
        var letterheadRepo = this.documentLetterheads;
        if (letterheadRepo != null) {
            branding.put("letterheads", letterheadRepo.findSummariesByFreelanceId(freelanceId).stream()
                .map(row -> orderedMap("id", row[0], "fileName", row[1], "pages", row[2], "createdAt", row[3]))
                .toList());
        }
        var termsRepo = this.documentTermsFiles;
        if (termsRepo != null) {
            branding.put("termsFiles", termsRepo.findSummariesByFreelanceId(freelanceId).stream()
                .map(row -> orderedMap("id", row[0], "fileName", row[1], "pages", row[2], "createdAt", row[3]))
                .toList());
        }
        if (!branding.isEmpty()) {
            export.put("brandingFiles", branding);
        }
    }

    private void exportNetworkNotifications(Long userId, Map<String, Object> export) {
        var notifRepo = this.networkNotifications;
        if (notifRepo != null) {
            List<Map<String, Object>> items = notifRepo
                .findByRecipientIdOrderByCreatedAtDescIdDesc(userId, Pageable.unpaged()).stream()
                .map(n -> orderedMap("id", n.getId(), "type", n.getType(), "postId", n.getPostId(),
                    "communityId", n.getCommunityId(), "meetupId", n.getMeetupId(), "ideaId", n.getIdeaId(),
                    "read", n.isRead(), "createdAt", n.getCreatedAt()))
                .toList();
            export.put("networkNotifications", items);
        }
    }

    private void exportAccountMetadata(Long userId, Map<String, Object> export) {
        export.put("sessions", accountSessionService.export(userId));
        // Their secrets are not: shown once, when each was made.
        export.put("apiTokens", apiTokenService.list(userId));
        export.put("accountActivity", accountEventService.export(userId));
        export.put("supportRequests", supportService.exportForUser(userId));
        var pushRepo = this.pushSubscriptions;
        if (pushRepo != null) {
            export.put("pushSubscriptions", pushRepo.findByUserId(userId).stream()
                .map(s -> orderedMap("id", s.getId(), "endpoint", s.getEndpoint(), "createdAt", s.getCreatedAt()))
                .toList());
        }
        var usageRepo = this.aiUsage;
        if (usageRepo != null) {
            export.put("aiUsage", usageRepo.findByUserIdOrderByMonthDescFeatureAsc(userId).stream()
                .map(u -> orderedMap("month", u.getMonth(), "feature", u.getFeature(), "ownKey", u.isOwnKey(),
                    "requests", u.getRequests(), "inputTokens", u.getInputTokens(), "outputTokens", u.getOutputTokens()))
                .toList());
        }
    }

    private static Map<String, Object> orderedMap(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }
}
