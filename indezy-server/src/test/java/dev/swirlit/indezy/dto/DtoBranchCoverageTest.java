package dev.swirlit.indezy.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DtoBranchCoverageTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void globalSearchResultDtoCoercesNullListsToEmpty() {
        GlobalSearchResultDto empty = new GlobalSearchResultDto(
            null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null);
        assertThat(empty.projects()).isEmpty();
        assertThat(empty.clients()).isEmpty();
        assertThat(empty.contacts()).isEmpty();
        assertThat(empty.notes()).isEmpty();
        assertThat(empty.members()).isEmpty();
        assertThat(empty.posts()).isEmpty();
        assertThat(empty.messages()).isEmpty();
        assertThat(empty.invoices()).isEmpty();
        assertThat(empty.quotes()).isEmpty();
        assertThat(empty.expenses()).isEmpty();
        assertThat(empty.sources()).isEmpty();
        assertThat(empty.purchaseOrders()).isEmpty();
        assertThat(empty.trainings()).isEmpty();
        assertThat(empty.documents()).isEmpty();
        assertThat(empty.interactions()).isEmpty();
        assertThat(empty.cvProfiles()).isEmpty();
        assertThat(empty.emailTemplates()).isEmpty();
        assertThat(empty.communities()).isEmpty();
        assertThat(empty.events()).isEmpty();
        assertThat(empty.ideas()).isEmpty();
    }

    @Test
    void workspaceImportFileIsEmptyAndHasBillingDataDetectEverySection() throws Exception {
        WorkspaceImportFile empty = mapper.readValue("{}", WorkspaceImportFile.class);
        assertThat(empty.isEmpty()).isTrue();
        assertThat(empty.hasBillingData()).isFalse();

        WorkspaceImportFile blankBilling = mapper.readValue("{\"billing\":{\"legalName\":\"   \"}}", WorkspaceImportFile.class);
        assertThat(blankBilling.hasBillingData()).isFalse();
        assertThat(blankBilling.isEmpty()).isTrue();

        List<String> nonEmptySnippets = List.of(
            "{\"sources\":[{\"name\":\"A\"}]}",
            "{\"clients\":[{\"companyName\":\"A\"}]}",
            "{\"contacts\":[{\"firstName\":\"A\"}]}",
            "{\"seasons\":[{\"name\":\"A\"}]}",
            "{\"projects\":[{\"role\":\"A\"}]}",
            "{\"projectNotes\":[{\"content\":\"A\"}]}",
            "{\"billing\":{\"legalName\":\"Acme\"}}",
            "{\"invoices\":[{\"number\":\"F1\",\"lines\":[]}]}",
            "{\"quotes\":[{\"number\":\"D1\",\"lines\":[]}]}",
            "{\"expenses\":[{\"label\":\"Train\"}]}",
            "{\"activityReports\":[{\"year\":2026,\"month\":1}]}",
            "{\"purchaseOrders\":[{\"number\":\"PO1\",\"amendments\":[]}]}",
            "{\"contactInteractions\":[{\"summary\":\"Hi\"}]}",
            "{\"contactRelations\":[{\"note\":\"Rel\"}]}",
            "{\"experiences\":[{\"employer\":\"A\"}]}",
            "{\"educations\":[{\"school\":\"A\"}]}",
            "{\"trainings\":[{\"title\":\"A\"}]}",
            "{\"cvProfiles\":[{\"name\":\"A\"}]}",
            "{\"testimonials\":[{\"authorName\":\"A\"}]}",
            "{\"emailTemplates\":[{\"name\":\"A\"}]}",
            "{\"pipelineTemplates\":[{\"name\":\"A\",\"steps\":[]}]}",
            "{\"offerSearches\":[{\"name\":\"A\"}]}"
        );
        for (String snippet : nonEmptySnippets) {
            WorkspaceImportFile f = mapper.readValue(snippet, WorkspaceImportFile.class);
            assertThat(f.isEmpty()).as(snippet).isFalse();
        }
    }

    @Test
    void coversNullListCompactConstructorsAndBillingIdentityValidationBranches() {
        var summary = new CompanyReputationDtos.CompanySummary(
            "name:acme", "Acme", null, null, 0, 0, 0, null, null, null, null, null, 0,
            null, null, null, null, 0, null, false, null);
        assertThat(summary.topRedFlags()).isEmpty();

        var profile = new CompanyReputationDtos.CompanyProfile(summary, null, null, null, null, null, null, null, null);
        assertThat(profile.tjmBrackets()).isEmpty();
        assertThat(profile.reviews()).isEmpty();
        assertThat(profile.externalLinks()).isEmpty();

        var leaderboards = new CompanyReputationDtos.Leaderboards(null, null, null, null);
        assertThat(leaderboards.fastestPaying()).isEmpty();
        assertThat(leaderboards.topRatedClients()).isEmpty();
        assertThat(leaderboards.mostTransparentEsns()).isEmpty();
        assertThat(leaderboards.redFlagWatchlist()).isEmpty();

        var brief = new CompanyReputationDtos.ReputationBrief(false, false, 0, null, null, null, null);
        assertThat(brief.strengths()).isEmpty();
        assertThat(brief.watchOuts()).isEmpty();
        assertThat(brief.interviewQuestions()).isEmpty();

        var portal = new MissionPortalDtos.PublicPortal(
            "Portal", null, "Lead", "Acme", null, null, true, true, true, true, true, null, null, null, null);
        assertThat(portal.cras()).isEmpty();
        assertThat(portal.invoices()).isEmpty();
        assertThat(portal.purchaseOrders()).isEmpty();
        assertThat(portal.complianceDocuments()).isEmpty();

        var pub = new PublicProfileDto(
            "A", "B", null, null, null, null, List.of(), List.of(), null, null, null, null, false,
            null, null, null, null, null, false);
        assertThat(pub.certifications()).isEmpty();
        assertThat(pub.testimonials()).isEmpty();
        assertThat(pub.experiences()).isEmpty();
        assertThat(pub.educations()).isEmpty();

        // BillingIdentityDto: blank header, blank accentColor, blank quoteAccentColor -> normalized to null; non-hex quoteAccentColor -> readable true
        var blankColors = new BillingIdentityDto(
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            "   ", null, null, null, null, null, null, null, null, null, null, null, "   ",
            null, null, null, null, null, null, null, "   ", null, null, null, null, null, null,
            null, null, null, null, null, null, null, null);
        assertThat(blankColors.header()).isNull();
        assertThat(blankColors.accentColor()).isNull();
        assertThat(blankColors.quoteAccentColor()).isNull();
        assertThat(blankColors.isQuoteAccentReadable()).isTrue();

        var badHexQuote = new BillingIdentityDto(
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, "not-hex", null, null, null, null, null, null,
            null, null, null, null, null, null, null, null);
        assertThat(badHexQuote.isQuoteAccentReadable()).isTrue();
    }

    @Test
    void coversNetworkReviewInterviewBriefCvProfileAndProspectionSequenceNullGuards() {
        var review = new NetworkReviewDtos.Review(
            1L, null, null, null, 4, 4, true, null, null, null, null, null, null, null, null, null, null,
            null, "text", null, null, null, 2026, 1, null, null, false, false, 0L, false, null, true);
        assertThat(review.processTags()).isEmpty();

        var mine = new NetworkReviewDtos.Mine(
            1L, null, null, null, 4, 4, null, null, null, null, null, null, null, null, null, null, null,
            null, "text", null, null, null, null, null, null, null, null, false, false, null, null, null);
        assertThat(mine.processTags()).isEmpty();
        assertThat(mine.heldReasons()).isEmpty();

        var iAvg = new NetworkReviewDtos.InterviewAverages(null, null, null, null, null, null);
        assertThat(iAvg.tagCounts()).isEmpty();

        var company = new NetworkReviewDtos.Company(
            "Acme", null, 0, null, null, null, null, null, false, false, null, 0, 0, 0, null, null, null, null);
        assertThat(company.reviews()).isEmpty();
        assertThat(company.tjmBrackets()).isEmpty();

        var held = new NetworkReviewDtos.Held(1L, null, "Acme", null, null, null, 4, 4, "txt", null, null, null, null, null, null);
        assertThat(held.reasons()).isEmpty();
        assertThat(held.toString()).contains("Held[id=1");

        var polishNull = new NetworkReviewDtos.PolishRequest(null, null, null, null);
        assertThat(polishNull.toString()).isEqualTo("PolishRequest[len=0]");
        var polishResp = new NetworkReviewDtos.PolishResponse(false, null, "t", null, null, null);
        assertThat(polishResp.detectedReasons()).isEmpty();

        var snippet = new InterviewBriefDtos.PeerReviewSnippet(4, 4, null, null, null, "t", null);
        assertThat(snippet.processTags()).isEmpty();
        var insight = new InterviewBriefDtos.PeerInterviewInsight("Acme", null, 1, 4.0, null, null);
        assertThat(insight.tagCounts()).isEmpty();
        assertThat(insight.snippets()).isEmpty();
        var brief = new InterviewBriefDtos.InterviewBrief(
            1L, "Dev", null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, List.of(), List.of(), null, null, null);
        assertThat(brief.cvs()).isEmpty();
        assertThat(brief.peerInsights()).isEmpty();

        assertThat(new CvProfileDtos.OrderRequest(null).ids()).isNull();
        assertThat(new CvProfileDtos.OrderRequest(List.of(1L, 2L)).ids()).containsExactly(1L, 2L);
        var facts = new CvProfileDtos.Facts(null, null, null);
        assertThat(facts.skills()).isEmpty();
        assertThat(facts.certifications()).isEmpty();
        assertThat(facts.items()).isEmpty();

        var createSeq = new ProspectionSequenceDtos.CreateSequenceRequest("Camp", null, null);
        assertThat(createSeq.steps()).isEmpty();
        assertThat(createSeq.contactIds()).isEmpty();
        var seqView = new ProspectionSequenceDtos.SequenceView(1L, "Camp", null, null);
        assertThat(seqView.steps()).isEmpty();
        assertThat(seqView.recipients()).isEmpty();

        var emptyCors = new dev.swirlit.indezy.config.CorsProperties(null, null, null, false);
        assertThat(emptyCors.allowedOrigins()).isEmpty();
        assertThat(emptyCors.allowedMethods()).isEmpty();
        assertThat(emptyCors.allowedHeaders()).isEmpty();

        assertThat(new NetworkMessageDtos.NewGroup("Team", null).handles()).isNull();
        assertThat(new NetworkMessageDtos.NewMembers(null).handles()).isNull();
        var msg = new NetworkMessageDtos.Message(1L, true, null, "hi", null, false, false, false, null,
            List.of(), null, null, null, null, null);
        assertThat(msg.files()).isEmpty();
    }

    @Test
    void coversBatch22aNullListAndStringCompactConstructors() {
        var aiStatus = new dev.swirlit.indezy.ai.AiDtos.Status(true, null, false, null, java.util.Map.of(), 0.0, 1.0, null, null);
        assertThat(aiStatus.chosen()).isEmpty();
        assertThat(new dev.swirlit.indezy.ai.AiDtos.TaskModels(null).models()).isEmpty();

        var quote = new QuoteDtos.Quote(1L, "D1", null, false, 1L, "Acme", null, null, null, 30, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, false);
        assertThat(quote.lines()).isEmpty();
        assertThat(new QuoteDtos.Draft(1L, null, null, null, null, null, null, null, null).lines()).isNull();

        var cfMonth = new CashflowDtos.CashflowMonth("2026-01", null, null, null, null, null, null, null, null, null, null);
        assertThat(cfMonth.items()).isEmpty();
        var cfForecast = new CashflowDtos.CashflowForecast(12, null, "SASU", false, null, null, null, null, null, 0, null, null);
        assertThat(cfForecast.timeline()).isEmpty();

        var dossier = new DossierDto("Ada", "Dev", "Paris", List.of(), "Bio", List.of(), List.of(), List.of(), List.of(),
            null, null, null, null);
        assertThat(dossier.positions()).isEmpty();
        assertThat(dossier.education()).isEmpty();

        var inv = new InvoiceDtos.Invoice(1L, null, "F1", null, false, null, null, null, null, 1L, "Acme", null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null);
        assertThat(inv.lines()).isEmpty();
        assertThat(new InvoiceDtos.Draft(1L, null, null, null, null, null, null, null, null, null, null, null).lines()).isNull();

        var msSummary = new ForfaitTrackingDtos.MilestoneSummary(null, null, null, null, null, false, null);
        assertThat(msSummary.milestones()).isEmpty();
        var ttSummary = new ForfaitTrackingDtos.TimeTrackingSummary(null, null, null, null, null, "OK", null);
        assertThat(ttSummary.entries()).isEmpty();

        var analysis = new ContractAnalysisDtos.AnalysisResult("c.pdf", false, null, null, null, null, "ok");
        assertThat(analysis.findings()).isEmpty();
        var applyResp = new ContractAnalysisDtos.ApplyResponse(null, null);
        assertThat(applyResp.project()).isNull();

        var openData = new ExternalBenchmarksDtos.OpenDataProfile(
            "123456789", "Acme", null, null, null, null, null, null, null, false, false, null, null);
        assertThat(openData.idccCodes()).isEmpty();
        var bench = new ExternalBenchmarksDtos.Benchmarks(1L, "Acme", null, openData, null, null, null);
        assertThat(bench.links()).isEmpty();

        assertThat(new StepChecklistItemDto(null, false).label()).isNull();
        assertThat(new StepChecklistItemDto("Line 1\n\n  Line 2 ", true).label()).isEqualTo("Line 1 Line 2");

        var logView = new MissionLogDtos.EntryView(1L, 2L, null, "Did stuff", null, false, 0L, null);
        assertThat(logView.impactTags()).isEmpty();
        var synth = new MissionLogDtos.SynthesisResponse(false, 0, null, null);
        assertThat(synth.bullets()).isEmpty();

        var subView = new SubcontractingDtos.SubcontractorView(
            1L, 2L, null, null, "Partner", null, null, null, null, null, null, null, 0L);
        assertThat(subView.entries()).isEmpty();
        var subSummary = new SubcontractingDtos.SubcontractingSummary(null, null, null, null, null);
        assertThat(subSummary.subcontractors()).isEmpty();
    }

    @Test
    void coversBatch25bSingleBranchDtos() throws Exception {
        assertThat(new BookingDtos.Settings(true, "Call", 30, 0, 1, 14, null).windows()).isNull();
        assertThat(new BulkDeleteRequest(null).ids()).isNull();
        assertThat(new ComplianceDtos.PackRequest("Acme", null, 14).documentIds()).isNull();
        assertThat(new ContractChecksRequest(null).checks()).isNull();
        assertThat(new NetworkMeetupDtos.NewMeetup("Meetup", null, null, null, true, null, null, null, null).tags()).isEmpty();
        assertThat(new OfferBulkImportRequest(null).offerIds()).isNull();
        assertThat(new OfferClusterDtos.Detail("k", 1, 1, null, null, null, null, null, null, null).siblings()).isEmpty();
        var offer = new OfferDto(
            1L, null, null, null, "Dev", null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, false, false, false, false, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        assertThat(offer.alsoOn()).isEmpty();
        assertThat(new PipelineTemplateDto.Step("Intro", null).checklist()).isEmpty();
        assertThat(new PipelineTemplateStepsRequest("T", null, null).steps()).isNull();
        assertThat(new ProjectBulkUpdateRequest(null, ProjectBulkUpdateRequest.Action.ARCHIVE, null, null, null, null, null)
            .projectIds()).isNull();
        assertThat(new PublicProfileSettingsDto(true, "   ").slug()).isNull();
        var support = new SupportDtos.Request(1L, null, "Subj", "Desc", null, null, null, null, null, null, null, null);
        assertThat(support.attachments()).isEmpty();
        assertThat(new VoiceCaptureDtos.ClientProposal(null, "Acme", null, true, null).candidates()).isEmpty();
        assertThat(new WebhookDtos.Write("https://example.com/hook", null, true).events()).isNull();
        WorkspaceImportFile allNullBilling = mapper.readValue("{\"billing\":{}}", WorkspaceImportFile.class);
        assertThat(allNullBilling.hasBillingData()).isFalse();

        // GlobalSearchResultDto 7-arg convenience constructor & Hit 5-arg constructor
        var shortSearch = new GlobalSearchResultDto(List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        assertThat(shortSearch.invoices()).isEmpty();
        var hit = new GlobalSearchResultDto.Hit(1L, "Lead", "Acme", "excerpt", 2L);
        assertThat(hit.handle()).isNull();
        assertThat(hit.toString()).isEqualTo("Hit[id=1]");

        // Remaining missed classes & convenience constructors (Batch 28A)
        assertThat(new dev.swirlit.indezy.config.SchedulingConfig()).isNotNull();
        var twoFactor = new TwoFactorSetupDto("SECRET", "otpauth://totp/indezy");
        assertThat(twoFactor.getRecoveryCodes()).isEmpty();
        var poAlert = new DashboardStatsDto.PurchaseOrderAlert(
            1L, 2L, "Lead", "PO-1", 80, java.math.BigDecimal.TEN, false);
        assertThat(poAlert.getPeriodEnd()).isNull();
        var billed = new DashboardStatsDto.BilledDays(2026, 40.0, 200, 190);
        assertThat(billed.submitted()).isZero();

        // Batch 30B: remaining DTO secondary constructors & privacy-safe toString()
        var pubPage = new BookingDtos.PublicPage("Ada", "Call", 30, "Europe/Paris", List.of());
        assertThat(pubPage.location()).isNull();
        var pubDoc = new ComplianceDtos.PublicDocument(1L, null, "KBIS", "kbis.pdf", null, null);
        assertThat(pubDoc.sizeBytes()).isZero();
        var dossier = new DossierDto("Ada", "Lead", "Paris", List.of(), "Bio", List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), null, null);
        assertThat(dossier.toString()).isEqualTo("DossierDto[missions=0, positions=0]");
        var commPage = new NetworkCommunityDtos.Page(null, List.of(), true);
        assertThat(commPage.pinnedPostId()).isNull();
        var standing = new NetworkInvitationDtos.ContactStanding(null, null, "ada");
        assertThat(standing.invitationId()).isNull();
        var party = new NetworkModerationDtos.Party(5L, "Ada", "ada");
        assertThat(party.toString()).isEqualTo("Party[accountId=5]");
        var sanctioned = new NetworkModerationDtos.SanctionedMember(5L, "ada", "Ada", true, null, null);
        assertThat(sanctioned.toString()).isEqualTo("SanctionedMember[accountId=5, banned=true]");
    }
}
