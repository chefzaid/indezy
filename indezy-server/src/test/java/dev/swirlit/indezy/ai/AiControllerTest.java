package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.InboxWatcherService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiControllerTest {

    private final AiService ai = mock(AiService.class);
    private final PostingAiService postings = mock(PostingAiService.class);
    private final MessageAiService messages = mock(MessageAiService.class);
    private final FitAiService fits = mock(FitAiService.class);
    private final ChatAiService chats = mock(ChatAiService.class);
    private final OfferTriageAiService triage = mock(OfferTriageAiService.class);
    private final DossierAiService dossiers = mock(DossierAiService.class);
    private final RateAiService rates = mock(RateAiService.class);
    private final AvailabilityAiService availability = mock(AvailabilityAiService.class);
    private final ProspectionAiService prospection = mock(ProspectionAiService.class);
    private final NegotiationAiService negotiations = mock(NegotiationAiService.class);
    private final InterviewAiService interviews = mock(InterviewAiService.class);
    private final CvRewriteAiService cvRewrites = mock(CvRewriteAiService.class);
    private final ApplicationPackAiService packs = mock(ApplicationPackAiService.class);
    private final OfferBriefAiService briefs = mock(OfferBriefAiService.class);
    private final SemanticSearchAiService semantic = mock(SemanticSearchAiService.class);
    private final ProfileImportAiService profileImports = mock(ProfileImportAiService.class);
    private final AccessGuard accessGuard = mock(AccessGuard.class);
    private final AutopilotService autopilot = mock(AutopilotService.class);
    private final InboxWatcherService inboxWatcher = mock(InboxWatcherService.class);

    private final AiController controller = new AiController(ai, postings, messages, fits, chats, triage,
        rates, availability, prospection, negotiations, interviews, packs, briefs, semantic,
        profileImports, accessGuard);
    private final AiAutopilotController autopilotController = new AiAutopilotController(accessGuard, autopilot, inboxWatcher);
    private final AiCvController cvController = new AiCvController(dossiers, cvRewrites, accessGuard);

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(7L, null, List.of()));
        when(accessGuard.requireWorkspace(null)).thenReturn(10L);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void delegatesAutopilotInboxKeysSearchPostingAndUploadValidation() throws Exception {
        autopilotController.autopilot();
        verify(autopilot).queue(7L, 10L);

        AutopilotService.Pack pack = mock(AutopilotService.Pack.class);
        when(autopilot.packForOffer(10L, 1L)).thenReturn(Optional.of(pack));
        when(autopilot.packForOffer(10L, 2L)).thenReturn(Optional.empty());
        assertThat(autopilotController.autopilotPackForOffer(1L).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(autopilotController.autopilotPackForOffer(2L).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(autopilotController.dismissPack(3L).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        when(autopilot.sendDraft(eq(7L), eq(10L), eq(4L), any())).thenReturn(mock(ContactInteractionDto.class));
        autopilotController.sendDraft(4L, null);
        AiAutopilotController.SendDraftRequest sdr = new AiAutopilotController.SendDraftRequest("Sub", "Body", true, true, true, DocumentLanguage.EN);
        assertThat(sdr.toString()).doesNotContain("Body");
        autopilotController.sendDraft(4L, sdr);
        assertThat(autopilotController.dismissDraft(4L).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        autopilotController.inboxWatcher();
        autopilotController.renewInboxAddress(null);
        autopilotController.disableInboxAddress(null);
        controller.status();
        controller.setKey(mock(AiDtos.OwnKey.class));
        controller.setTaskModels(mock(AiDtos.TaskModels.class));
        controller.removeKey(null);

        AiController.BriefRequest brief = new AiController.BriefRequest("Java Paris");
        assertThat(brief.toString()).doesNotContain("Java");
        assertThat(new AiController.BriefRequest(null).toString()).contains("length=0");
        controller.offerBrief(brief);

        AiController.SearchRequest sr = new AiController.SearchRequest("Kafka");
        assertThat(sr.toString()).doesNotContain("Kafka");
        assertThat(new AiController.SearchRequest(null).toString()).contains("length=0");
        controller.search(sr);

        AiController.PostingRequest pr = new AiController.PostingRequest("Mission text");
        assertThat(pr.toString()).doesNotContain("Mission");
        controller.posting(pr);

        MultipartFile empty = new MockMultipartFile("file", "cv.pdf", "application/pdf", new byte[0]);
        MultipartFile big = mock(MultipartFile.class);
        when(big.isEmpty()).thenReturn(false);
        when(big.getSize()).thenReturn((long) ProfileImportAiService.FILE_MAX_BYTES + 1L);
        assertThatThrownBy(() -> controller.profileImport(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.profileImport(empty)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.profileImport(big)).isInstanceOf(IllegalArgumentException.class);
        MultipartFile okCv = new MockMultipartFile("file", "cv.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8));
        controller.profileImport(okCv);
        verify(profileImports).read(eq(7L), eq("cv.pdf"), any());

        assertThatThrownBy(() -> controller.postingPdf(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.postingPdf(empty)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.postingPdf(big)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void delegatesProjectAiDossierCvRewriteProspectionAndVerdictWithDefaultLanguages() {
        AiController.FitRequest fitNull = new AiController.FitRequest(1L, null, "remote");
        assertThat(fitNull.toString()).doesNotContain("remote");
        controller.fit(fitNull);
        controller.fit(new AiController.FitRequest(1L, DocumentLanguage.EN, null));

        controller.negotiation(1L, null);
        controller.negotiation(1L, DocumentLanguage.EN);
        controller.interview(1L, null);
        controller.interview(1L, DocumentLanguage.EN);

        AiController.DebriefRequest dr = new AiController.DebriefRequest("Good talk");
        assertThat(dr.toString()).doesNotContain("Good");
        assertThat(new AiController.DebriefRequest(null).toString()).contains("0 characters");
        controller.debrief(1L, null, dr);
        controller.debrief(1L, DocumentLanguage.EN, dr);

        AiController.MessageRequest mr = new AiController.MessageRequest(1L, MessageAiService.Kind.APPLICATION, null, "notes");
        assertThat(mr.toString()).doesNotContain("notes");
        controller.message(mr);
        controller.message(new AiController.MessageRequest(1L, MessageAiService.Kind.FOLLOW_UP, DocumentLanguage.EN, null));

        AiController.PolishRequest pol = new AiController.PolishRequest("Sub", "Body", null);
        assertThat(pol.toString()).doesNotContain("Body");
        controller.polish(pol);
        controller.polish(new AiController.PolishRequest("Sub", "Body", MessageAiService.Tone.FORMAL));

        AiController.Question q = new AiController.Question("How?");
        assertThat(q.toString()).doesNotContain("How");
        controller.chat(1L);
        controller.ask(1L, q);
        controller.clearChat(1L);

        ActivityReportService.PdfFile pdf = new ActivityReportService.PdfFile("cv.pdf", new byte[] {1});
        when(dossiers.pdf(7L, 10L, 1L, DossierLayout.NAMED, DocumentLanguage.FR)).thenReturn(pdf);
        when(dossiers.offerPdf(7L, 10L, 2L, DossierLayout.NAMED, DocumentLanguage.FR)).thenReturn(pdf);
        when(dossiers.postingPdf(7L, 10L, "p", DossierLayout.NAMED, DocumentLanguage.FR)).thenReturn(pdf);
        when(cvRewrites.file(eq(7L), eq(10L), any(), any())).thenReturn(pdf);
        assertThat(cvController.dossier(1L, DossierLayout.NAMED, DocumentLanguage.FR).getBody()).containsExactly(1);
        cvController.reviewDossier(1L, DocumentLanguage.FR, false);
        cvController.reviewOfferDossier(2L, DocumentLanguage.FR, false);
        cvController.reviewPostingDossier(DocumentLanguage.FR, false, new AiController.PostingRequest("p"));
        assertThat(cvController.offerDossier(2L, DossierLayout.NAMED, DocumentLanguage.FR).getBody()).containsExactly(1);
        assertThat(cvController.postingDossier(DossierLayout.NAMED, DocumentLanguage.FR, new AiController.PostingRequest("p")).getBody())
            .containsExactly(1);

        cvController.refineCv(new AiCvController.RefineRequest("txt", CvRewriteAiService.Refinement.SHORTER, null, null, null, null));
        cvController.refineCv(new AiCvController.RefineRequest("txt", CvRewriteAiService.Refinement.SHORTER, null, List.of("a"), null, DocumentLanguage.EN));
        cvController.cvQuestions(new AiCvController.QuestionsRequest(null, null));
        cvController.cvQuestions(new AiCvController.QuestionsRequest(List.of(new AiCvController.QuestionBlock("k", "t")), DocumentLanguage.EN));

        cvController.rewriteCv(new AiCvController.CvRewriteRequest("Lead", CvRewriteAiService.Style.CONCISE, null, true));
        cvController.rewriteCv(new AiCvController.CvRewriteRequest("Lead", CvRewriteAiService.Style.CONCISE, DocumentLanguage.EN, false));
        assertThat(cvController.rewrittenCv(DossierLayout.NAMED, DocumentLanguage.FR, DossierFormat.PDF,
            mock(CvRewriteAiService.Reviewed.class)).getBody()).containsExactly(1);
        assertThat(cvController.approveCv(mock(CvRewriteAiService.Approved.class)).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        AiController.RateRequest rr = new AiController.RateRequest("Lead", "Java", WorkMode.HYBRID, 2, "Paris", 6, "secret", null);
        assertThat(rr.toString()).doesNotContain("secret");
        controller.rate(rr);
        controller.rate(new AiController.RateRequest("Lead", "Java", WorkMode.REMOTE, 5, "Paris", 6, "d", DocumentLanguage.EN));
        controller.availability(null);
        controller.availability(DocumentLanguage.EN);

        assertThat(new AiController.ProspectionRequest("s", "b", null, null).contactIds()).isNull();
        controller.prospection(new AiController.ProspectionRequest("s", "b", List.of(1L), null));
        controller.prospection(new AiController.ProspectionRequest("s", "b", List.of(1L), DocumentLanguage.EN));
        controller.pack(2L, ApplicationPackAiService.Channel.ESN_EMAIL, null);
        controller.pack(2L, ApplicationPackAiService.Channel.ESN_EMAIL, DocumentLanguage.EN);
        controller.packProject(1L, ApplicationPackAiService.Channel.ESN_EMAIL, null);
        controller.packProject(1L, ApplicationPackAiService.Channel.ESN_EMAIL, DocumentLanguage.EN);

        when(triage.stored(10L, 2L)).thenReturn(Optional.of(mock(OfferTriageAiService.Verdict.class)));
        when(triage.stored(10L, 3L)).thenReturn(Optional.empty());
        assertThat(controller.verdict(2L).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(controller.verdict(3L).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        controller.triage(2L, null);
        controller.triage(2L, DocumentLanguage.EN);
    }
}
