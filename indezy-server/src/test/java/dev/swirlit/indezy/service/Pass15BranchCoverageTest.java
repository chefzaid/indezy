package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.DocumentFontFile;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMeetupComment;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.pdf.ConversationPdfRenderer;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CampaignSequenceStepRepository;
import dev.swirlit.indezy.repository.CompliancePackRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.DocumentFontFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.NetworkMeetupAttendeeRepository;
import dev.swirlit.indezy.repository.NetworkMeetupCommentRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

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
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 15 targeted unit tests covering {@code notSuspended} in {@link NetworkConversationService#read} and
 * {@link NetworkMeetupService#deleteComment}, batched community opening in {@link NetworkCommunityService#update},
 * dormant recipient & invitation cleanup in {@link ContactRetentionService}, and JaCoCo branch gaps in
 * {@link ImageDimensions}, {@link DocumentFontService}, {@link ContactPrivacyService}, and {@link ProspectionSequenceJob}.
 */
class Pass15BranchCoverageTest {

    private static final Instant NOW = Instant.parse("2026-06-15T10:00:00Z");
    private static final Clock FIXED = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void networkConversationReadAndMeetupDeleteCommentEnforceNotSuspended() {
        NetworkService network = mock(NetworkService.class);
        NetworkLimits limits = mock(NetworkLimits.class);
        doThrow(new InvalidStateException("Suspended")).when(limits).notSuspended(10L);

        NetworkConversationService convService = new NetworkConversationService(
            network, mock(NetworkFollowService.class), mock(NetworkConversations.class),
            mock(NetworkMessageLimits.class), mock(NetworkConversationRepository.class),
            mock(NetworkConversationMemberRepository.class), mock(NetworkMessageRepository.class),
            mock(ConversationPdfRenderer.class), FIXED, mock(NetworkEvents.class));
        convService.setNetworkLimits(limits);
        assertThatThrownBy(() -> convService.read(10L, 1L)).isInstanceOf(InvalidStateException.class);

        NetworkMeetupRepository meetups = mock(NetworkMeetupRepository.class);
        NetworkMeetupCommentRepository comments = mock(NetworkMeetupCommentRepository.class);
        AdminService admin = mock(AdminService.class);
        when(admin.isAdmin(10L)).thenReturn(false);
        NetworkMeetup meetup = new NetworkMeetup();
        meetup.setId(5L);
        meetup.setOrganizerId(10L);
        meetup.setStartsAt(LocalDateTime.of(2026, 7, 1, 18, 0));
        when(meetups.findById(5L)).thenReturn(Optional.of(meetup));
        NetworkMeetupComment comment = new NetworkMeetupComment();
        comment.setId(9L);
        comment.setMeetupId(5L);
        comment.setAuthorId(20L);
        when(comments.findById(9L)).thenReturn(Optional.of(comment));

        NetworkMemberRepository memberRepo = mock(NetworkMemberRepository.class);
        dev.swirlit.indezy.model.NetworkMember organizer = new dev.swirlit.indezy.model.NetworkMember();
        organizer.setUserId(10L);
        organizer.setActive(true);
        when(memberRepo.findByUserId(10L)).thenReturn(Optional.of(organizer));
        when(network.liveCard(organizer)).thenReturn(Optional.of(mock(dev.swirlit.indezy.dto.NetworkDtos.MemberCard.class)));
        NetworkMeetupService meetupService = new NetworkMeetupService(
            network, meetups, mock(NetworkMeetupAttendeeRepository.class),
            memberRepo, mock(NetworkRestrictionRepository.class),
            mock(NetworkNotificationService.class), admin, FIXED);
        meetupService.setComments(comments);
        meetupService.setLimits(limits);

        assertThatThrownBy(() -> meetupService.deleteComment(10L, 5L, 9L)).isInstanceOf(InvalidStateException.class);

        when(admin.isAdmin(99L)).thenReturn(false);
        assertThatThrownBy(() -> meetupService.deleteComment(99L, 5L, 9L)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void networkCommunityUpdateBatchesPendingMembersWhenOpening() {
        NetworkCommunityRepository communities = mock(NetworkCommunityRepository.class);
        NetworkCommunityMemberRepository memberships = mock(NetworkCommunityMemberRepository.class);
        NetworkNotificationService notices = mock(NetworkNotificationService.class);
        NetworkService network = mock(NetworkService.class);
        NetworkCommunityService service = new NetworkCommunityService(
            network, mock(NetworkPostService.class), mock(NetworkFeedService.class),
            communities, memberships, mock(NetworkMemberRepository.class),
            mock(NetworkPostRepository.class), mock(AdminService.class), notices);

        NetworkCommunity community = new NetworkCommunity();
        community.setId(7L);
        community.setSlug("java-paris");
        community.setName("Java Paris");
        community.setCreatorId(1L);
        community.setPrivateCommunity(true);
        NetworkCommunityMember mod = new NetworkCommunityMember();
        mod.setCommunityId(7L);
        mod.setUserId(1L);
        mod.setModerator(true);
        NetworkCommunityMember w1 = new NetworkCommunityMember();
        w1.setCommunityId(7L);
        w1.setUserId(2L);
        w1.setPending(true);
        NetworkCommunityMember w2 = new NetworkCommunityMember();
        w2.setCommunityId(7L);
        w2.setUserId(3L);
        w2.setPending(true);

        when(communities.findBySlug("java-paris")).thenReturn(Optional.of(community));
        when(memberships.findByCommunityIdAndUserId(7L, 1L)).thenReturn(Optional.of(mod));
        when(memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(7L)).thenReturn(List.of(mod, w1, w2));
        when(network.activeCards(any())).thenReturn(java.util.Map.of());

        service.update(1L, "java-paris",
            new dev.swirlit.indezy.dto.NetworkCommunityDtos.NewCommunity("Java Paris", "Open group", false, null));

        assertThat(w1.isPending()).isFalse();
        assertThat(w2.isPending()).isFalse();
        verify(memberships).saveAllAndFlush(List.of(w1, w2));
        verify(notices).notifyMany(List.of(2L, 3L), 1L, NetworkNotificationType.COMMUNITY_ACCEPTED, null, 7L);
    }

    @Test
    void contactRetentionScrubsRecipientsAndDeletesDormantInvitationHashes() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        AccountEventService accountEvents = mock(AccountEventService.class);
        NetworkInvitationRepository invitations = mock(NetworkInvitationRepository.class);
        CompliancePackRepository packs = mock(CompliancePackRepository.class);
        CvShareRepository shares = mock(CvShareRepository.class);

        ContactRetentionService service = new ContactRetentionService(freelances, contacts, accountEvents);
        service.setCleanupRepositories(null, null, null, null, invitations);
        service.setRecipientRepositories(packs, shares);
        service.setTransactions(Transactions.inline());

        when(freelances.findContactRetentionWorkspaces()).thenReturn(List.<Object[]>of(new Object[] {1L, 10L, 3}));
        when(contacts.findDormant(eq(1L), any(), any())).thenReturn(List.of(50L));
        when(contacts.findNonBlankEmailsByIdIn(List.of(50L))).thenReturn(List.of("  Alice@Dormant.test ", " "));
        Contact dormant = new Contact();
        dormant.setId(50L);
        dormant.setFirstName("Alice");
        dormant.setLastName("Dormant");
        when(contacts.findAllById(List.of(50L))).thenReturn(List.of(dormant));

        assertThat(service.anonymizeDormant(LocalDateTime.of(2026, 6, 15, 3, 45))).isEqualTo(1);
        verify(invitations).deleteByContactIdIn(List.of(50L));
        verify(invitations).deleteByInviterIdAndEmailHashIn(eq(10L), anyCollection());
        verify(packs).anonymizeRecipients(eq(1L), eq(List.of("alice@dormant.test", "alice dormant")),
            eq(ContactRetentionService.PLACEHOLDER));
        verify(shares).anonymizeRecipients(eq(1L), eq(List.of("alice@dormant.test", "alice dormant")),
            eq(ContactRetentionService.PLACEHOLDER));
    }

    @Test
    void imageDimensionsAndContactPrivacyHelpersCoverEdgeBranches() {
        assertThatCode(() -> ImageDimensions.checkMaxPixels(null, 1000)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels(new byte[4], 1000)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels("NOT_AN_IMAGE_HEADER_BYTES".getBytes(StandardCharsets.US_ASCII), 1000))
            .doesNotThrowAnyException();
        java.io.ByteArrayOutputStream pngOut = new java.io.ByteArrayOutputStream();
        try {
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(10, 20, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", pngOut);
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
        byte[] png = pngOut.toByteArray();
        assertThatCode(() -> ImageDimensions.checkMaxPixels(png, 500)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(png, 100)).isInstanceOf(IllegalArgumentException.class);
        byte[] webpVp8x = new byte[] {
            'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', 'X',
            10, 0, 0, 0, 0, 0, 0, 0, 99, 0, 0, 49, 0, 0
        };
        assertThatCode(() -> ImageDimensions.checkMaxPixels(webpVp8x, 6000)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(webpVp8x, 1000)).isInstanceOf(IllegalArgumentException.class);
        byte[] webpVp8l = new byte[] {
            'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', 'L',
            5, 0, 0, 0, 0x2F, 0x3F, 0x00, 0x08, 0x00
        };
        assertThatCode(() -> ImageDimensions.checkMaxPixels(webpVp8l, 5000)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(webpVp8l, 10)).isInstanceOf(IllegalArgumentException.class);
        byte[] webpVp8 = new byte[] {
            'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' ',
            10, 0, 0, 0, 0, 0, 0, (byte) 0x9D, 0x01, 0x2A, 40, 0, 30, 0
        };
        assertThatCode(() -> ImageDimensions.checkMaxPixels(webpVp8, 5000)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(webpVp8, 100)).isInstanceOf(IllegalArgumentException.class);
        byte[] webpOther = new byte[] {
            'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'X', 'X', 'X', 'X',
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
        };
        assertThatCode(() -> ImageDimensions.checkMaxPixels(webpOther, 100)).doesNotThrowAnyException();

        assertThat(ContactPrivacyService.fullNameOf(null)).isNull();
        Contact blankContact = new Contact();
        blankContact.setFirstName(" ");
        blankContact.setLastName(null);
        assertThat(ContactPrivacyService.fullNameOf(blankContact)).isNull();
        assertThat(ContactPrivacyService.recipientTokens("A@B.test", "a@b.test")).containsExactly("a@b.test");
        assertThat(ContactPrivacyService.recipientTokens(null, "  ")).isEmpty();
    }

    @Test
    void documentFontRemoveAndProspectionSequenceStopBranches() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        DocumentFontFileRepository fonts = mock(DocumentFontFileRepository.class);
        InvoiceRepository invoices = mock(InvoiceRepository.class);
        QuoteRepository quotes = mock(QuoteRepository.class);
        DocumentFontService fontService = new DocumentFontService(
            freelances, fonts, mock(MalwareScanner.class), Transactions.inline());
        fontService.setDocumentReferences(invoices, quotes);

        Freelance f = new Freelance();
        f.setId(1L);
        BillingIdentity billing = new BillingIdentity();
        billing.setFontFileId(88L);
        f.setBilling(billing);
        when(freelances.findById(1L)).thenReturn(Optional.of(f));
        DocumentFontFile font = new DocumentFontFile();
        font.setId(88L);
        font.setFreelanceId(1L);
        when(fonts.findById(88L)).thenReturn(Optional.of(font));
        when(invoices.existsBySellerFontFileId(88L)).thenReturn(true);
        fontService.remove(1L);
        assertThat(f.getBilling().getFontFileId()).isNull();

        f.getBilling().setFontFileId(89L);
        DocumentFontFile font2 = new DocumentFontFile();
        font2.setId(89L);
        font2.setFreelanceId(1L);
        when(fonts.findById(89L)).thenReturn(Optional.of(font2));
        when(invoices.existsBySellerFontFileId(89L)).thenReturn(false);
        when(quotes.existsBySellerFontFileId(89L)).thenReturn(false);
        fontService.remove(1L);
        verify(fonts).deleteById(89L);

        CampaignRecipientRepository recipients = mock(CampaignRecipientRepository.class);
        CampaignSequenceStepRepository steps = mock(CampaignSequenceStepRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        UserRepository users = mock(UserRepository.class);
        ProspectionSequenceJob job = new ProspectionSequenceJob(
            recipients, steps, contacts, mock(ContactInteractionRepository.class), freelances,
            users, mock(BookingPageRepository.class), mock(ContactEmailService.class),
            mock(MailProperties.class), Transactions.inline(), FIXED);

        CampaignRecipient missingContact = new CampaignRecipient();
        missingContact.setId(1L);
        missingContact.setContactId(999L);
        missingContact.setStatus(CampaignRecipientStatus.ACTIVE);
        missingContact.setNextSendAt(NOW.minusSeconds(60));
        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(missingContact));
        when(recipients.findById(1L)).thenReturn(Optional.of(missingContact));
        when(contacts.findWithClientById(999L)).thenReturn(Optional.empty());
        assertThat(job.dispatchDue()).isZero();
        assertThat(missingContact.getStatus()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        CampaignRecipient dncRecip = new CampaignRecipient();
        dncRecip.setId(2L);
        dncRecip.setCampaignId(5L);
        dncRecip.setContactId(100L);
        dncRecip.setCurrentStep(1);
        dncRecip.setStatus(CampaignRecipientStatus.ACTIVE);
        dncRecip.setNextSendAt(NOW.minusSeconds(60));
        Contact dnc = new Contact();
        dnc.setId(100L);
        dnc.setDoNotContact(true);
        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(dncRecip));
        when(recipients.findById(2L)).thenReturn(Optional.of(dncRecip));
        when(contacts.findWithClientById(100L)).thenReturn(Optional.of(dnc));
        assertThat(job.dispatchDue()).isZero();
        assertThat(dncRecip.getStatus()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        f.setEmail("owner@test.dev");
        dev.swirlit.indezy.model.User activeUser = new dev.swirlit.indezy.model.User();
        activeUser.setId(10L);
        activeUser.setEmail("owner@test.dev");
        when(users.findByEmail("owner@test.dev")).thenReturn(Optional.of(activeUser));
        Contact reachable = new Contact();
        reachable.setId(101L);
        reachable.setEmail("reach@test.dev");
        CampaignRecipient noStep = new CampaignRecipient();
        noStep.setId(3L);
        noStep.setFreelanceId(1L);
        noStep.setCampaignId(5L);
        noStep.setContactId(101L);
        noStep.setCurrentStep(2);
        noStep.setStatus(CampaignRecipientStatus.ACTIVE);
        noStep.setNextSendAt(NOW.minusSeconds(60));
        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(noStep));
        when(recipients.findById(3L)).thenReturn(Optional.of(noStep));
        when(contacts.findWithClientById(101L)).thenReturn(Optional.of(reachable));
        when(steps.findByCampaignIdOrderByStepOrderAsc(5L)).thenReturn(List.of());
        assertThat(job.dispatchDue()).isZero();
        assertThat(noStep.getStatus()).isEqualTo(CampaignRecipientStatus.COMPLETED);
    }
}
