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
            adminCtrl.forceSignOut(5L);
            adminCtrl.resetTwoFactor(5L);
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
            recCtrl.dismissForwarded(2L);
            verify(recSvc).dismissForwarded(7L, 2L);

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
            modCtrl.liftSanction(5L);
            verify(modSvc).liftSanction(99L, 5L);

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
            verify(attSvc).rename(12L, "contract.pdf");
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
}
