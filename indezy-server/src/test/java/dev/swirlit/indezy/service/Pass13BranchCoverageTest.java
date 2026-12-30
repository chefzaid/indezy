package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.DocumentFont;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.DocumentFontFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.MissionPortalLinkRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkFollowRequestRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Pass 13 targeted branch coverage for ImageDimensions, DocumentFontService, NetworkReviewModerationService & ContactRetentionService. */
class Pass13BranchCoverageTest {

    @Test
    void imageDimensionsCoversWebpVp8xVp8lVp8AndOversizedPixelRejection() {
        // VP8X valid 100x80
        byte[] vp8x = new byte[30];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, vp8x, 0, 4);
        System.arraycopy("WEBPVP8X".getBytes(StandardCharsets.US_ASCII), 0, vp8x, 8, 8);
        vp8x[24] = 99;
        vp8x[27] = 79;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8x, ImageDimensions.MAX_PIXELS)).doesNotThrowAnyException();

        // VP8X oversized (10000 x 10000 = 100MP > limit)
        byte[] vp8xHuge = vp8x.clone();
        int huge = 9999;
        vp8xHuge[24] = (byte) (huge & 0xFF);
        vp8xHuge[25] = (byte) ((huge >> 8) & 0xFF);
        vp8xHuge[27] = (byte) (huge & 0xFF);
        vp8xHuge[28] = (byte) ((huge >> 8) & 0xFF);
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8xHuge, ImageDimensions.MAX_PIXELS))
            .isInstanceOf(IllegalArgumentException.class);

        // VP8L valid
        byte[] vp8l = new byte[25];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, vp8l, 0, 4);
        System.arraycopy("WEBPVP8L".getBytes(StandardCharsets.US_ASCII), 0, vp8l, 8, 8);
        vp8l[20] = 0x2F;
        int packed = (63) | (31 << 14);
        vp8l[21] = (byte) (packed & 0xFF);
        vp8l[22] = (byte) ((packed >> 8) & 0xFF);
        vp8l[23] = (byte) ((packed >> 16) & 0xFF);
        vp8l[24] = (byte) ((packed >> 24) & 0xFF);
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8l, ImageDimensions.MAX_PIXELS)).doesNotThrowAnyException();

        // VP8 lossy valid
        byte[] vp8 = new byte[30];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, vp8, 0, 4);
        System.arraycopy("WEBPVP8 ".getBytes(StandardCharsets.US_ASCII), 0, vp8, 8, 8);
        vp8[23] = (byte) 0x9D;
        vp8[24] = 0x01;
        vp8[25] = 0x2A;
        vp8[26] = 64;
        vp8[28] = 64;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8, ImageDimensions.MAX_PIXELS)).doesNotThrowAnyException();

        // Unknown / truncated WebP header is tolerated gracefully
        byte[] badWebp = "RIFF0000WEBPXXXX".getBytes(StandardCharsets.US_ASCII);
        assertThatCode(() -> ImageDimensions.checkMaxPixels(badWebp, ImageDimensions.MAX_PIXELS)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels(new byte[] {1, 2}, ImageDimensions.MAX_PIXELS)).doesNotThrowAnyException();
    }

    @Test
    void documentFontServiceReclaimsOnlyUnreferencedFontsOnRemove() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        DocumentFontFileRepository fontRepo = mock(DocumentFontFileRepository.class);
        InvoiceRepository invoices = mock(InvoiceRepository.class);
        QuoteRepository quotes = mock(QuoteRepository.class);
        MalwareScanner scanner = mock(MalwareScanner.class);

        DocumentFontService service = new DocumentFontService(freelances, fontRepo, scanner, Transactions.inline());
        service.setDocumentReferences(invoices, quotes);

        Freelance f = new Freelance();
        f.setId(1L);
        BillingIdentity b = new BillingIdentity();
        b.setFont(DocumentFont.CUSTOM);
        b.setFontFileId(44L);
        b.setFontFamily("Inter");
        f.setBilling(b);
        when(freelances.findById(1L)).thenReturn(Optional.of(f));
        when(freelances.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        // Referenced by invoice -> not deleted
        when(invoices.existsBySellerFontFileId(44L)).thenReturn(true);
        service.remove(1L);
        verify(fontRepo, never()).deleteById(44L);
        assertThat(b.getFont()).isEqualTo(DocumentFont.SANS);

        // Referenced by quote -> not deleted
        b.setFontFileId(45L);
        when(invoices.existsBySellerFontFileId(45L)).thenReturn(false);
        when(quotes.existsBySellerFontFileId(45L)).thenReturn(true);
        service.remove(1L);
        verify(fontRepo, never()).deleteById(45L);

        // Unreferenced -> deleted
        b.setFontFileId(46L);
        when(invoices.existsBySellerFontFileId(46L)).thenReturn(false);
        when(quotes.existsBySellerFontFileId(46L)).thenReturn(false);
        service.remove(1L);
        verify(fontRepo).deleteById(46L);

        // Null billing handled gracefully
        f.setBilling(null);
        assertThat(service.remove(1L)).isNotNull();
    }

    @Test
    void networkReviewModerationServiceCoversReleaseEditsWatchersAndRejection() {
        NetworkReviewRepository reviewRepo = mock(NetworkReviewRepository.class);
        NetworkNotificationService notices = mock(NetworkNotificationService.class);
        AccountEventService events = mock(AccountEventService.class);
        CompanyWatchService watches = mock(CompanyWatchService.class);

        NetworkReviewModerationService service = new NetworkReviewModerationService(reviewRepo, notices, events);
        service.setCompanyWatches(watches);

        NetworkReview held = new NetworkReview();
        held.setId(50L);
        held.setAuthorId(7L);
        held.setCompanyName("Acme Corp");
        held.setCompanyKey("siren:732829320");
        held.setKind(NetworkReviewKind.CLIENT);
        held.setStatus(NetworkReviewStatus.HELD);
        held.setText("Initial");
        when(reviewRepo.findById(50L)).thenReturn(Optional.of(held));

        service.release(1L, 50L, new NetworkReviewDtos.Release(true, "  Edited text  ", "Good team", "Slow process", "Ask early"));
        assertThat(held.getStatus()).isEqualTo(NetworkReviewStatus.PUBLISHED);
        assertThat(held.getText()).isEqualTo("Edited text");
        assertThat(held.getPros()).isEqualTo("Good team");
        assertThat(held.getCons()).isEqualTo("Slow process");
        assertThat(held.getAdvice()).isEqualTo("Ask early");
        verify(notices).moderation(7L, NetworkNotificationType.REVIEW_PUBLISHED);
        verify(watches).notifyWatchersOfNewReview(any(), any());

        // Reject branch
        NetworkReview held2 = new NetworkReview();
        held2.setId(51L);
        held2.setAuthorId(8L);
        held2.setCompanyName("Beta");
        held2.setCompanyKey("name:beta");
        held2.setStatus(NetworkReviewStatus.HELD);
        when(reviewRepo.findById(51L)).thenReturn(Optional.of(held2));
        service.release(1L, 51L, new NetworkReviewDtos.Release(false, null, null, null, null));
        assertThat(held2.getStatus()).isEqualTo(NetworkReviewStatus.REJECTED);
        verify(notices).moderation(8L, NetworkNotificationType.REVIEW_REJECTED);
    }

    @Test
    void contactRetentionScrubsMissionPortalEmailsAndFollowRequestFlushesMember() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        AccountEventService events = mock(AccountEventService.class);
        MissionPortalLinkRepository portalRepo = mock(MissionPortalLinkRepository.class);

        ContactRetentionService retention = new ContactRetentionService(freelances, contacts, events);
        retention.setMissionPortalLinkRepository(portalRepo);

        LocalDateTime now = LocalDateTime.of(2026, 12, 30, 3, 0);
        when(freelances.findContactRetentionWorkspaces()).thenReturn(List.<Object[]>of(new Object[] {10L, 1L, 3}));
        when(contacts.findDormant(any(), any(), any())).thenReturn(List.of(101L, 102L));
        when(contacts.findNonBlankEmailsByIdIn(List.of(101L, 102L))).thenReturn(List.of(" Alice@Test.com ", "alice@test.com", " "));

        assertThat(retention.anonymizeDormant(now)).isEqualTo(2);
        verify(portalRepo).clearRecipientEmails(10L, List.of("alice@test.com"));

        // NetworkFollowRequestService.setPrivate flushes NetworkMember
        NetworkService network = mock(NetworkService.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        NetworkFollowRepository follows = mock(NetworkFollowRepository.class);
        NetworkFollowRequestRepository reqs = mock(NetworkFollowRequestRepository.class);
        NetworkRestrictionRepository restrictions = mock(NetworkRestrictionRepository.class);
        NetworkNotificationService notices = mock(NetworkNotificationService.class);

        NetworkFollowRequestService followService = new NetworkFollowRequestService(network, members, follows, reqs, restrictions, notices);
        NetworkMember member = new NetworkMember();
        member.setUserId(5L);
        when(network.requireMember(5L)).thenReturn(member);
        when(reqs.findByMemberIdOrderByCreatedAtAscIdAsc(5L)).thenReturn(List.of());

        followService.setPrivate(5L, true);
        verify(members).saveAndFlush(member);
    }
}
