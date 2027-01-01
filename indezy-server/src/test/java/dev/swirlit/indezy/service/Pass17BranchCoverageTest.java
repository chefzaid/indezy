package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminProperties;
import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.CompanyDto;
import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.RecurringExpenseDtos;
import dev.swirlit.indezy.dto.UnavailabilityDtos;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.mail.NetworkInvitationEmailComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.ExpenseFrequency;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.UnavailabilityKind;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkBookmarkRepository;
import dev.swirlit.indezy.repository.NetworkCommentLikeRepository;
import dev.swirlit.indezy.repository.NetworkCommentRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkDraftRepository;
import dev.swirlit.indezy.repository.NetworkFileContentRepository;
import dev.swirlit.indezy.repository.NetworkFileRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkInvitationOptOutRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.NetworkLikeRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMissionTakeRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.NetworkPollVoteRepository;
import dev.swirlit.indezy.repository.NetworkPostDismissalRepository;
import dev.swirlit.indezy.repository.NetworkPostImpressionRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkPostVersionRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;
import dev.swirlit.indezy.repository.NetworkTagFollowRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import dev.swirlit.indezy.repository.UserRepository;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 17 targeted unit tests covering {@code notSuspended} across the 7 Batch EB network delete/discard/cancel/notice
 * methods, dormant retention name-matched testimonial anonymization, and JaCoCo branch gaps in
 * {@link WorkspaceWaveImportSections}, {@link CompanyReputationService}, and {@link ImageDimensions}.
 */
class Pass17BranchCoverageTest {

    private static final Instant NOW = Instant.parse("2026-07-01T10:00:00Z");
    private static final Clock FIXED = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void batchEbNetworkMethodsEnforceNotSuspended() {
        NetworkService network = mock(NetworkService.class);
        NetworkLimits limits = mock(NetworkLimits.class);
        doThrow(new InvalidStateException("Suspended")).when(limits).notSuspended(42L);

        NetworkPostService postSvc = new NetworkPostService(
            network, mock(NetworkFollowService.class), mock(NetworkPostRepository.class),
            mock(NetworkMemberRepository.class), mock(NetworkFollowRepository.class),
            mock(NetworkRestrictionRepository.class), mock(NetworkLikeRepository.class),
            mock(NetworkCommentLikeRepository.class), mock(NetworkCommentRepository.class),
            mock(NetworkPostVersionRepository.class), mock(NetworkBookmarkRepository.class),
            mock(NetworkPostImpressionRepository.class), mock(NetworkPostDismissalRepository.class),
            mock(NetworkCommunityRepository.class), mock(NetworkCommunityMemberRepository.class),
            mock(AdminService.class), mock(NetworkMissionAlerts.class),
            mock(NetworkTagFollowRepository.class), FIXED, limits,
            mock(NetworkSpamFilter.class), mock(NetworkPolls.class),
            mock(NetworkMissionTakes.class), mock(NetworkMissionTakeRepository.class),
            mock(NetworkPollVoteRepository.class), mock(NetworkNotificationService.class),
            mock(NetworkNotificationRepository.class), mock(NetworkLinkPreviews.class),
            mock(NetworkFileService.class));
        assertThatThrownBy(() -> postSvc.delete(42L, 1L)).isInstanceOf(InvalidStateException.class);

        NetworkCommentService commentSvc = new NetworkCommentService(
            network, postSvc, mock(NetworkPostRepository.class),
            mock(NetworkCommentRepository.class), mock(NetworkCommentLikeRepository.class),
            mock(NetworkRestrictionRepository.class), limits,
            mock(NetworkSpamFilter.class), mock(NetworkNotificationService.class));
        assertThatThrownBy(() -> commentSvc.delete(42L, 1L)).isInstanceOf(InvalidStateException.class);

        NetworkReviewService reviewSvc = new NetworkReviewService(
            network, mock(NetworkNotificationService.class), mock(NetworkReviewRepository.class),
            mock(ClientRepository.class), mock(ContactRepository.class),
            mock(ProjectRepository.class), mock(UserRepository.class),
            mock(AdminProperties.class), mock(AccountEventService.class));
        reviewSvc.setNetworkLimits(limits);
        assertThatThrownBy(() -> reviewSvc.delete(42L, 1L, 2L, NetworkReviewTrack.MISSION))
            .isInstanceOf(InvalidStateException.class);

        NetworkDraftService draftSvc = new NetworkDraftService(
            network, postSvc, mock(NetworkDraftRepository.class),
            mock(TransactionTemplate.class), FIXED);
        draftSvc.setLimits(limits);
        assertThatThrownBy(() -> draftSvc.delete(42L, 1L)).isInstanceOf(InvalidStateException.class);

        NetworkFileService fileSvc = new NetworkFileService(
            network, mock(NetworkFileRepository.class), mock(NetworkFileContentRepository.class),
            mock(NetworkFileLinks.class), mock(NetworkConfidentialityService.class),
            mock(MalwareScanner.class), FIXED, Transactions.inline());
        fileSvc.setLimits(limits);
        assertThatThrownBy(() -> fileSvc.discard(42L, 1L)).isInstanceOf(InvalidStateException.class);

        NetworkInvitationService invSvc = new NetworkInvitationService(
            network, mock(NetworkInvitationRepository.class), mock(NetworkInvitationOptOutRepository.class),
            mock(NetworkMemberRepository.class), mock(ContactRepository.class),
            mock(FreelanceRepository.class), mock(UserRepository.class),
            mock(NetworkNotificationService.class), mock(NetworkInvitationEmailComposer.class),
            mock(ResendMailer.class), FIXED, Transactions.inline());
        invSvc.setLimits(limits);
        assertThatThrownBy(() -> invSvc.cancel(42L, 1L)).isInstanceOf(InvalidStateException.class);

        NetworkNotificationService notifSvc = new NetworkNotificationService(
            mock(NetworkCommunityRepository.class), mock(NetworkIdeaRepository.class),
            mock(NetworkMeetupRepository.class), network, mock(NetworkMemberRepository.class),
            mock(NetworkNotificationRepository.class), mock(NetworkRestrictionRepository.class),
            mock(NetworkPostRepository.class), mock(NetworkEvents.class));
        notifSvc.setLimits(limits);
        assertThatThrownBy(() -> notifSvc.markRead(42L)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> notifSvc.dismiss(42L, NetworkNotificationType.LIKE, 1L))
            .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void dormantRetentionAnonymizesNameMatchedTestimonials() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        AccountEventService events = mock(AccountEventService.class);
        TestimonialRepository testimonials = mock(TestimonialRepository.class);

        when(freelances.findContactRetentionWorkspaces()).thenReturn(List.<Object[]>of(new Object[] {1L, 10L, 2}));
        when(contacts.findDormant(eq(1L), any(), any())).thenReturn(List.of(88L));
        when(contacts.findNonBlankEmailsByIdIn(List.of(88L))).thenReturn(List.of());
        Contact dormant = new Contact();
        dormant.setId(88L);
        dormant.setFirstName("Claire");
        dormant.setLastName("Test17");
        when(contacts.findAllById(List.of(88L))).thenReturn(List.of(dormant));

        ContactRetentionService service = new ContactRetentionService(freelances, contacts, events);
        service.setCleanupRepositories(null, null, null, testimonials, null);

        int count = service.anonymizeDormant(LocalDateTime.of(2026, 7, 1, 3, 45));
        assertThat(count).isEqualTo(1);
        verify(testimonials).anonymizeByNames(eq(1L), eq(List.of("claire test17")),
            eq(ContactRetentionService.PLACEHOLDER));
    }

    @Test
    void coversWorkspaceWaveImportSectionsInvalidDuplicateAndPendingProjectBranches() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        ImportExtendedWriters extended = mock(ImportExtendedWriters.class);
        RecurringExpenseService recurring = mock(RecurringExpenseService.class);
        UnavailabilityService unavail = mock(UnavailabilityService.class);
        when(extended.getRecurringExpenses()).thenReturn(recurring);
        when(extended.getUnavailability()).thenReturn(unavail);

        when(recurring.listRecurring(1L)).thenReturn(List.of(
            new RecurringExpenseDtos.RecurringView(1L, "Dup Sub", ExpenseCategory.SOFTWARE,
                new BigDecimal("19.99"), new BigDecimal("20.0"), ExpenseFrequency.MONTHLY, 1,
                null, false, true, null, false, 0L)));
        when(unavail.list(1L)).thenReturn(List.of(
            new UnavailabilityDtos.PeriodView(1L, LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 10),
                UnavailabilityKind.VACATION, "Summer", true, true, 7, 0L)));

        WorkspaceImportFile file = new WorkspaceImportFile(
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, List.of(),
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(
                new RecurringExpenseDtos.RecurringView(10L, "Dup Sub", ExpenseCategory.SOFTWARE,
                    new BigDecimal("19.99"), new BigDecimal("20.0"), ExpenseFrequency.MONTHLY, 1,
                    null, false, true, null, false, 0L),
                new RecurringExpenseDtos.RecurringView(11L, " ", ExpenseCategory.SOFTWARE,
                    new BigDecimal("10.00"), null, ExpenseFrequency.MONTHLY, 0,
                    99L, true, true, null, false, 0L),
                new RecurringExpenseDtos.RecurringView(12L, "Fresh Sub", ExpenseCategory.SOFTWARE,
                    new BigDecimal("29.00"), null, ExpenseFrequency.MONTHLY, 5,
                    99L, true, true, null, false, 0L)),
            List.of(
                new UnavailabilityDtos.PeriodView(20L, LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 10),
                    UnavailabilityKind.VACATION, "Summer", true, true, 7, 0L),
                new UnavailabilityDtos.PeriodView(21L, LocalDate.of(2026, 9, 10), LocalDate.of(2026, 9, 1),
                    UnavailabilityKind.VACATION, "", true, true, 0, 0L),
                new UnavailabilityDtos.PeriodView(22L, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 5),
                    UnavailabilityKind.TRAINING, "Conf", true, false, 3, 0L)),
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

        List<WorkspaceImportReport.Section> sections = new ArrayList<>();
        new WorkspaceWaveImportSections(1L, extended, validator, false, Map.of(), Map.of(99L, WorkspaceImportRun.PENDING))
            .run(sections, file);

        assertThat(sections).hasSize(2);
        assertThat(sections.get(0).added()).isEqualTo(1);
        assertThat(sections.get(0).duplicates()).isEqualTo(1);
        assertThat(sections.get(0).invalid()).isEqualTo(1);
        assertThat(sections.get(1).added()).isEqualTo(1);
        assertThat(sections.get(1).duplicates()).isEqualTo(1);
        assertThat(sections.get(1).invalid()).isEqualTo(1);
    }

    @Test
    void coversCompanyReputationSearchFilterAndImageBranches() {
        NetworkService network = mock(NetworkService.class);
        NetworkReviewRepository reviews = mock(NetworkReviewRepository.class);
        NetworkReviewVoteRepository votes = mock(NetworkReviewVoteRepository.class);
        EsnScorecardService esnScorecards = mock(EsnScorecardService.class);
        CompanyDirectory directory = mock(CompanyDirectory.class);
        ClientRepository clients = mock(ClientRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);

        NetworkReview r1 = new NetworkReview();
        r1.setId(1L);
        r1.setAuthorId(10L);
        r1.setKind(NetworkReviewKind.CLIENT);
        r1.setTrack(NetworkReviewTrack.INTERVIEW);
        r1.setStatus(NetworkReviewStatus.PUBLISHED);
        r1.setCompanyName("Acme Corp");
        r1.setCompanyKey("siren:123456789");
        r1.setProcessRating(4);
        r1.setRateRating(4);
        r1.setCommunicationRating(4);
        r1.setTechnicalRelevanceRating(4);
        r1.setProcessTags("GHOSTING,PHANTOM_MISSION");

        when(reviews.findByStatusOrderByUpdatedAtDescIdDesc(NetworkReviewStatus.PUBLISHED)).thenReturn(List.of(r1));
        when(esnScorecards.board(10L)).thenReturn(new EsnScorecardService.Board(List.of(), 5, true));
        when(clients.findByFreelanceId(1L)).thenReturn(List.of());
        when(directory.search("Acme")).thenReturn(List.of(
            new CompanyDto("123456789", "Acme Corp", null, null, null, null, null, null, false),
            new CompanyDto(null, "No Siren", null, null, null, null, null, null, false),
            new CompanyDto("987654321", "Acme Labs", null, null, null, null, null, null, false)));

        CompanyReputationService repSvc = new CompanyReputationService(
            network, reviews, votes, esnScorecards, directory, clients, freelances);
        repSvc.setClock(FIXED);

        List<CompanyReputationDtos.CompanySummary> results = repSvc.search(10L, 1L, "Acme", NetworkReviewKind.CLIENT, 3.5, null, false);
        assertThat(results).hasSize(1);
        assertThat(results.getFirst().companyName()).isEqualTo("Acme Corp");

        // ImageDimensions PNG & malformed header branches
        java.io.ByteArrayOutputStream pngOut = new java.io.ByteArrayOutputStream();
        try {
            javax.imageio.ImageIO.write(
                new java.awt.image.BufferedImage(10, 10, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", pngOut);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        byte[] png = pngOut.toByteArray();
        assertThatCode(() -> ImageDimensions.checkMaxPixels(png, 200)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(png, 50)).isInstanceOf(IllegalArgumentException.class);
        byte[] badJpeg = new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 1};
        assertThatCode(() -> ImageDimensions.checkMaxPixels(badJpeg, 10)).doesNotThrowAnyException();
    }
}
