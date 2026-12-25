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
        when(aiService.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of()));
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
        exp.setAmount(new BigDecimal("1200"));
        exp.setDistanceKm(2500);
        exp.setVehicleHorsepower(6);
        exp.setVehicleElectric(true);
        when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(exp));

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
}
