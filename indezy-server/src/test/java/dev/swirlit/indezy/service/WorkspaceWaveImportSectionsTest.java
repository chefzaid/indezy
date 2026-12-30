package dev.swirlit.indezy.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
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
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.simulator.SimulatorDtos;
import dev.swirlit.indezy.simulator.SimulatorScenarioService;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkspaceWaveImportSectionsTest {

    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());

    @Mock private BillingIdentityService billing;
    @Mock private InvoiceService invoices;
    @Mock private QuoteService quotes;
    @Mock private ExpenseService expenses;
    @Mock private ActivityReportService activityReports;
    @Mock private PurchaseOrderService purchaseOrders;
    @Mock private ContactInteractionService contactInteractions;
    @Mock private ContactRelationService contactRelations;
    @Mock private CareerService career;
    @Mock private TrainingService trainings;
    @Mock private CvProfileService cvProfiles;
    @Mock private TestimonialService testimonials;
    @Mock private EmailTemplateService emailTemplates;
    @Mock private PipelineTemplateService pipelineTemplates;
    @Mock private SavedOfferSearchService offerSearches;
    @Mock private FreelanceRepository freelances;
    @Mock private UserRepository users;
    @Mock private SimulatorScenarioService simulatorScenarios;
    @Mock private RecurringExpenseService recurringExpenses;
    @Mock private UnavailabilityService unavailability;
    @Mock private ProjectReferralService projectReferrals;
    @Mock private ForfaitTrackingService forfaitTracking;
    @Mock private MissionLogService missionLogs;
    @Mock private SubcontractingService subcontracting;
    @Mock private MissionTransitionService missionTransitions;

    private ImportExtendedWriters writers;
    private Validator validator;

    @BeforeEach
    void setUp() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
        writers = new ImportExtendedWriters(billing, invoices, quotes, expenses, activityReports, purchaseOrders,
            contactInteractions, contactRelations, career, trainings, cvProfiles, testimonials, emailTemplates,
            pipelineTemplates, offerSearches, freelances, users);
        writers.setSimulatorScenarios(simulatorScenarios);
        writers.setRecurringExpenses(recurringExpenses);
        writers.setUnavailability(unavailability);
        writers.setProjectReferrals(projectReferrals);
        writers.setForfaitTracking(forfaitTracking);
        writers.setMissionLogs(missionLogs);
        writers.setSubcontracting(subcontracting);
        writers.setMissionTransitions(missionTransitions);

        lenient().when(simulatorScenarios.list(1L)).thenReturn(List.of());
        lenient().when(recurringExpenses.listRecurring(1L)).thenReturn(List.of());
        lenient().when(unavailability.list(1L)).thenReturn(List.of());
        lenient().when(projectReferrals.summary(1L)).thenReturn(
            new ProjectReferralDtos.Summary(List.of(), BigDecimal.ZERO, BigDecimal.ZERO));
        lenient().when(forfaitTracking.exportMilestones(1L)).thenReturn(List.of());
        lenient().when(forfaitTracking.exportTimeEntries(1L)).thenReturn(List.of());
        lenient().when(missionLogs.export(1L)).thenReturn(List.of());
        lenient().when(subcontracting.exportSubcontractors(1L)).thenReturn(List.of());
        lenient().when(subcontracting.exportEntries(1L)).thenReturn(List.of());
        lenient().when(missionTransitions.export(1L)).thenReturn(List.of());
    }

    @Test
    void previewsAndAppliesAllTenWaveAndMissionOpsSectionsIncludingDuplicatesAndInvalids() throws Exception {
        String json = """
            {
              "simulationScenarios": [
                {"name": "SASU 2026", "taxYear": 2026, "favorite": true, "input": {"status": "SASU_IS", "tjm": 650, "billedDays": 210}},
                {"name": "SASU 2026", "taxYear": 2026, "favorite": false, "input": {"status": "SASU_IS", "tjm": 650, "billedDays": 210}},
                {"name": "", "taxYear": 2026, "favorite": false}
              ],
              "recurringExpenses": [
                {"label": "GitHub", "category": "SOFTWARE", "amountTtc": 20, "vatRate": 20, "frequency": "MONTHLY", "dayOfMonth": 5, "projectId": 20, "rebillable": true, "active": true},
                {"label": "GitHub", "category": "SOFTWARE", "amountTtc": 20, "vatRate": 20, "frequency": "MONTHLY", "dayOfMonth": 5, "active": true},
                {"label": "", "category": "SOFTWARE", "amountTtc": -1, "frequency": "MONTHLY", "dayOfMonth": 0}
              ],
              "unavailabilityPeriods": [
                {"startDate": "2026-08-01", "endDate": "2026-08-15", "kind": "VACATION", "label": "Summer", "blockBooking": true, "prefillCraAbsence": true},
                {"startDate": "2026-08-01", "endDate": "2026-08-15", "kind": "VACATION", "label": "Summer"},
                {"startDate": "2026-09-10", "endDate": "2026-09-01", "kind": "VACATION", "label": "Backwards"}
              ],
              "projectReferrals": [
                {"projectId": 20, "role": "Java", "referral": {"referrer": "Claire", "direction": "I_RECEIVE", "bonusKind": "FIXED", "bonusAmount": 500, "status": "PROMISED"}},
                {"projectId": 20, "role": "Java", "referral": {"referrer": "Claire", "direction": "I_RECEIVE", "bonusKind": "FIXED", "bonusAmount": 500, "status": "PROMISED"}},
                {"projectId": 999, "role": "Missing", "referral": {"referrer": "X"}},
                {"projectId": 20, "role": "NoDetail"}
              ],
              "projectMilestones": [
                {"projectId": 20, "title": "Kickoff", "percentage": 30, "amountHt": 3000, "status": "PLANNED", "sortOrder": 1},
                {"projectId": 20, "title": "Kickoff", "percentage": 30, "amountHt": 3000, "status": "PLANNED", "sortOrder": 1},
                {"projectId": 999, "title": "Orphan", "amountHt": 1000}
              ],
              "projectTimeEntries": [
                {"projectId": 20, "workedOn": "2026-06-10", "days": 1.0, "note": "Arch"},
                {"projectId": 20, "workedOn": "2026-06-10", "days": 1.0, "note": "Arch"},
                {"projectId": 999, "workedOn": "2026-06-10", "days": 1.0, "note": "Orphan"}
              ],
              "missionLogEntries": [
                {"projectId": 20, "weekStart": "2026-06-08", "summary": "Delivered v2", "impactTags": ["perf"], "includeInCra": true},
                {"projectId": 20, "weekStart": "2026-06-08", "summary": "Delivered v2", "impactTags": ["perf"], "includeInCra": true},
                {"projectId": 999, "weekStart": "2026-06-08", "summary": "Orphan"}
              ],
              "projectSubcontractors": [
                {"id": 50, "projectId": 20, "contactId": 30, "partnerName": "Partner A", "dailyCostHt": 500, "role": "Dev"},
                {"id": 51, "projectId": 20, "partnerName": "Partner A", "dailyCostHt": 500},
                {"id": 52, "projectId": 999, "partnerName": "Orphan Partner"}
              ],
              "subcontractorEntries": [
                {"subcontractorId": 50, "month": "2026-06", "days": 5, "costHt": 2500, "supplierInvoiceRef": "SUP-1"},
                {"subcontractorId": 50, "month": "2026-06", "days": 5, "costHt": 2500, "supplierInvoiceRef": "SUP-1"},
                {"subcontractorId": 999, "month": "2026-06", "days": 2, "costHt": 1000}
              ],
              "missionTransitionPlans": [
                {"projectId": 20, "projectRole": "Java Lead", "stepRenewalDone": true, "stepMissionLogDone": false},
                {"projectId": 20, "projectRole": "Java Lead", "stepRenewalDone": true},
                {"projectId": 999, "projectRole": "Orphan"}
              ]
            }
            """;
        WorkspaceImportFile file = JSON.readValue(json, WorkspaceImportFile.class);

        // Preview mode with PENDING mapped IDs
        List<WorkspaceImportReport.Section> previewList = new ArrayList<>();
        new WorkspaceWaveImportSections(1L, writers, validator, false,
            Map.of(30L, WorkspaceImportRun.PENDING), Map.of(20L, WorkspaceImportRun.PENDING)).run(previewList, file);
        Map<Kind, WorkspaceImportReport.Section> preview = previewList.stream()
            .collect(Collectors.toMap(WorkspaceImportReport.Section::kind, s -> s));
        assertThat(preview).hasSize(10);
        assertThat(preview.get(Kind.SIMULATION_SCENARIOS).added()).isEqualTo(1);
        assertThat(preview.get(Kind.SIMULATION_SCENARIOS).duplicates()).isEqualTo(1);
        assertThat(preview.get(Kind.SIMULATION_SCENARIOS).invalid()).isEqualTo(1);
        assertThat(preview.get(Kind.PROJECT_SUBCONTRACTORS).added()).isEqualTo(1);
        assertThat(preview.get(Kind.SUBCONTRACTOR_ENTRIES).added()).isEqualTo(1);
        assertThat(preview.get(Kind.MISSION_TRANSITION_PLANS).added()).isEqualTo(1);

        // Apply mode with real mapped IDs
        when(subcontracting.createSubcontractor(eq(1L), eq(200L), any())).thenReturn(
            new SubcontractingDtos.SubcontractorView(500L, 200L, 300L, null, "Partner A",
                new BigDecimal("500"), null, "Dev", null, BigDecimal.ZERO, BigDecimal.ZERO, List.of(), 0L));
        List<WorkspaceImportReport.Section> applyList = new ArrayList<>();
        new WorkspaceWaveImportSections(1L, writers, validator, true,
            Map.of(30L, 300L), Map.of(20L, 200L)).run(applyList, file);

        verify(simulatorScenarios).create(eq(1L), any(SimulatorDtos.ScenarioRequest.class));
        verify(recurringExpenses).createRecurring(eq(1L), any(RecurringExpenseDtos.RecurringWrite.class));
        verify(unavailability).create(eq(1L), any(UnavailabilityDtos.PeriodWrite.class));
        verify(projectReferrals).save(eq(200L), any(ProjectReferralDtos.Referral.class));
        verify(forfaitTracking).createMilestone(eq(1L), eq(200L), any(ForfaitTrackingDtos.MilestoneWrite.class));
        verify(forfaitTracking).addTimeEntry(eq(1L), eq(200L), any(ForfaitTrackingDtos.TimeEntryWrite.class));
        verify(missionLogs).create(eq(1L), eq(200L), any(MissionLogDtos.EntryWrite.class));
        verify(subcontracting).createSubcontractor(eq(1L), eq(200L), any(SubcontractingDtos.SubcontractorWrite.class));
        verify(subcontracting).addEntry(eq(1L), eq(200L), eq(500L), any(SubcontractingDtos.EntryWrite.class));
        verify(missionTransitions).update(eq(1L), eq(200L), any(MissionTransitionDtos.PlanUpdate.class));
    }
}
