package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.ai.KeptCvAiService;
import dev.swirlit.indezy.ai.KeptCvController;
import dev.swirlit.indezy.dto.BookingDtos;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.mapper.ClientMapper;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.push.PushService;
import dev.swirlit.indezy.realtime.NetworkEventRelay;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ActivityReportEmails;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.BookingService;
import dev.swirlit.indezy.service.CommuteService;
import dev.swirlit.indezy.service.OpportunityMapService;
import dev.swirlit.indezy.service.ProfessionalKilometresService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ControllerAndRealtimeBranchTest {

    @Test
    void coversRecordCompactConstructorsClientMapperAndControllerGuards() {
        assertThat(new KeptCvController.KeptRequest(null).paragraphs()).isEmpty();
        assertThat(new KeptCvController.KeptRequest(List.of(new KeptCvAiService.Kept(0, "old", "new"))).paragraphs()).hasSize(1);

        assertThat(new SourceController.BulkDeleteRequest(null).ids()).isEmpty();
        assertThat(new SourceController.BulkDeleteRequest(List.of(1L)).ids()).containsExactly(1L);

        // ClientMapper.averageDailyRate filters null and zero daily rates
        ClientMapper mapper = new ClientMapper() {
            @Override
            public dev.swirlit.indezy.dto.ClientDto toDto(Client client) {
                return null;
            }

            @Override
            public Client toEntity(dev.swirlit.indezy.dto.ClientDto dto) {
                return null;
            }

            @Override
            public void updateEntity(dev.swirlit.indezy.dto.ClientDto dto, Client client) {
            }
        };
        Project nullRate = new Project();
        Project zeroRate = new Project();
        zeroRate.setDailyRate(0);
        Project positiveRate = new Project();
        positiveRate.setDailyRate(650);
        Client client = new Client();
        client.setProjects(List.of(nullRate, zeroRate, positiveRate));
        assertThat(mapper.averageDailyRate(client)).isEqualTo(650.0);

        // ActivityReportController.setValidator with null request
        ActivityReportService reportService = mock(ActivityReportService.class);
        ActivityReportController reportController = new ActivityReportController(
            reportService, mock(ActivityReportEmails.class), mock(AccessGuard.class));
        reportController.setValidator(7L, 2026, 11, null);
        verify(reportService).setValidator(7L, YearMonth.of(2026, 11), null, null);

        // CommuteController.exportKilometres year range checks
        CommuteController commuteController = new CommuteController(
            mock(CommuteService.class), mock(AccessGuard.class),
            mock(ProfessionalKilometresService.class), mock(OpportunityMapService.class));
        assertThatThrownBy(() -> commuteController.exportKilometres(1L, 1999, DocumentLanguage.FR))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> commuteController.exportKilometres(1L, 2101, DocumentLanguage.FR))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void coversPublicBookingRateLimitsAndNetworkEventsWithAndWithoutTransaction() {
        BookingService bookings = mock(BookingService.class);
        when(bookings.icsByCancelToken("tok")).thenReturn("BEGIN:VCALENDAR");
        when(bookings.cancelByToken("tok")).thenReturn(mock(BookingDtos.Confirmation.class));
        PublicBookingController bookingController = new PublicBookingController(bookings);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.77");

        for (int i = 0; i < 60; i++) {
            assertThat(bookingController.downloadIcs("tok", req).getStatusCode().value()).isEqualTo(200);
        }
        assertThatThrownBy(() -> bookingController.downloadIcs("tok", req)).isInstanceOf(TooManyRequestsException.class);

        for (int i = 0; i < 20; i++) {
            bookingController.cancelByToken("tok", req);
        }
        assertThatThrownBy(() -> bookingController.cancelByToken("tok", req)).isInstanceOf(TooManyRequestsException.class);

        // NetworkEvents: both outside a transaction (direct) and inside an active transaction (afterCommit)
        NetworkEventRelay relay = mock(NetworkEventRelay.class);
        PushService push = mock(PushService.class);
        NetworkEvents events = new NetworkEvents(relay, push);
        events.notice(1L);
        verify(relay).send(any(), any());
        verify(push).notify(any(), any(), any(), any());

        TransactionSynchronizationManager.initSynchronization();
        try {
            events.notice(2L);
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        verify(relay, org.mockito.Mockito.times(2)).send(any(), any());
        verify(push, org.mockito.Mockito.times(2)).notify(any(), any(), any(), any());
    }

    @Test
    void coversBatch25bSingleBranchControllersMailPropertiesAndUserMapper() {
        // AccountSecurityController.signOut with no session id in security context
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        AccountSecurityController securityController = new AccountSecurityController(
            mock(dev.swirlit.indezy.service.AccountSessionService.class),
            mock(dev.swirlit.indezy.service.AccountEventService.class),
            mock(dev.swirlit.indezy.service.ApiTokenService.class));
        assertThatThrownBy(securityController::signOut)
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // BookingController.convert with null request body
        BookingService bookingService = mock(BookingService.class);
        AccessGuard accessGuard = mock(AccessGuard.class);
        when(accessGuard.requireWorkspace(null)).thenReturn(7L);
        BookingController bookingController = new BookingController(bookingService, accessGuard);
        bookingController.convert(42L, null);
        verify(bookingService).convertToCrm(7L, 42L, new BookingDtos.ConvertRequest(false, null));

        // ComplianceController.upload with label > 100 chars
        ComplianceController complianceController = new ComplianceController(
            mock(dev.swirlit.indezy.service.ComplianceDocumentService.class),
            mock(dev.swirlit.indezy.service.CompliancePackService.class),
            accessGuard);
        assertThatThrownBy(() -> complianceController.upload(null, null, "x".repeat(101), null, null))
            .isInstanceOf(IllegalArgumentException.class);

        // ContactEmailPages.escape(null)
        assertThat(ContactEmailPages.escape(null)).isEmpty();

        // GlobalSearchController.search(null, null)
        dev.swirlit.indezy.service.GlobalSearchService globalSearch = mock(dev.swirlit.indezy.service.GlobalSearchService.class);
        GlobalSearchController searchController = new GlobalSearchController(globalSearch, accessGuard);
        searchController.search(null, null);
        verify(globalSearch).search(7L, null, null);

        // NetworkPostController.missionMatches when workspaceOrNull returns null
        AccessGuard failingGuard = mock(AccessGuard.class);
        when(failingGuard.requireWorkspace(null)).thenReturn(null);
        NetworkPostController postController = new NetworkPostController(
            mock(dev.swirlit.indezy.service.NetworkPostService.class),
            mock(dev.swirlit.indezy.service.NetworkCommentService.class),
            mock(dev.swirlit.indezy.service.NetworkTagService.class),
            mock(dev.swirlit.indezy.service.NetworkDraftService.class),
            mock(dev.swirlit.indezy.service.NetworkConfidentialityService.class),
            mock(dev.swirlit.indezy.service.NetworkPollService.class),
            mock(dev.swirlit.indezy.service.NetworkPipelineService.class),
            mock(dev.swirlit.indezy.service.NetworkForYouService.class),
            failingGuard,
            mock(dev.swirlit.indezy.service.NetworkFeedService.class),
            mock(dev.swirlit.indezy.service.NetworkAnalyticsService.class));
        assertThat(postController.missionMatches(List.of(1L))).isEmpty();

        // OfferController.cluster when optional clusteringService is null
        OfferController offerController = new OfferController(
            mock(dev.swirlit.indezy.service.OfferSearchService.class),
            mock(dev.swirlit.indezy.service.OfferStateService.class),
            mock(dev.swirlit.indezy.service.OfferImportService.class),
            mock(dev.swirlit.indezy.service.OfferApplicationService.class),
            mock(dev.swirlit.indezy.service.OfferBulkService.class),
            mock(dev.swirlit.indezy.service.OfferLinkService.class),
            mock(dev.swirlit.indezy.service.OfferTrendService.class),
            mock(dev.swirlit.indezy.service.SkillsGapService.class),
            mock(dev.swirlit.indezy.service.TrainingCatalog.class),
            mock(dev.swirlit.indezy.service.OfferPublisherInsightService.class),
            mock(dev.swirlit.indezy.service.OfferMarketService.class),
            accessGuard);
        assertThatThrownBy(() -> offerController.cluster(1L, null))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // ProfileCvController.keep with oversized file
        ProfileCvController cvController = new ProfileCvController(mock(dev.swirlit.indezy.service.ProfileCvService.class), accessGuard);
        org.springframework.web.multipart.MultipartFile bigFile = mock(org.springframework.web.multipart.MultipartFile.class);
        when(bigFile.getSize()).thenReturn((long) dev.swirlit.indezy.model.ProfileCv.MAX_BYTES + 1);
        assertThatThrownBy(() -> cvController.keep(bigFile)).isInstanceOf(IllegalArgumentException.class);

        // PublicCalendarController.feed rate limit exceeded
        dev.swirlit.indezy.service.CalendarIcsService calSvc = mock(dev.swirlit.indezy.service.CalendarIcsService.class);
        when(calSvc.exportByFeedToken("tok")).thenReturn("BEGIN:VCALENDAR");
        PublicCalendarController calController = new PublicCalendarController(calSvc);
        MockHttpServletRequest calReq = new MockHttpServletRequest();
        calReq.setRemoteAddr("198.51.100.88");
        for (int i = 0; i < 60; i++) {
            assertThat(calController.feed("tok", calReq).getStatusCode().value()).isEqualTo(200);
        }
        assertThatThrownBy(() -> calController.feed("tok", calReq)).isInstanceOf(TooManyRequestsException.class);

        // PublicTestimonialController.answer with null optional emails sender
        dev.swirlit.indezy.service.TestimonialService testSvc = mock(dev.swirlit.indezy.service.TestimonialService.class);
        PublicTestimonialController testController = new PublicTestimonialController(testSvc);
        testController.answer("tok", null);
        verify(testSvc).answer("tok", null);

        // MailProperties.replies with null inboundSecret
        dev.swirlit.indezy.mail.MailProperties props = new dev.swirlit.indezy.mail.MailProperties(
            "re_key", "from@indezy.test", "https://indezy.test", "https://api.resend.com", "replies.test", null, "");
        assertThat(props.replies()).isFalse();

        // UserMapper.replaceLists skipping null SkillDetail entries
        dev.swirlit.indezy.mapper.UserMapper userMapper = new dev.swirlit.indezy.mapper.UserMapperImpl();
        dev.swirlit.indezy.dto.UserDto userDto = new dev.swirlit.indezy.dto.UserDto();
        userDto.setSkills(List.of("Java"));
        java.util.Map<String, dev.swirlit.indezy.dto.SkillDetailDto> details = new java.util.HashMap<>();
        details.put("Java", null);
        userDto.setSkillDetails(details);
        dev.swirlit.indezy.model.User user = new dev.swirlit.indezy.model.User();
        userMapper.replaceLists(userDto, user);
        assertThat(user.getSkillDetails()).isEmpty();
    }

    @Test
    void coversBatch26bControllerEndpointsAndNetworkMessageDtoConstructors() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
            new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(99L, null, List.of()));
        AccessGuard accessGuard = mock(AccessGuard.class);
        when(accessGuard.requireWorkspace(null)).thenReturn(7L);
        try {
            // AdminController uncovered endpoints
            dev.swirlit.indezy.admin.AdminService adminSvc = mock(dev.swirlit.indezy.admin.AdminService.class);
            AdminController adminCtrl = new AdminController(adminSvc, mock(dev.swirlit.indezy.service.HelpFeedbackService.class));
            adminCtrl.aiSpend("2026-11");
            adminCtrl.offerSites();
            adminCtrl.forceSignOut(5L, null);
            adminCtrl.resetTwoFactor(5L, null);
            adminCtrl.resendVerification(5L);
            verify(adminSvc).resendVerification(99L, 5L);

            // KeptCvController endpoints
            KeptCvAiService keptSvc = mock(KeptCvAiService.class);
            when(keptSvc.docx(7L, List.of())).thenReturn(new ActivityReportService.PdfFile("cv.docx", new byte[] {1, 2}));
            KeptCvController keptCtrl = new KeptCvController(keptSvc, accessGuard);
            keptCtrl.reviewProject(10L);
            keptCtrl.reviewOffer(11L);
            keptCtrl.reviewPosting(new dev.swirlit.indezy.ai.AiController.PostingRequest("Java mission"));
            keptCtrl.reviewPositioning(new KeptCvController.PositioningRequest("Lead Java"));
            keptCtrl.translate(DocumentLanguage.EN);
            assertThat(keptCtrl.docx(new KeptCvController.KeptRequest(List.of())).getStatusCode().value()).isEqualTo(200);

            // BookingController.ics
            BookingService bookSvc = mock(BookingService.class);
            when(bookSvc.ics(7L, 3L)).thenReturn("BEGIN:VCALENDAR");
            assertThat(new BookingController(bookSvc, accessGuard).ics(3L).getBody()).isEqualTo("BEGIN:VCALENDAR");

            // SourceController bulk-delete & merge
            dev.swirlit.indezy.service.SourceService srcSvc = mock(dev.swirlit.indezy.service.SourceService.class);
            SourceController srcCtrl = new SourceController(srcSvc, accessGuard);
            srcCtrl.bulkDeleteSources(new SourceController.BulkDeleteRequest(List.of(1L, 2L)));
            srcCtrl.mergeSource(1L, new SourceController.MergeRequest(2L));
            verify(srcSvc).merge(1L, 2L);

            // ForfaitTrackingController update/delete milestone & delete time entry
            dev.swirlit.indezy.service.ForfaitTrackingService forfaitSvc = mock(dev.swirlit.indezy.service.ForfaitTrackingService.class);
            ForfaitTrackingController forfaitCtrl = new ForfaitTrackingController(forfaitSvc, accessGuard);
            forfaitCtrl.updateMilestone(10L, 1L, null);
            forfaitCtrl.deleteMilestone(10L, 1L);
            forfaitCtrl.deleteTimeEntry(10L, 2L);
            verify(forfaitSvc).deleteTimeEntry(7L, 10L, 2L);

            // RecurringExpenseController list/update/delete/rotate/dismiss
            dev.swirlit.indezy.service.RecurringExpenseService recSvc = mock(dev.swirlit.indezy.service.RecurringExpenseService.class);
            RecurringExpenseController recCtrl = new RecurringExpenseController(recSvc, accessGuard);
            recCtrl.listRecurring();
            recCtrl.updateRecurring(1L, null);
            recCtrl.deleteRecurring(1L);
            recCtrl.rotateForwardingAddress();
            recCtrl.dismissForwarded(2L, null);
            verify(recSvc).dismissForwarded(7L, 2L, null);

            // SubcontractingController update/delete/deleteEntry
            dev.swirlit.indezy.service.SubcontractingService subSvc = mock(dev.swirlit.indezy.service.SubcontractingService.class);
            SubcontractingController subCtrl = new SubcontractingController(subSvc, accessGuard);
            subCtrl.update(10L, 1L, null);
            subCtrl.delete(10L, 1L);
            subCtrl.deleteEntry(10L, 1L, 2L);
            verify(subSvc).deleteEntry(7L, 10L, 1L, 2L);

            // NetworkModerationController sanctioned & liftSanction
            dev.swirlit.indezy.service.NetworkModerationService modSvc = mock(dev.swirlit.indezy.service.NetworkModerationService.class);
            NetworkModerationController modCtrl = new NetworkModerationController(modSvc, adminSvc);
            modCtrl.sanctioned();
            modCtrl.liftSanction(5L, null);
            verify(modSvc).liftSanction(99L, 5L, null);

            // OfferWordSuggestionController.dismiss & ProjectAttachmentController.rename (Batch 28A)
            dev.swirlit.indezy.service.OfferWordSuggestionService wordSvc =
                mock(dev.swirlit.indezy.service.OfferWordSuggestionService.class);
            OfferWordSuggestionController wordCtrl = new OfferWordSuggestionController(wordSvc, accessGuard);
            wordCtrl.dismiss(new OfferWordSuggestionController.DismissWordRequest("bank"), null);
            verify(wordSvc).dismissSuggestion(7L, "bank");

            dev.swirlit.indezy.service.ProjectAttachmentService attSvc =
                mock(dev.swirlit.indezy.service.ProjectAttachmentService.class);
            ProjectAttachmentController attCtrl = new ProjectAttachmentController(attSvc, accessGuard);
            attCtrl.rename(12L, new ProjectAttachmentController.RenameRequest("contract.pdf"));
            verify(attSvc).rename(12L, "contract.pdf", null);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }

        // NetworkMessageDtos secondary constructors and privacy-safe toString()
        assertThat(new dev.swirlit.indezy.dto.NetworkMessageDtos.Reply(1L, true, "hi", false).toString()).isEqualTo("Reply[id=1]");
        assertThat(new dev.swirlit.indezy.dto.NetworkMessageDtos.NewMessage("hi", 1L, 2L, List.of()).offerId()).isNull();
        assertThat(new dev.swirlit.indezy.dto.NetworkMessageDtos.Messaging(true, false).presence()).isNull();
        assertThat(new dev.swirlit.indezy.dto.NetworkMessageDtos.Messaging(true, false, true).requests()).isNull();
        assertThat(new dev.swirlit.indezy.dto.NetworkMessageDtos.Exported(4L, "bob", "hi", null, false).toString())
            .isEqualTo("Exported[conversationId=4]");
    }

    @Test
    void coversBatch28bWorkspaceAndPublicControllers() {
        AccessGuard accessGuard = mock(AccessGuard.class);
        when(accessGuard.requireWorkspace(any())).thenReturn(7L);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
            new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(99L, null, List.of()));
        try {
            // ContactController.importWorkspaceContacts
            var contactImport = mock(dev.swirlit.indezy.service.ContactImportService.class);
            var contactCtrl = new ContactController(mock(dev.swirlit.indezy.service.ContactService.class),
                contactImport, mock(dev.swirlit.indezy.service.ContactPrivacyService.class), accessGuard);
            var importReq = new dev.swirlit.indezy.dto.ContactImportRequest();
            importReq.setContent("first,last\nA,B");
            contactCtrl.importWorkspaceContacts(7L, importReq);
            verify(contactImport).importForFreelance(7L, "first,last\nA,B", null, null, null);

            // PublicMissionPortalController craPdf & invoicePdf
            var portalSvc = mock(dev.swirlit.indezy.service.MissionPortalService.class);
            var pdf = new ActivityReportService.PdfFile("doc.pdf", new byte[] {1, 2});
            when(portalSvc.craPdf("tok", 1L)).thenReturn(pdf);
            when(portalSvc.invoicePdf("tok", 2L)).thenReturn(pdf);
            var pubPortal = new PublicMissionPortalController(portalSvc);
            assertThat(pubPortal.craPdf("tok", 1L).getStatusCode().value()).isEqualTo(200);
            assertThat(pubPortal.invoicePdf("tok", 2L).getStatusCode().value()).isEqualTo(200);

            // MissionPortalController list & patch
            var portalCtrl = new MissionPortalController(portalSvc, accessGuard);
            portalCtrl.list(10L);
            portalCtrl.patch(10L, 1L, null);
            verify(portalSvc).patch(7L, 10L, 1L, null);

            // TestimonialController importRecommendation & renew
            var testiSvc = mock(dev.swirlit.indezy.service.TestimonialService.class);
            var testiEmails = mock(dev.swirlit.indezy.service.TestimonialRequestEmails.class);
            var testiRec = mock(dev.swirlit.indezy.dto.TestimonialDtos.Testimonial.class);
            when(testiRec.expiresAt()).thenReturn(java.time.Instant.ofEpochMilli(12345L));
            var renewed = new dev.swirlit.indezy.dto.TestimonialDtos.Link("t", testiRec, false);
            when(testiSvc.renew(7L, 5L, null)).thenReturn(renewed);
            var testiCtrl = new TestimonialController(testiSvc, testiEmails, accessGuard);
            testiCtrl.importRecommendation(null);
            testiCtrl.renew(5L, null);
            verify(testiEmails).send(7L, renewed, "-renew-12345");

            // PublicCompliancePackController.zip
            var packSvc = mock(dev.swirlit.indezy.service.CompliancePackService.class);
            when(packSvc.zip("tok")).thenReturn(new dev.swirlit.indezy.service.ComplianceDocumentService.StoredFile(
                "pack.zip", "application/zip", new byte[] {1}));
            assertThat(new PublicCompliancePackController(packSvc).zip("tok").getStatusCode().value()).isEqualTo(200);

            // ProjectNoteController.updateNote & PipelineTemplateController.update
            var noteSvc = mock(dev.swirlit.indezy.service.ProjectNoteService.class);
            var noteDto = new dev.swirlit.indezy.dto.ProjectNoteDto();
            noteDto.setContent("updated");
            assertThat(new ProjectNoteController(noteSvc, accessGuard).updateNote(10L, 2L, noteDto).getStatusCode().value())
                .isEqualTo(200);

            var tplSvc = mock(dev.swirlit.indezy.service.PipelineTemplateService.class);
            new PipelineTemplateController(tplSvc, accessGuard).update(3L, null);
            verify(tplSvc).update(3L, null);

            // OfferPublisherBlockController, UnavailabilityController, ExpenseController, WebhookController, MissionLogController, CvProfileController
            var blockSvc = mock(dev.swirlit.indezy.service.OfferPublisherBlockService.class);
            new OfferPublisherBlockController(blockSvc, accessGuard)
                .dismissSuggestion(new dev.swirlit.indezy.dto.OfferPublisherBlockRequest("SpamCo"), null);
            verify(blockSvc).dismissSuggestion(7L, "SpamCo");

            var unavailSvc = mock(dev.swirlit.indezy.service.UnavailabilityService.class);
            var unavailCtrl = new UnavailabilityController(unavailSvc, accessGuard);
            unavailCtrl.list();
            unavailCtrl.update(1L, null);
            verify(unavailSvc).update(7L, 1L, null);

            var expSvc = mock(dev.swirlit.indezy.service.ExpenseService.class);
            when(expSvc.exportCsv(7L, 2026, null, DocumentLanguage.FR))
                .thenReturn(new ActivityReportService.PdfFile("exp.csv", new byte[] {65}));
            assertThat(new ExpenseController(expSvc, accessGuard, null, null)
                .exportCsv(2026, null, DocumentLanguage.FR).getStatusCode().value()).isEqualTo(200);

            var hookSvc = mock(dev.swirlit.indezy.service.WebhookService.class);
            var hookCtrl = new WebhookController(hookSvc, accessGuard);
            hookCtrl.retryDelivery(1L, 2L, null);
            hookCtrl.rotateSecret(1L, null);
            verify(hookSvc).rotateSecret(7L, 1L);

            var logSvc = mock(dev.swirlit.indezy.service.MissionLogService.class);
            var logCtrl = new MissionLogController(logSvc, accessGuard);
            logCtrl.update(10L, 1L, null);
            logCtrl.delete(10L, 1L);
            verify(logSvc).delete(7L, 10L, 1L);

            var cvSvc = mock(dev.swirlit.indezy.service.CvProfileService.class);
            var cvCtrl = new CvProfileController(cvSvc, accessGuard, null, null, null);
            when(cvSvc.closestToProject(99L, 7L, 10L)).thenReturn(java.util.Optional.empty());
            assertThat(cvCtrl.closestToProject(10L).getStatusCode().value()).isEqualTo(204);
            var cvProf = mock(dev.swirlit.indezy.dto.CvProfileDtos.Profile.class);
            when(cvSvc.closestToProject(99L, 7L, 11L)).thenReturn(java.util.Optional.of(cvProf));
            assertThat(cvCtrl.closestToProject(11L).getStatusCode().value()).isEqualTo(200);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void coversBatch28bNetworkAndUnsubscribeControllers() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
            new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(99L, null, List.of()));
        try {
            // NetworkCommunityController: held post (202), pin, unpin, banned, unban
            var commSvc = mock(dev.swirlit.indezy.service.NetworkCommunityService.class);
            when(commSvc.post(99L, "java", (dev.swirlit.indezy.dto.NetworkDtos.NewPost) null)).thenReturn(java.util.Optional.empty());
            var commCtrl = new NetworkCommunityController(commSvc);
            assertThat(commCtrl.post("java", (dev.swirlit.indezy.dto.NetworkDtos.NewPost) null).getStatusCode().value()).isEqualTo(202);
            commCtrl.pinPost("java", 5L, null);
            commCtrl.unpinPost("java", null);
            commCtrl.banned("java");
            commCtrl.unban("java", "bob");
            verify(commSvc).unban(99L, "java", "bob");

            // NetworkInvitationController: list, resend, cancel
            var invSvc = mock(dev.swirlit.indezy.service.NetworkInvitationService.class);
            var invCtrl = new NetworkInvitationController(invSvc);
            invCtrl.list();
            invCtrl.resend(1L, null);
            invCtrl.cancel(1L);
            verify(invSvc).cancel(99L, 1L);

            // NetworkMeetupController: comments, addComment, deleteComment
            var meetupSvc = mock(dev.swirlit.indezy.service.NetworkMeetupService.class);
            var meetupCtrl = new NetworkMeetupController(meetupSvc, null);
            meetupCtrl.comments(1L);
            meetupCtrl.addComment(1L, null);
            meetupCtrl.deleteComment(1L, 2L);
            verify(meetupSvc).deleteComment(99L, 1L, 2L);

            // NetworkPostController: dismissPreview, refreshPreview, retractVote, closePoll, savedDocuments, resetForYouDismissals, workspaceOrNull catch
            var postSvc = mock(dev.swirlit.indezy.service.NetworkPostService.class);
            var pollSvc = mock(dev.swirlit.indezy.service.NetworkPollService.class);
            var forYouSvc = mock(dev.swirlit.indezy.service.NetworkForYouService.class);
            var guard = mock(AccessGuard.class);
            when(guard.requireWorkspace(null)).thenThrow(new IllegalArgumentException("no workspace"));
            var postCtrl = new NetworkPostController(postSvc, null, null, null, null, pollSvc, null, forYouSvc, guard, null, null);
            postCtrl.dismissPreview(1L, null);
            postCtrl.refreshPreview(1L, null);
            postCtrl.retractVote(1L);
            postCtrl.closePoll(1L, null);
            postCtrl.savedDocuments(0);
            postCtrl.resetForYouDismissals();
            assertThat((Object) org.springframework.test.util.ReflectionTestUtils.invokeMethod(postCtrl, "workspaceOrNull")).isNull();
            verify(forYouSvc).resetDismissals(99L);

            // Public unsubscribe controllers: WeeklyDigest, NetworkNoticeEmail, NetworkMessageEmail
            var digestSvc = mock(dev.swirlit.indezy.service.WeeklyDigestService.class);
            var digestCtrl = new PublicWeeklyDigestController(digestSvc);
            digestCtrl.status("t");
            digestCtrl.unsubscribeFromBrowser("t");
            digestCtrl.unsubscribeAll("t");
            verify(digestSvc).unsubscribeAll("t");

            var noticeSvc = mock(dev.swirlit.indezy.service.NetworkNoticeEmailService.class);
            var noticeCtrl = new PublicNetworkNoticeEmailController(noticeSvc);
            noticeCtrl.status("t");
            noticeCtrl.unsubscribeFromBrowser("t");
            noticeCtrl.unsubscribeAll("t");
            verify(noticeSvc).unsubscribeAll("t");

            var msgSvc = mock(dev.swirlit.indezy.service.NetworkMessageEmailService.class);
            var msgCtrl = new PublicNetworkMessageEmailController(msgSvc);
            msgCtrl.status("t");
            msgCtrl.unsubscribeFromBrowser("t");
            msgCtrl.unsubscribeAll("t");
            verify(msgSvc).unsubscribeAll("t");
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void coversBatch29aNetworkEventRelayBranches() throws Exception {
        var hub = mock(dev.swirlit.indezy.realtime.NetworkEventHub.class);
        var ds = mock(javax.sql.DataSource.class);
        var jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var exec = mock(org.springframework.core.task.TaskExecutor.class);
        when(jdbc.execute(any(org.springframework.jdbc.core.ConnectionCallback.class))).thenReturn(true);
        when(ds.getConnection()).thenThrow(new java.sql.SQLException("boom"));

        var relay = new NetworkEventRelay(hub, ds, jdbc, exec);
        // Already running -> start() skips spawning listener (L54 postgres && !running false branch)
        org.springframework.test.util.ReflectionTestUtils.setField(relay, "running", true);
        relay.start();

        // listen() catches SQLException and pause() handles InterruptedException immediately
        Thread.currentThread().interrupt();
        try {
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(relay, "listen");
            assertThat(Thread.interrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        assertThat((Boolean) org.springframework.test.util.ReflectionTestUtils.getField(relay, "running")).isFalse();
    }

    @Test
    void coversBatch30bLastControllersAndNetworkEventHubCallbacks() throws Exception {
        AccessGuard accessGuard = mock(AccessGuard.class);
        when(accessGuard.requireWorkspace(any())).thenReturn(7L);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
            new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(99L, null, List.of()));
        try {
            // AccountDeletionController.Request 1-arg constructor
            assertThat(new AccountDeletionController.Request("DELETE").currentPassword()).isNull();

            // CompanyReputationController.lookup
            var repSvc = mock(dev.swirlit.indezy.service.CompanyReputationService.class);
            new CompanyReputationController(repSvc, null, null, accessGuard).lookup("Acme", null);
            verify(repSvc).lookup(99L, 7L, "Acme", null);

            // ComplianceController.replaceFile
            var docSvc = mock(dev.swirlit.indezy.service.ComplianceDocumentService.class);
            new ComplianceController(docSvc, null, accessGuard).replaceFile(1L, null, 0L, null, null);
            verify(docSvc).replaceFile(7L, 1L, null, 0L, null, null);

            // NetworkMessageController.accept (404) & removeMember
            var convSvc = mock(dev.swirlit.indezy.service.NetworkConversationService.class);
            var grpSvc = mock(dev.swirlit.indezy.service.NetworkGroupService.class);
            when(convSvc.answer(99L, 5L, true, null)).thenReturn(java.util.Optional.empty());
            var msgCtrl = new NetworkMessageController(convSvc, null, grpSvc);
            assertThatThrownBy(() -> msgCtrl.accept(5L, null))
                .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
            msgCtrl.removeMember(5L, "bob");
            verify(grpSvc).removeMember(99L, 5L, "bob");

            // OfferController.publisherByQuery
            var pubSvc = mock(dev.swirlit.indezy.service.OfferPublisherInsightService.class);
            new OfferController(null, null, null, null, null, null, null, null, null, pubSvc, null, accessGuard)
                .publisherByQuery("Acme", null);
            verify(pubSvc).insights(7L, "Acme");

            // ProspectionSequenceController.list
            var seqSvc = mock(dev.swirlit.indezy.service.ProspectionSequenceService.class);
            new ProspectionSequenceController(seqSvc, accessGuard).list();
            verify(seqSvc).list(7L);

            // PublicSavedSearchEmailController.unsubscribeAll
            var ssEmailSvc = mock(dev.swirlit.indezy.service.SavedSearchEmailService.class);
            new PublicSavedSearchEmailController(ssEmailSvc).unsubscribeAll("tok");
            verify(ssEmailSvc).unsubscribeAll("tok");

            // SavedOfferSearchController.update
            var ssSvc = mock(dev.swirlit.indezy.service.SavedOfferSearchService.class);
            new SavedOfferSearchController(ssSvc, null, null, accessGuard).update(3L, null, null);
            verify(ssSvc).update(7L, 3L, null);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }

        // NetworkEventHub: members() & open() completion/timeout/error callbacks
        var hub = new dev.swirlit.indezy.realtime.NetworkEventHub();
        var emitter = hub.open(55L);
        assertThat(hub.members()).containsExactly(55L);
        Runnable onCompletion = (Runnable) org.springframework.test.util.ReflectionTestUtils.getField(emitter, "completionCallback");
        Runnable onTimeout = (Runnable) org.springframework.test.util.ReflectionTestUtils.getField(emitter, "timeoutCallback");
        @SuppressWarnings("unchecked")
        java.util.function.Consumer<Throwable> onError = (java.util.function.Consumer<Throwable>)
            org.springframework.test.util.ReflectionTestUtils.getField(emitter, "errorCallback");
        onTimeout.run();
        onError.accept(new RuntimeException("closed"));
        onCompletion.run();
        assertThat(hub.members()).isEmpty();
    }
}
