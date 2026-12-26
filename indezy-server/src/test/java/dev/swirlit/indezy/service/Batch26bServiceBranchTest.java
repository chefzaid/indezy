package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.SourceDto;
import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.dto.TrainingDtos;
import dev.swirlit.indezy.mapper.SourceMapper;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.Training;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import dev.swirlit.indezy.repository.TrainingRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.simulator.SimulatorDtos;
import dev.swirlit.indezy.simulator.SimulatorEngine;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class Batch26bServiceBranchTest {

    @Test
    void coversInvoiceDelaysNonSolicitationSourceTestimonialTrainingImportAndSimulatorLevers() {
        // InvoicePaymentDelays: paid credit note, paid invoice with null issueDate, paid invoice with null paidOn
        InvoiceRepository invRepo = mock(InvoiceRepository.class);
        Invoice credit = new Invoice();
        credit.setKind(InvoiceKind.CREDIT_NOTE);
        credit.setStatus(InvoiceStatus.PAID);
        Invoice noIssue = new Invoice();
        noIssue.setStatus(InvoiceStatus.PAID);
        noIssue.setIssueDate(null);
        noIssue.setPaidOn(LocalDate.of(2026, 11, 10));
        Invoice noPaidOn = new Invoice();
        noPaidOn.setStatus(InvoiceStatus.PAID);
        noPaidOn.setIssueDate(LocalDate.of(2026, 11, 1));
        noPaidOn.setPaidOn(null);
        when(invRepo.findByFreelanceIdAndStatus(1L, InvoiceStatus.PAID)).thenReturn(List.of(credit, noIssue, noPaidOn));
        assertThat(new InvoicePaymentDelays(invRepo).byClient(1L)).isEmpty();

        // NonSolicitationService: opportunity with null client (sameClient(null, client) == false)
        ProjectRepository projRepo = mock(ProjectRepository.class);
        Client endClient = new Client();
        endClient.setId(10L);
        endClient.setCompanyName("Bank");
        Client esn = new Client();
        esn.setId(20L);
        esn.setCompanyName("ESN");
        Project won = new Project();
        won.setId(1L);
        won.setStatus(ProjectStatus.WON);
        won.setClient(endClient);
        won.setMiddleman(esn);
        won.setNonSolicitationMonths(12);
        Project oppNullClient = new Project();
        oppNullClient.setId(2L);
        oppNullClient.setClient(null);
        when(projRepo.findByFreelanceId(1L)).thenReturn(List.of(won, oppNullClient));
        assertThat(new NonSolicitationService(projRepo).forFreelance(1L, LocalDate.of(2026, 11, 1))).isEmpty();

        // SourceService.create with blank name hits requireUniqueName early return
        SourceRepository srcRepo = mock(SourceRepository.class);
        FreelanceRepository flRepo = mock(FreelanceRepository.class);
        SourceMapper srcMapper = mock(SourceMapper.class);
        Freelance fl = new Freelance();
        fl.setId(1L);
        Source blankSrc = new Source();
        SourceDto blankDto = new SourceDto();
        blankDto.setFreelanceId(1L);
        blankDto.setName("   ");
        when(flRepo.findById(1L)).thenReturn(Optional.of(fl));
        when(srcMapper.toEntity(blankDto)).thenReturn(blankSrc);
        when(srcRepo.save(blankSrc)).thenReturn(blankSrc);
        when(srcMapper.toDto(blankSrc)).thenReturn(blankDto);
        assertThat(new SourceService(srcRepo, projRepo, flRepo, srcMapper).create(blankDto)).isSameAs(blankDto);

        // TestimonialService.request with only recipientLastName set triggers external-person validation
        TestimonialRepository testRepo = mock(TestimonialRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-11-10T10:00:00Z"), ZoneOffset.UTC);
        TestimonialService testSvc = new TestimonialService(testRepo, mock(ContactRepository.class), flRepo,
            mock(UserRepository.class), clock);
        TestimonialDtos.Request lastOnly = new TestimonialDtos.Request(null, null, null, "Dupont", null);
        assertThatThrownBy(() -> testSvc.request(1L, lastOnly)).isInstanceOf(IllegalArgumentException.class);

        // TrainingService: certification name + expiry date with null certifiedOn succeeds cleanly
        TrainingRepository trainRepo = mock(TrainingRepository.class);
        when(trainRepo.save(any(Training.class))).thenAnswer(inv -> {
            Training t = inv.getArgument(0);
            t.setId(5L);
            return t;
        });
        TrainingService trainSvc = new TrainingService(trainRepo);
        TrainingDtos.Details expiryOnly = new TrainingDtos.Details("CKA Prep", "Linux Foundation", LocalDate.of(2026, 11, 1),
            LocalDate.of(2026, 11, 3), 21, BigDecimal.TEN, "CKA", null, LocalDate.of(2029, 11, 1), null, null, null, null, null, null);
        assertThat(trainSvc.create(1L, expiryOnly).certification()).isEqualTo("CKA");

        // WorkspaceImportService.read("null") triggers parsed == null guard
        WorkspaceImportService importSvc = new WorkspaceImportService(
            mock(ImportWriters.class), mock(ImportExtendedWriters.class), mock(ImportWorkspaceIndex.class),
            mock(Validator.class), new JsonMapper());
        assertThatThrownBy(() -> importSvc.read("null".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(IllegalArgumentException.class);

        // SimulatorAnalytics: 15,000 EUR Micro BNC (0% TMI, netCash > 4806) yields 0 PER_INDIVIDUEL net gain
        SimulatorEngine engine = new SimulatorEngine();
        SimulatorDtos.SimulationInput lowIncome = new SimulatorDtos.SimulationInput(
            2026, BigDecimal.valueOf(150), 100, BigDecimal.ZERO, true, SimulatorDtos.LegalStatus.MICRO_BNC,
            SimulatorDtos.HouseholdInput.DEFAULT, SimulatorDtos.ExpensesInput.ZERO_ALL,
            SimulatorDtos.RemunerationInput.DEFAULT, SimulatorDtos.OptimizationsInput.DEFAULT, 3,
            SimulatorDtos.TaxZoneRegime.NONE);
        assertThat(engine.analyzeLevers(lowIncome).recommendedLevers())
            .extracting(SimulatorDtos.RecommendedLever::code).doesNotContain("PER_INDIVIDUEL");
    }
}
