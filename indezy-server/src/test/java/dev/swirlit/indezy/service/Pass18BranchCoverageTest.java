package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.DocumentLetterhead;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.CompanyWatchRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.DocumentLetterheadRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.NetworkBookmarkRepository;
import dev.swirlit.indezy.repository.NetworkCommentLikeRepository;
import dev.swirlit.indezy.repository.NetworkCommentRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkFollowRequestRepository;
import dev.swirlit.indezy.repository.NetworkLikeRepository;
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
import dev.swirlit.indezy.repository.NetworkTagFollowRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 18 targeted unit tests covering the 6 Batch EH {@code notSuspended} enforcements and closing JaCoCo branch gaps
 * in {@link ImageDimensions}, {@link ContactPrivacyService}, {@link ContactRetentionService},
 * {@link NetworkReviewNudgeService}, and {@link DocumentLetterheadService}.
 */
class Pass18BranchCoverageTest {

    private static final Instant NOW = Instant.parse("2026-08-01T10:00:00Z");
    private static final Clock FIXED = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void batchEhNetworkMethodsEnforceNotSuspended() {
        NetworkService network = mock(NetworkService.class);
        NetworkLimits limits = mock(NetworkLimits.class);
        doThrow(new InvalidStateException("Suspended")).when(limits).notSuspended(42L);

        NetworkAnalyticsService analytics = new NetworkAnalyticsService(
            network, mock(NetworkPostRepository.class), mock(NetworkPostImpressionRepository.class),
            mock(NetworkBookmarkRepository.class), mock(NetworkFollowRepository.class),
            mock(NetworkMissionTakeRepository.class), FIXED);
        analytics.setLimits(limits);
        assertThatThrownBy(() -> analytics.shown(42L, List.of(1L))).isInstanceOf(InvalidStateException.class);

        NetworkFollowService followSvc = new NetworkFollowService(
            network, mock(NetworkFollowRepository.class), mock(NetworkFollowRequestRepository.class),
            mock(NetworkMemberRepository.class), mock(NetworkRestrictionRepository.class),
            limits, mock(NetworkNotificationService.class));
        assertThatThrownBy(() -> followSvc.unfollow(42L, "bob")).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> followSvc.removeFollower(42L, "bob")).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> followSvc.block(42L, "bob", true)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> followSvc.block(42L, "bob", false)).isInstanceOf(InvalidStateException.class);

        NetworkPostService postSvc = new NetworkPostService(
            network, followSvc, mock(NetworkPostRepository.class),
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
        assertThatThrownBy(() -> postSvc.bookmark(42L, 1L, false)).isInstanceOf(InvalidStateException.class);

        CompanyWatchService watchSvc = new CompanyWatchService(
            network, mock(CompanyWatchRepository.class), mock(CompanyReputationService.class),
            mock(NetworkNotificationService.class));
        watchSvc.setLimits(limits);
        assertThatThrownBy(() -> watchSvc.unwatch(42L, "siren-123")).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void imageDimensionsCoversWebpHeaderVariantsAndRejections() {
        // Short buffer, non-RIFF, RIFF-non-WEBP, unknown VP8 chunk
        assertThatCode(() -> ImageDimensions.checkMaxPixels(new byte[] {1, 2, 3}, 100)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels("XXXX0000WEBP00000000".getBytes(StandardCharsets.US_ASCII), 100))
            .doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels("RIFF0000AVI 00000000".getBytes(StandardCharsets.US_ASCII), 100))
            .doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels("RIFF0000WEBPVPX 0000".getBytes(StandardCharsets.US_ASCII), 100))
            .doesNotThrowAnyException();

        // VP8X valid 10x10 and bomb 10000x10000
        byte[] vp8xOk = new byte[30];
        System.arraycopy("RIFF0000WEBPVP8X".getBytes(StandardCharsets.US_ASCII), 0, vp8xOk, 0, 16);
        vp8xOk[24] = 9;
        vp8xOk[27] = 9;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8xOk, 200)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8xOk, 50)).isInstanceOf(IllegalArgumentException.class);

        // VP8L valid 8x8 and wrong signature byte
        byte[] vp8lOk = new byte[25];
        System.arraycopy("RIFF0000WEBPVP8L".getBytes(StandardCharsets.US_ASCII), 0, vp8lOk, 0, 16);
        vp8lOk[20] = 0x2F;
        int packed = (7) | (7 << 14);
        vp8lOk[21] = (byte) (packed & 0xFF);
        vp8lOk[22] = (byte) ((packed >>> 8) & 0xFF);
        vp8lOk[23] = (byte) ((packed >>> 16) & 0xFF);
        vp8lOk[24] = (byte) ((packed >>> 24) & 0xFF);
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8lOk, 100)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8lOk, 20)).isInstanceOf(IllegalArgumentException.class);
        byte[] vp8lBadSig = vp8lOk.clone();
        vp8lBadSig[20] = 0x00;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8lBadSig, 20)).doesNotThrowAnyException();

        // VP8 lossy valid 16x16, zero-dimension bomb, and bad start code
        byte[] vp8Ok = new byte[30];
        System.arraycopy("RIFF0000WEBPVP8 ".getBytes(StandardCharsets.US_ASCII), 0, vp8Ok, 0, 16);
        vp8Ok[23] = (byte) 0x9D;
        vp8Ok[24] = 0x01;
        vp8Ok[25] = 0x2A;
        vp8Ok[26] = 16;
        vp8Ok[28] = 16;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8Ok, 300)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8Ok, 100)).isInstanceOf(IllegalArgumentException.class);
        byte[] vp8Zero = vp8Ok.clone();
        vp8Zero[26] = 0;
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8Zero, 300)).isInstanceOf(IllegalArgumentException.class);
        byte[] vp8BadStart = vp8Ok.clone();
        vp8BadStart[23] = 0x00;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8BadStart, 10)).doesNotThrowAnyException();
    }

    @Test
    void contactPrivacyRetentionNudgeAndLetterheadCoverRemainingBranches() {
        // ContactRetentionService: setTransactions(null) & ProjectRepository validator cleanup
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        AccountEventService accountEvents = mock(AccountEventService.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        ContactRetentionService retention = new ContactRetentionService(freelances, contacts, accountEvents);
        retention.setTransactions(null);
        retention.setProjectRepository(projects);

        User user = new User();
        user.setId(7L);
        user.setEmail("owner@test.example");
        user.setContactRetentionYears(2);
        Freelance freelance = new Freelance();
        freelance.setId(11L);
        freelance.setEmail("owner@test.example");
        when(freelances.findContactRetentionWorkspaces()).thenReturn(List.<Object[]>of(new Object[] {11L, 7L, 2}));
        when(contacts.findDormant(eq(11L), any(), any())).thenReturn(List.of(99L));
        int count = retention.anonymizeDormant(LocalDateTime.of(2026, 8, 1, 3, 45));
        assertThat(count).isEqualTo(1);
        verify(projects).clearActivityValidator(List.of(99L));
        verify(projects).clearSecondaryActivityValidator(List.of(99L));

        // ContactPrivacyService: blank email + null freelance + null optional repos
        Contact contact = new Contact();
        contact.setId(55L);
        contact.setFirstName(" ");
        contact.setLastName(" ");
        contact.setEmail("   ");
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        ContactRelationRepository relations = mock(ContactRelationRepository.class);
        ContactService contactService = mock(ContactService.class);
        when(contacts.findById(55L)).thenReturn(Optional.of(contact));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(55L)).thenReturn(List.of());
        when(relations.findInvolving(List.of(55L))).thenReturn(List.of());
        ContactPrivacyService privacy = new ContactPrivacyService(contacts, interactions, relations, contactService, accountEvents, FIXED);
        var personal = privacy.personalData(55L, 7L);
        assertThat(personal.bookings()).isEmpty();
        assertThat(personal.testimonials()).isEmpty();

        // NetworkReviewNudgeService: setClock(null), null invoices, empty projects
        NetworkService network = mock(NetworkService.class);
        NetworkReviewRepository reviews = mock(NetworkReviewRepository.class);
        NetworkReviewNudgeService nudgeService = new NetworkReviewNudgeService(network, reviews, projects);
        nudgeService.setClock(null);
        when(reviews.findByAuthorId(7L)).thenReturn(List.of());
        when(projects.findByFreelanceId(11L)).thenReturn(List.of());
        assertThat(nudgeService.nudges(7L, 11L)).isEmpty();

        // DocumentLetterheadService: remove when old letterhead is null, referenced, or unreferenced
        DocumentLetterheadRepository letterheads = mock(DocumentLetterheadRepository.class);
        InvoiceRepository invoices = mock(InvoiceRepository.class);
        QuoteRepository quotes = mock(QuoteRepository.class);
        DocumentLetterheadService letterheadService = new DocumentLetterheadService(
            freelances, letterheads, mock(MalwareScanner.class), Transactions.inline());
        letterheadService.setDocumentReferences(invoices, quotes);
        when(freelances.findById(11L)).thenReturn(Optional.of(freelance));
        // Billing null -> no-op remove
        letterheadService.remove(11L);
        verify(letterheads, never()).deleteById(any());

        // Referenced letterhead -> clears billing id without deleting blob
        BillingIdentity billing = new BillingIdentity();
        billing.setLetterheadId(300L);
        freelance.setBilling(billing);
        when(invoices.existsBySellerLetterheadId(300L)).thenReturn(true);
        letterheadService.remove(11L);
        assertThat(billing.getLetterheadId()).isNull();
        verify(letterheads, never()).deleteById(300L);

        // Unreferenced letterhead -> deletes blob
        billing.setLetterheadId(301L);
        when(invoices.existsBySellerLetterheadId(301L)).thenReturn(false);
        when(quotes.existsBySellerLetterheadId(301L)).thenReturn(false);
        DocumentLetterhead doc = new DocumentLetterhead();
        doc.setId(301L);
        doc.setContent(null);
        when(letterheads.findById(301L)).thenReturn(Optional.of(doc));
        letterheadService.remove(11L);
        verify(letterheads).deleteById(301L);

        // Unused post reference guard
        assertThat(new NetworkPost()).isNotNull();
    }
}
