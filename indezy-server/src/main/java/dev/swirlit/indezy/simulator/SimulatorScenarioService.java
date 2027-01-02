package dev.swirlit.indezy.simulator;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.ai.AiFeature;
import dev.swirlit.indezy.ai.AiService;
import org.springframework.dao.OptimisticLockingFailureException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.SimulationScenario;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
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
import dev.swirlit.indezy.simulator.SimulatorDtos.PrefillResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ScenarioDto;
import dev.swirlit.indezy.simulator.SimulatorDtos.ScenarioRequest;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Persistence, workspace prefill, CPA PDF/CSV exports and optional AI fiscal review for {@link SimulationScenario}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SimulatorScenarioService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final int MAX_SCENARIOS = 50;

    private final SimulationScenarioRepository scenarios;
    private final SimulatorEngine engine;
    private final SimulatorPdfRenderer pdfRenderer;
    private final ProjectRepository projects;
    private final ExpenseRepository expenses;
    private final FreelanceRepository freelances;
    private final BilledDaysService billedDays;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private AiService aiService;

    @Autowired(required = false)
    void setAiService(AiService ai) {
        this.aiService = ai;
    }

    @Transactional(readOnly = true)
    public List<ScenarioDto> list(Long freelanceId) {
        return scenarios.findByFreelanceIdOrderByFavoriteDescUpdatedAtDescIdDesc(freelanceId).stream()
            .map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public ScenarioDto get(Long freelanceId, Long id) {
        return toDto(findOwned(freelanceId, id));
    }

    @Transactional
    public ScenarioDto create(Long freelanceId, ScenarioRequest request) {
        List<SimulationScenario> existing = scenarios.findByFreelanceIdOrderByFavoriteDescUpdatedAtDescIdDesc(freelanceId);
        if (existing.size() >= MAX_SCENARIOS) {
            throw new IllegalArgumentException("Up to " + MAX_SCENARIOS + " saved scenarios per workspace");
        }
        SimulationScenario entity = new SimulationScenario();
        entity.setFreelanceId(freelanceId);
        apply(entity, request);
        return toDto(scenarios.saveAndFlush(entity));
    }

    @Transactional
    public ScenarioDto update(Long freelanceId, Long id, ScenarioRequest request) {
        SimulationScenario entity = findOwned(freelanceId, id);
        if (request.version() != null && entity.getVersion() != null && !request.version().equals(entity.getVersion())) {
            throw new OptimisticLockingFailureException("Simulation scenario was modified concurrently");
        }
        apply(entity, request);
        return toDto(scenarios.saveAndFlush(entity));
    }

    @Transactional
    public void delete(Long freelanceId, Long id) {
        delete(freelanceId, id, null);
    }

    @Transactional
    public void delete(Long freelanceId, Long id, Long version) {
        SimulationScenario entity = findOwned(freelanceId, id);
        if (version != null && !version.equals(entity.getVersion())) {
            throw new OptimisticLockingFailureException("Simulation scenario was modified concurrently");
        }
        scenarios.delete(entity);
    }

    /** Prefills simulator inputs from live workspace missions, billed days, expenses, vehicle and billing identity. */
    @Transactional(readOnly = true)
    public PrefillResponse prefill(Long freelanceId) {
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        List<Project> won = projects.findByFreelanceId(freelanceId).stream()
            .filter(p -> p.getStatus() == ProjectStatus.WON && p.getArchivedAt() == null)
            .toList();
        BigDecimal tjm = won.stream()
            .map(Project::getDailyRate).filter(r -> r != null && r > 0)
            .mapToInt(Integer::intValue).average()
            .stream().mapToObj(avg -> BigDecimal.valueOf(Math.round(avg))).findFirst()
            .orElseGet(() -> freelances.findTargetDailyRate(freelanceId).map(BigDecimal::valueOf).orElse(new BigDecimal("600")));
        var billed = billedDays.ofYear(freelanceId, today);
        int days = billed.target() != null && billed.target() > 0 ? billed.target() :
            (billed.projected() != null && billed.projected() > 0 ? billed.projected() : 210);

        int currentYear = today.getYear();
        List<Expense> yearExpenses = expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(freelanceId).stream()
            .filter(e -> e.getSpentOn() != null && e.getSpentOn().getYear() == currentYear)
            .toList();
        BigDecimal annualExpenses = yearExpenses.stream()
            .filter(e -> e.getCategory() != dev.swirlit.indezy.model.enums.ExpenseCategory.MILEAGE)
            .map(Expense::getAmount).filter(Objects::nonNull)
            .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        int kmPerYear = yearExpenses.stream()
            .map(Expense::getDistanceKm).filter(Objects::nonNull)
            .mapToInt(Integer::intValue).sum();
        int hp = yearExpenses.stream().map(Expense::getVehicleHorsepower).filter(Objects::nonNull).findFirst().orElse(5);
        boolean electric = yearExpenses.stream().map(Expense::getVehicleElectric).anyMatch(Boolean.TRUE::equals);

        Freelance freelance = freelances.findById(freelanceId).orElse(null);
        BillingIdentity billing = freelance == null ? null : freelance.getBilling();
        String legalForm = billing != null && billing.getLegalForm() != null ? billing.getLegalForm().name() : null;
        boolean vatExempt = billing != null && Boolean.TRUE.equals(billing.getVatExempt());
        BigDecimal accidentRate = billing != null && billing.getAccidentRate() != null ?
            BigDecimal.valueOf(billing.getAccidentRate()) : new BigDecimal("1.0");
        return new PrefillResponse(tjm, days, annualExpenses, kmPerYear, hp, electric, legalForm, vatExempt, accidentRate);
    }

    private dev.swirlit.indezy.service.Transactions tx = dev.swirlit.indezy.service.Transactions.inline();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTransactions(dev.swirlit.indezy.service.Transactions transactions) {
        if (transactions != null) {
            this.tx = transactions;
        }
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile exportPdf(Long freelanceId, Long id, DocumentLanguage language) {
        ScenarioDto scenario = tx.read(() -> get(freelanceId, id));
        SimulationResult primary = engine.simulate(scenario.input());
        ComparisonResponse comparison = engine.compare(scenario.input(), null);
        DocumentLanguage lang = language == null ? DocumentLanguage.FR : language;
        byte[] bytes = pdfRenderer.render(scenario.name(), primary, comparison, lang, LocalDate.now(clock.withZone(PARIS)));
        String slug = dev.swirlit.indezy.util.TextEdges.strip(
            scenario.name().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-"), "-");
        return new ActivityReportService.PdfFile("indezy-simulation-" + (slug.isEmpty() ? id : slug) + ".pdf", bytes);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public byte[] exportCsv(Long freelanceId, Long id) {
        ScenarioDto scenario = tx.read(() -> get(freelanceId, id));
        ComparisonResponse comparison = engine.compare(scenario.input(), null);
        StringBuilder csv = new StringBuilder(
            "status,tax_year,ca_ht,expenses,social_contributions,corporate_tax,income_tax,flat_tax_ps,puma," +
                "net_cash_annual,net_cash_monthly,perks,savings,retained_cash,total_wealth,retention_pct,retirement_quarters," +
                "effective_ir_pct,pas_regularization,recoverable_vat,lost_vat_micro\n");
        for (SimulationResult r : comparison.results()) {
            BigDecimal effIr = r.pasSummary() == null ? BigDecimal.ZERO : r.pasSummary().effectiveIrRatePercent();
            BigDecimal pasReg = r.pasSummary() == null ? BigDecimal.ZERO : r.pasSummary().estimatedPasRegularization();
            BigDecimal recVat = r.expensesBreakdown() == null ? BigDecimal.ZERO : r.expensesBreakdown().recoverableVatAnnual();
            BigDecimal lostVat = r.expensesBreakdown() == null ? BigDecimal.ZERO : r.expensesBreakdown().lostVatInMicroAnnual();
            csv.append(r.status()).append(',').append(r.taxYear()).append(',')
                .append(r.annualRevenueHt()).append(',').append(r.operatingExpenses()).append(',')
                .append(r.socialContributions()).append(',').append(r.corporateTax()).append(',')
                .append(r.incomeTax()).append(',').append(r.flatTaxAndPs()).append(',').append(r.pumaTax()).append(',')
                .append(r.netImmediateCashAnnual()).append(',').append(r.netImmediateCashMonthly()).append(',')
                .append(r.taxFreePerksAnnual()).append(',').append(r.retirementAndSavingsAnnual()).append(',')
                .append(r.retainedCompanyCashAnnual()).append(',').append(r.totalNetWealthAnnual()).append(',')
                .append(r.effectiveRetentionPercent()).append(',').append(r.socialProtection().retirementQuarters()).append(',')
                .append(effIr).append(',').append(pasReg).append(',').append(recVat).append(',').append(lostVat).append('\n');
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Optional AI fiscal review of a saved scenario, falling back cleanly to deterministic CPA prep questions when AI is off. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public AiReviewResponse aiReview(Long userId, Long freelanceId, Long id) {
        ScenarioDto scenario = tx.read(() -> get(freelanceId, id));
        SimulationResult primary = engine.simulate(scenario.input());
        ComparisonResponse comparison = engine.compare(scenario.input(), null);

        if (aiService != null && aiService.status(userId).available()) {
            try {
                String prompt = "Review this French freelance simulation (" + scenario.name() + ", year " + primary.taxYear() + "):\n" +
                    "Selected status: " + primary.status() + ", CA HT: " + primary.annualRevenueHt() + "€, Net cash: " +
                    primary.netImmediateCashAnnual() + "€, Total wealth: " + primary.totalNetWealthAnnual() + "€, Retention: " +
                    primary.effectiveRetentionPercent() + "%, Best by cash: " + comparison.bestByCash() + ", Best by wealth: " +
                    comparison.bestByWealth() + ", Alerts: " + primary.alerts() + ".\n" +
                    "Provide a concise plain-language summary, legal/tax traps to verify, CPA preparation questions, and concrete next actions. " +
                    "Remind that this is indicative, not formal tax/legal advice.";
                return aiService.structured(userId, AiFeature.FISCAL_SIMULATION,
                    "You are a French freelance tax & accounting briefing assistant. Respond with factual, cautious CPA prep guidance.",
                    prompt, AiReviewResponse.class, 1200, OutputConfig.Effort.LOW);
            } catch (RuntimeException e) {
                log.debug("AI review fell back to deterministic summary for scenario {}: {}", id, e.getMessage());
            }
        }
        List<String> traps = new ArrayList<>();
        primary.alerts().forEach(a -> traps.add(a.message()));
        if (traps.isEmpty()) {
            traps.add("Vérifiez les seuils TVA, la validation des 4 trimestres retraite et le calendrier URSSAF/CFE.");
        }
        List<String> questions = List.of(
            "Quel arbitrage rémunération / dividendes optimiser compte tenu de mon foyer fiscal et du PFU " + primary.taxYear() + " ?",
            "Faut-il privilégier " + comparison.bestByCash() + " (meilleur cash immédiat) ou " + comparison.bestByWealth() + " (meilleur patrimoine global) ?",
            "Quels justificatifs préparer pour sécuriser mes frais déductibles, IK et avantages ?"
        );
        List<String> actions = List.of(
            "Exportez le dossier PDF pour votre rendez-vous avec un expert-comptable.",
            "Comparez un scénario à 3–5 ans avant de changer de forme juridique."
        );
        String summary = "Simulation " + primary.status() + " (" + primary.taxYear() + ") : " + primary.netImmediateCashMonthly() +
            " €/mois de net immédiat et " + primary.totalNetWealthAnnual() + " €/an de patrimoine total (" + primary.effectiveRetentionPercent() + "% de rétention).";
        return new AiReviewResponse(summary, traps, questions, actions);
    }

    private SimulationScenario findOwned(Long freelanceId, Long id) {
        return scenarios.findByIdAndFreelanceId(id, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Simulation scenario not found"));
    }

    private void apply(SimulationScenario entity, ScenarioRequest request) {
        entity.setName(request.name().strip());
        entity.setDescription(request.description() == null || request.description().isBlank() ? null : request.description().strip());
        entity.setTaxYear(request.taxYear() == null ? 2026 : request.taxYear());
        entity.setFavorite(Boolean.TRUE.equals(request.favorite()));
        SimulationInput safeInput = request.input() == null ?
            new SimulationInput(entity.getTaxYear(), new BigDecimal("600"), 210, BigDecimal.ZERO, false,
                SimulatorDtos.LegalStatus.SASU_IS, null, null, null, null, null, null) : request.input();
        entity.setInputJson(objectMapper.writeValueAsString(safeInput));
    }

    private ScenarioDto toDto(SimulationScenario entity) {
        SimulationInput input = objectMapper.readValue(entity.getInputJson(), SimulationInput.class);
        return new ScenarioDto(entity.getId(), entity.getName(), entity.getDescription(), entity.getTaxYear(),
            entity.isFavorite(), input, entity.getCreatedAt(), entity.getUpdatedAt(), entity.getVersion());
    }
}
