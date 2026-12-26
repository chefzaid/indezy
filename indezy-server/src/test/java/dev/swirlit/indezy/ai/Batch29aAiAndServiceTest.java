package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.ContractAnalysisDtos;
import dev.swirlit.indezy.dto.PipelineTemplateRequest;
import dev.swirlit.indezy.dto.PipelineTemplateStepsRequest;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.InterviewStepMapper;
import dev.swirlit.indezy.mapper.ProjectMapper;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferVerdict;
import dev.swirlit.indezy.model.PipelineTemplate;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.AutopilotPackRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.OfferVerdictRepository;
import dev.swirlit.indezy.repository.PipelineTemplateRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.service.LinkedInProfileImport;
import dev.swirlit.indezy.service.NetworkInvitationService;
import dev.swirlit.indezy.service.OpportunityMapService;
import dev.swirlit.indezy.service.PipelineTemplateService;
import dev.swirlit.indezy.service.PurchaseOrderService;
import dev.swirlit.indezy.service.Transactions;
import dev.swirlit.indezy.service.WebhookDeliveryJob;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Batch29aAiAndServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void coversContractAnalysisAutopilotAndKeptCvBranches() throws Exception {
        // ContractAnalysisAiService: apply with empty checks, heuristic with start-only PO, multi-para DOCX, parse errors, snippetAround miss
        ProjectRepository projRepo = mock(ProjectRepository.class);
        ProjectMapper projMapper = mock(ProjectMapper.class);
        Project project = new Project();
        project.setId(1L);
        Freelance ws = new Freelance();
        ws.setId(7L);
        project.setFreelance(ws);
        when(projRepo.findById(1L)).thenReturn(Optional.of(project));
        when(projRepo.save(project)).thenReturn(project);
        ContractAnalysisAiService contractSvc = new ContractAnalysisAiService(
            projRepo, mock(PurchaseOrderService.class), projMapper);
        contractSvc.apply(7L, 1L, new ContractAnalysisDtos.ApplyRequest(false, null, false, null, false, null, List.of(), null));
        verify(projRepo).save(project);

        var startOnly = ContractAnalysisAiService.deterministicAnalyze("c.txt", "Début de prestation le 01/09/2026.");
        assertThat(startOnly.purchaseOrder()).isNotNull();
        var nonePo = ContractAnalysisAiService.deterministicAnalyze("empty.txt", "Aucun montant ni date ici.");
        assertThat(nonePo.purchaseOrder()).isNull();

        byte[] docxBytes;
        try (var out = new java.io.ByteArrayOutputStream(); var zip = new java.util.zip.ZipOutputStream(out)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("[Content_Types].xml"));
            zip.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("word/document.xml"));
            zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" +
                "<w:p><w:r><w:t>Premier paragraphe du contrat.</w:t></w:r></w:p>" +
                "<w:p><w:r><w:t>Second paragraphe du contrat.</w:t></w:r></w:p></w:body></w:document>")
                .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.finish();
            docxBytes = out.toByteArray();
        }
        String extracted = ContractAnalysisAiService.extractDocx(docxBytes);
        assertThat(extracted).contains("Premier paragraphe").contains("\n");

        assertThat((Object) ReflectionTestUtils.invokeMethod(ContractAnalysisAiService.class, "parseInt", "abc")).isNull();
        assertThat((Object) ReflectionTestUtils.invokeMethod(ContractAnalysisAiService.class, "parseDecimal", "abc")).isNull();
        assertThat((String) ReflectionTestUtils.invokeMethod(ContractAnalysisAiService.class, "snippetAround", "Hello world", "missing"))
            .isEmpty();

        // KeptCvAiService: Kept.toString() & reviewOffer()
        assertThat(new KeptCvAiService.Kept(2, "old", "new").toString()).isEqualTo("Kept[number=2]");
        DossierAiService dossierAi = mock(DossierAiService.class);
        when(dossierAi.offerTarget(44L)).thenThrow(new ResourceNotFoundException("offer gone"));
        KeptCvAiService keptSvc = new KeptCvAiService(null, dossierAi, null, null);
        assertThatThrownBy(() -> keptSvc.reviewOffer(1L, 7L, 44L)).isInstanceOf(ResourceNotFoundException.class);

        // AutopilotService: releaseLock exception catch, sendDraft missing draft, queue sorting 2 verdicts
        var userRepo = mock(dev.swirlit.indezy.repository.UserRepository.class);
        when(userRepo.findById(1L)).thenReturn(Optional.empty());
        OfferVerdictRepository verdictRepo = mock(OfferVerdictRepository.class);
        JobOfferRepository offerRepo = mock(JobOfferRepository.class);
        AutopilotDraftRepository draftRepo = mock(AutopilotDraftRepository.class);
        AutopilotPackRepository packRepo = mock(AutopilotPackRepository.class);
        ContactRepository contactRepo = mock(ContactRepository.class);
        when(contactRepo.findAllById(any())).thenReturn(List.of());
        when(draftRepo.findByIdAndFreelanceId(99L, 7L)).thenReturn(Optional.empty());
        AutopilotService autopilot = new AutopilotService(
            userRepo, null, null, null, verdictRepo, offerRepo, null, null, null, draftRepo, contactRepo, null, packRepo, FIXED_CLOCK);
        JdbcTemplate failingJdbc = mock(JdbcTemplate.class);
        when(failingJdbc.queryForObject(any(String.class), eq(Boolean.class), any(Object.class)))
            .thenThrow(new RuntimeException("not postgres"));
        ReflectionTestUtils.setField(autopilot, "jdbc", failingJdbc);
        ReflectionTestUtils.setField(autopilot, "contactEmails", mock(dev.swirlit.indezy.service.ContactEmailService.class));
        ReflectionTestUtils.invokeMethod(autopilot, "releaseNightlyLock");
        assertThatThrownBy(() -> autopilot.sendDraft(1L, 7L, 99L, null)).isInstanceOf(ResourceNotFoundException.class);

        OfferVerdict v1 = new OfferVerdict();
        v1.setOfferId(10L);
        v1.setGoodFit(false);
        OfferVerdict v2 = new OfferVerdict();
        v2.setOfferId(11L);
        v2.setGoodFit(true);
        JobOffer o1 = new JobOffer();
        o1.setId(10L);
        o1.setTitle("Dev A");
        JobOffer o2 = new JobOffer();
        o2.setId(11L);
        o2.setTitle("Dev B");
        when(verdictRepo.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(7L), any())).thenReturn(List.of(v1, v2));
        when(offerRepo.findAllById(any())).thenReturn(List.of(o1, o2));
        when(draftRepo.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(7L), any())).thenReturn(List.of());
        when(packRepo.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(7L), any())).thenReturn(List.of());
        assertThat(autopilot.queue(1L, 7L).offers()).hasSize(2);
    }

    @Test
    void coversPipelineTemplateOpportunityMapInvitationWebhookAndLinkedInBranches() throws Exception {
        // PipelineTemplateService: 4 missing-resource throw lambdas
        PipelineTemplateRepository tplRepo = mock(PipelineTemplateRepository.class);
        ProjectRepository projRepo = mock(ProjectRepository.class);
        ClientRepository clientRepo = mock(ClientRepository.class);
        InterviewStepRepository stepRepo = mock(InterviewStepRepository.class);
        FreelanceRepository freelanceRepo = mock(FreelanceRepository.class);
        PipelineTemplateService tplSvc = new PipelineTemplateService(
            tplRepo, projRepo, clientRepo, stepRepo, mock(InterviewStepMapper.class), freelanceRepo);

        when(projRepo.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> tplSvc.createFromProject(new PipelineTemplateRequest("T", 99L, null)))
            .isInstanceOf(ResourceNotFoundException.class);

        Project p = new Project();
        p.setId(1L);
        Freelance ws = new Freelance();
        ws.setId(7L);
        p.setFreelance(ws);
        var step = new dev.swirlit.indezy.model.InterviewStep();
        step.setId(1L);
        step.setTitle("Intro");
        when(projRepo.findById(1L)).thenReturn(Optional.of(p));
        when(stepRepo.findByProjectId(1L)).thenReturn(List.of(step));
        when(clientRepo.findById(88L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> tplSvc.createFromProject(new PipelineTemplateRequest("T", 1L, 88L)))
            .isInstanceOf(ResourceNotFoundException.class);

        when(freelanceRepo.findById(77L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> tplSvc.createFromSteps(77L, new PipelineTemplateStepsRequest("T", null, List.of())))
            .isInstanceOf(ResourceNotFoundException.class);

        PipelineTemplate existingTpl = new PipelineTemplate();
        existingTpl.setId(5L);
        when(tplRepo.findById(5L)).thenReturn(Optional.of(existingTpl));
        assertThatThrownBy(() -> tplSvc.apply(5L, 99L)).isInstanceOf(ResourceNotFoundException.class);

        // OpportunityMapService: null pricingKind defaults to REGIE + Board/Opportunity toString()
        Freelance home = new Freelance();
        home.setId(7L);
        home.setCity("Paris");
        Project open = new Project();
        open.setId(10L);
        open.setRole("Java Lead");
        open.setStatus(ProjectStatus.INTERVIEW);
        open.setPricingKind(null);
        open.setWorkAddress("Lyon");
        when(freelanceRepo.findById(7L)).thenReturn(Optional.of(home));
        when(projRepo.findByFreelanceId(7L)).thenReturn(List.of(open));
        var geo = mock(dev.swirlit.indezy.scraping.GeoLocator.class);
        when(geo.locate(any(), any())).thenReturn(Optional.empty());
        Transactions tx = mock(Transactions.class);
        when(tx.read(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        OpportunityMapService mapSvc = new OpportunityMapService(freelanceRepo, projRepo, geo, tx);
        assertThat(mapSvc.map(7L).unplaced()).isEqualTo(1);
        Class<?> boardClass = Class.forName("dev.swirlit.indezy.service.OpportunityMapService$Board");
        var boardCtor = boardClass.getDeclaredConstructor(String.class, List.class);
        boardCtor.setAccessible(true);
        assertThat(boardCtor.newInstance("Paris", List.of()).toString()).isEqualTo("Board[0 opportunities]");
        Class<?> oppClass = Class.forName("dev.swirlit.indezy.service.OpportunityMapService$Opportunity");
        var oppCtor = oppClass.getDeclaredConstructors()[0];
        oppCtor.setAccessible(true);
        Object opp = oppCtor.newInstance(10L, "Lead", null, null, ProjectStatus.INTERVIEW, null, OfferPricingKind.REGIE,
            null, null, null, null, "Lyon");
        assertThat(opp.toString()).isEqualTo("Opportunity[10]");
    }

    @Test
    void coversInvitationWebhookAndLinkedInBranches() throws Exception {
        // NetworkInvitationService: decline missing token + resend missing after mail & null contactId after mail
        NetworkInvitationRepository invRepo = mock(NetworkInvitationRepository.class);
        when(invRepo.findByToken("missing")).thenReturn(Optional.empty());
        var resendTx = mock(Transactions.class);
        when(resendTx.read(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        var resendRecClass = Class.forName("dev.swirlit.indezy.service.NetworkInvitationService$1Resend");
        var resendCtor = resendRecClass.getDeclaredConstructors()[0];
        resendCtor.setAccessible(true);
        Object preparedResend = resendCtor.newInstance(
            99L, "tok", "a@b.c", "Bob", "Ada", dev.swirlit.indezy.model.enums.DocumentLanguage.FR, null);
        when(resendTx.write(any())).thenReturn(preparedResend);
        var mailer = mock(dev.swirlit.indezy.mail.ResendMailer.class);
        var composer = mock(dev.swirlit.indezy.mail.NetworkInvitationEmailComposer.class);
        NetworkInvitationService invSvc = new NetworkInvitationService(
            null, invRepo, mock(dev.swirlit.indezy.repository.NetworkInvitationOptOutRepository.class),
            null, mock(ContactRepository.class), null, null, null, composer, mailer, FIXED_CLOCK, resendTx);
        assertThatThrownBy(() -> invSvc.decline("missing")).isInstanceOf(ResourceNotFoundException.class);
        when(invRepo.findByIdAndInviterId(99L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> invSvc.resend(1L, 99L)).isInstanceOf(ResourceNotFoundException.class);
        var nullContactInv = new dev.swirlit.indezy.model.NetworkInvitation();
        nullContactInv.setId(99L);
        nullContactInv.setContactId(null);
        when(invRepo.findByIdAndInviterId(99L, 1L)).thenReturn(Optional.of(nullContactInv));
        assertThat(invSvc.resend(1L, 99L).contactId()).isNull();

        // WebhookDeliveryJob: Attempt.toString() & InterruptedException in send()
        var addresses = mock(dev.swirlit.indezy.service.WebhookAddresses.class);
        when(addresses.requireValid(any())).thenReturn(java.net.URI.create("https://example.com/hook"));
        WebhookDeliveryJob job = new WebhookDeliveryJob(null, null, addresses, FIXED_CLOCK, null);
        HttpClient fakeHttp = mock(HttpClient.class);
        when(fakeHttp.send(any(), any())).thenThrow(new InterruptedException("stop"));
        ReflectionTestUtils.setField(job, "http", fakeHttp);
        Class<?> attemptClass = Class.forName("dev.swirlit.indezy.service.WebhookDeliveryJob$Attempt");
        var ctor = attemptClass.getDeclaredConstructor(Long.class, String.class, String.class, String.class, String.class);
        ctor.setAccessible(true);
        Object attempt = ctor.newInstance(3L, "invoice.paid", "{}", "https://example.com/hook", "sec");
        assertThat(attempt.toString()).isEqualTo("Attempt[3]");
        try {
            Object outcome = ReflectionTestUtils.invokeMethod(job, "send", attempt);
            assertThat(outcome.toString()).contains("Interrupted");
            assertThat(Thread.interrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }

        // LinkedInProfileImport: fullDate("   ") & two current positions (start comparator)
        assertThat((Object) ReflectionTestUtils.invokeMethod(LinkedInProfileImport.class, "fullDate", "   ")).isNull();
        byte[] zipBytes;
        try (var out = new java.io.ByteArrayOutputStream(); var zip = new java.util.zip.ZipOutputStream(out)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("Positions.csv"));
            zip.write(("Company Name,Title,Description,Location,Started On,Finished On\n" +
                "Acme,Engineer,Java,Paris,Jan 2022,\n" +
                "Beta,Staff Engineer,Kotlin,Paris,Mar 2024,\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.finish();
            zipBytes = out.toByteArray();
        }
        assertThat(LinkedInProfileImport.read(zipBytes, java.time.LocalDate.of(2026, 6, 15)).positions()).hasSize(2);
    }
}
