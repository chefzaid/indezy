package dev.swirlit.indezy.simulator;

import dev.swirlit.indezy.ai.AiDtos;
import dev.swirlit.indezy.ai.AiFeature;
import dev.swirlit.indezy.ai.AiService;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.SimulationScenario;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.pdf.SimulatorPdfRenderer;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SimulationScenarioRepository;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.BilledDaysService;
import dev.swirlit.indezy.simulator.SimulatorDtos.AiReviewResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComparisonResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesBreakdown;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.PasSummary;
import dev.swirlit.indezy.simulator.SimulatorDtos.PrefillResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ScenarioDto;
import dev.swirlit.indezy.simulator.SimulatorDtos.ScenarioRequest;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.simulator.SimulatorDtos.SocialProtectionScore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SimulatorScenarioServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneId.of("Europe/Paris"));

    @Mock
    private SimulationScenarioRepository scenarios;
    @Mock
    private SimulatorEngine engine;
    @Mock
    private SimulatorPdfRenderer pdfRenderer;
    @Mock
    private ProjectRepository projects;
    @Mock
    private ExpenseRepository expenses;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private BilledDaysService billedDays;
    @Mock
    private AiService aiService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private SimulatorScenarioService service;

    @BeforeEach
    void setUp() {
        service = new SimulatorScenarioService(scenarios, engine, pdfRenderer, projects, expenses,
            freelances, billedDays, objectMapper, FIXED_CLOCK);
        lenient().when(scenarios.save(any())).thenAnswer(inv -> {
            SimulationScenario s = inv.getArgument(0);
            if (s.getId() == null) {
                s.setId(10L);
            }
            return s;
        });
        lenient().when(scenarios.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private SimulationResult sampleResult() {
        return new SimulationResult(LegalStatus.SASU_IS, 2026,
            new BigDecimal("126000"), new BigDecimal("6000"), new BigDecimal("25000"),
            new BigDecimal("9000"), new BigDecimal("11000"), new BigDecimal("4000"), BigDecimal.ZERO,
            new BigDecimal("71000"), new BigDecimal("5916.67"), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, new BigDecimal("71000"), new BigDecimal("56.3"), new BigDecimal("95000"),
            new BigDecimal("50000"), new BigDecimal("39000"), new BigDecimal("20000"), new BigDecimal("14000"),
            new SocialProtectionScore(4, BigDecimal.TEN, false, true, false, BigDecimal.ZERO),
            PasSummary.ZERO, ExpensesBreakdown.ZERO,
            List.of(), List.of(), List.of());
    }

    @Test
    void crudCapOptimisticLockPdfCsvAndAiReview() {
        when(scenarios.findByFreelanceIdOrderByFavoriteDescUpdatedAtDescIdDesc(1L)).thenReturn(List.of());
        ScenarioDto created = service.create(1L, new ScenarioRequest("  SASU 2026  ", "  ", null, true, null, null));
        assertThat(created.name()).isEqualTo("SASU 2026");
        assertThat(created.taxYear()).isEqualTo(2026);
        assertThat(created.favorite()).isTrue();

        // Cap at 50 scenarios
        List<SimulationScenario> fifty = IntStream.range(0, 50).mapToObj(i -> new SimulationScenario()).toList();
        when(scenarios.findByFreelanceIdOrderByFavoriteDescUpdatedAtDescIdDesc(1L)).thenReturn(fifty);
        assertThatThrownBy(() -> service.create(1L, new ScenarioRequest("51", null, 2026, false, null, null)))
            .isInstanceOf(IllegalArgumentException.class);

        // Update + optimistic lock + delete + 404
        SimulationScenario stored = new SimulationScenario();
        stored.setId(10L);
        stored.setFreelanceId(1L);
        stored.setName("Mon Scénario 2026!");
        stored.setTaxYear(2026);
        stored.setVersion(2L);
        stored.setInputJson(objectMapper.writeValueAsString(new SimulationInput(
            2026, new BigDecimal("600"), 210, BigDecimal.ZERO, false, LegalStatus.SASU_IS, null, null, null, null, null, null)));
        when(scenarios.findByIdAndFreelanceId(10L, 1L)).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> service.update(1L, 10L, new ScenarioRequest("X", null, 2026, false, null, 1L)))
            .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(service.update(1L, 10L, new ScenarioRequest("Mon Scénario 2026!", "Desc", 2026, false, null, 2L))
            .description()).isEqualTo("Desc");

        // Export PDF & CSV
        SimulationResult res = sampleResult();
        ComparisonResponse cmp = new ComparisonResponse(2026, List.of(res), LegalStatus.SASU_IS, LegalStatus.EURL_IS);
        when(engine.simulate(any())).thenReturn(res);
        when(engine.compare(any(), eq(null))).thenReturn(cmp);
        when(pdfRenderer.render(any(), eq(res), eq(cmp), eq(DocumentLanguage.FR), any())).thenReturn(new byte[]{1, 2});

        ActivityReportService.PdfFile pdf = service.exportPdf(1L, 10L, null);
        assertThat(pdf.fileName()).startsWith("indezy-simulation-").endsWith(".pdf");

        String csv = new String(service.exportCsv(1L, 10L), StandardCharsets.UTF_8);
        assertThat(csv).contains("status,tax_year,ca_ht").contains("SASU_IS,2026,126000");

        // AI review: deterministic fallback, then AI available, then AI throws fallback
        AiReviewResponse det = service.aiReview(5L, 1L, 10L);
        assertThat(det.summary()).contains("SASU_IS");
        assertThat(det.traps()).isNotEmpty();

        service.setAiService(aiService);
        when(aiService.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        AiReviewResponse aiResp = new AiReviewResponse("AI summary", List.of("Trap"), List.of("Q1"), List.of("A1"));
        when(aiService.structured(eq(5L), eq(AiFeature.FISCAL_SIMULATION), any(), any(), eq(AiReviewResponse.class),
            anyLong(), any())).thenReturn(aiResp);
        assertThat(service.aiReview(5L, 1L, 10L).summary()).isEqualTo("AI summary");

        when(aiService.structured(eq(5L), eq(AiFeature.FISCAL_SIMULATION), any(), any(), eq(AiReviewResponse.class),
            anyLong(), any())).thenThrow(new RuntimeException("err"));
        assertThat(service.aiReview(5L, 1L, 10L).summary()).contains("SASU_IS");

        service.delete(1L, 10L);
        verify(scenarios).delete(stored);

        when(scenarios.findByIdAndFreelanceId(99L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(1L, 99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void prefillReadsWorkspaceProjectsExpensesAndBillingIdentity() {
        Project p = new Project();
        p.setStatus(ProjectStatus.WON);
        p.setDailyRate(720);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(p));
        when(billedDays.ofYear(eq(1L), any())).thenReturn(new DashboardStatsDto.BilledDays(2026, 80.0, 200, 195, 10.0));

        Expense exp = new Expense();
        exp.setSpentOn(LocalDate.of(2026, 3, 10));
        exp.setCategory(dev.swirlit.indezy.model.enums.ExpenseCategory.SOFTWARE);
        exp.setAmount(new BigDecimal("1200"));
        Expense mileage = new Expense();
        mileage.setSpentOn(LocalDate.of(2026, 3, 12));
        mileage.setCategory(dev.swirlit.indezy.model.enums.ExpenseCategory.MILEAGE);
        mileage.setAmount(new BigDecimal("1500"));
        mileage.setDistanceKm(2500);
        mileage.setVehicleHorsepower(6);
        mileage.setVehicleElectric(true);
        when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(exp, mileage));

        Freelance f = new Freelance();
        BillingIdentity b = new BillingIdentity();
        b.setLegalForm(LegalForm.SASU);
        b.setVatExempt(false);
        b.setAccidentRate(1.2);
        f.setBilling(b);
        when(freelances.findById(1L)).thenReturn(Optional.of(f));

        PrefillResponse pre = service.prefill(1L);
        assertThat(pre.tjm()).isEqualByComparingTo("720");
        assertThat(pre.billedDays()).isEqualTo(200);
        assertThat(pre.annualExpenses()).isEqualByComparingTo("1200.00");
        assertThat(pre.kmPerYear()).isEqualTo(2500);
        assertThat(pre.vehicleHorsepower()).isEqualTo(6);
        assertThat(pre.vehicleElectric()).isTrue();
        assertThat(pre.legalForm()).isEqualTo("SASU");
        assertThat(pre.accidentWorkRate()).isEqualByComparingTo("1.2");

        // Fallback defaults when no WON missions, no target/projected days, no freelance
        when(projects.findByFreelanceId(1L)).thenReturn(List.of());
        when(freelances.findTargetDailyRate(1L)).thenReturn(Optional.empty());
        when(billedDays.ofYear(eq(1L), any())).thenReturn(new DashboardStatsDto.BilledDays(2026, 0.0, null, null, 0.0));
        when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of());
        when(freelances.findById(1L)).thenReturn(Optional.empty());

        PrefillResponse fallback = service.prefill(1L);
        assertThat(fallback.tjm()).isEqualByComparingTo("600");
        assertThat(fallback.billedDays()).isEqualTo(210);
    }

    @Test
    void coversListUpdateBranchesPrefillFallbacksNullBreakdownCsvEmptySlugAndAlerts() {
        SimulationScenario stored = new SimulationScenario();
        stored.setId(22L);
        stored.setFreelanceId(1L);
        stored.setName("!!!");
        stored.setTaxYear(2026);
        stored.setVersion(null);
        SimulationInput customInput = new SimulationInput(
            2026, new BigDecimal("700"), 200, BigDecimal.ZERO, false, LegalStatus.EURL_IS, null, null, null, null, null, null);
        stored.setInputJson(objectMapper.writeValueAsString(customInput));
        when(scenarios.findByFreelanceIdOrderByFavoriteDescUpdatedAtDescIdDesc(1L)).thenReturn(List.of(stored));
        assertThat(service.list(1L)).hasSize(1);

        // Update with null entity version, non-null input, non-null taxYear, null description
        when(scenarios.findByIdAndFreelanceId(22L, 1L)).thenReturn(Optional.of(stored));
        assertThat(service.update(1L, 22L, new ScenarioRequest("!!!", null, 2026, false, customInput, 5L)).description()).isNull();
        // Update with null request version while entity version is set
        stored.setVersion(3L);
        assertThat(service.update(1L, 22L, new ScenarioRequest("!!!", "   ", 2026, false, customInput, null)).description()).isNull();

        // Export PDF with explicit EN language and non-alphanumeric name -> slug falls back to id
        SimulationResult bareResult = new SimulationResult(LegalStatus.EURL_IS, 2026,
            new BigDecimal("100000"), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("80000"), new BigDecimal("6666.67"), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, new BigDecimal("80000"), new BigDecimal("80.0"), new BigDecimal("90000"),
            new BigDecimal("50000"), new BigDecimal("40000"), BigDecimal.ZERO, BigDecimal.ZERO,
            new SocialProtectionScore(4, BigDecimal.TEN, false, true, false, BigDecimal.ZERO),
            null, null,
            List.of(),
            List.of(new SimulatorDtos.ComplianceAlert("WARN", "VAT_CAP", "Approaching VAT cap", "CGI 293 B")),
            List.of());
        ComparisonResponse cmp = new ComparisonResponse(2026, List.of(bareResult), LegalStatus.EURL_IS, LegalStatus.EURL_IS);
        when(engine.simulate(any())).thenReturn(bareResult);
        when(engine.compare(any(), eq(null))).thenReturn(cmp);
        when(pdfRenderer.render(eq("!!!"), eq(bareResult), eq(cmp), eq(DocumentLanguage.EN), any())).thenReturn(new byte[]{9});

        assertThat(service.exportPdf(1L, 22L, DocumentLanguage.EN).fileName()).isEqualTo("indezy-simulation-22.pdf");
        String csv = new String(service.exportCsv(1L, 22L), StandardCharsets.UTF_8);
        assertThat(csv).contains("EURL_IS,2026,100000");

        // AI review when aiService is configured but unavailable, and result already carries alerts
        service.setAiService(aiService);
        when(aiService.status(5L)).thenReturn(new AiDtos.Status(false, "disabled", false, null, Map.of(), 0, 10, Map.of(), null));
        AiReviewResponse review = service.aiReview(5L, 1L, 22L);
        assertThat(review.traps()).containsExactly("Approaching VAT cap");

        // Prefill edge cases: non-WON, archived WON, null/0 dailyRate, targetDailyRate fallback, projected days,
        // old/null-date/null-field expenses, billing null & partial billing
        Project lost = new Project();
        lost.setStatus(ProjectStatus.LOST);
        lost.setDailyRate(900);
        Project archivedWon = new Project();
        archivedWon.setStatus(ProjectStatus.WON);
        archivedWon.setArchivedAt(java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        archivedWon.setDailyRate(850);
        Project zeroRate = new Project();
        zeroRate.setStatus(ProjectStatus.WON);
        zeroRate.setDailyRate(0);
        Project nullRate = new Project();
        nullRate.setStatus(ProjectStatus.WON);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(lost, archivedWon, zeroRate, nullRate));
        when(freelances.findTargetDailyRate(1L)).thenReturn(Optional.of(650));
        when(billedDays.ofYear(eq(1L), any())).thenReturn(new DashboardStatsDto.BilledDays(2026, 50.0, 0, 185, 5.0));

        Expense noDate = new Expense();
        Expense oldYear = new Expense();
        oldYear.setSpentOn(LocalDate.of(2025, 12, 31));
        oldYear.setAmount(new BigDecimal("999"));
        Expense sparse = new Expense();
        sparse.setSpentOn(LocalDate.of(2026, 2, 1));
        sparse.setVehicleElectric(false);
        when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(noDate, oldYear, sparse));

        Freelance noBilling = new Freelance();
        when(freelances.findById(1L)).thenReturn(Optional.of(noBilling));
        PrefillResponse p1 = service.prefill(1L);
        assertThat(p1.tjm()).isEqualByComparingTo("650");
        assertThat(p1.billedDays()).isEqualTo(185);
        assertThat(p1.annualExpenses()).isEqualByComparingTo("0.00");
        assertThat(p1.legalForm()).isNull();
        assertThat(p1.vatExempt()).isFalse();
        assertThat(p1.accidentWorkRate()).isEqualByComparingTo("1.0");

        // Projected == 0 -> falls back to 210; billing with null legalForm, vatExempt=true, null accidentRate
        when(billedDays.ofYear(eq(1L), any())).thenReturn(new DashboardStatsDto.BilledDays(2026, 0.0, 0, 0, 0.0));
        BillingIdentity partial = new BillingIdentity();
        partial.setVatExempt(true);
        noBilling.setBilling(partial);
        PrefillResponse p2 = service.prefill(1L);
        assertThat(p2.billedDays()).isEqualTo(210);
        assertThat(p2.vatExempt()).isTrue();
        assertThat(p2.legalForm()).isNull();
        assertThat(p2.accidentWorkRate()).isEqualByComparingTo("1.0");
    }
}
