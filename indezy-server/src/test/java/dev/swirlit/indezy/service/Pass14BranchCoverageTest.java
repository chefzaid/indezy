package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkMessageDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.CampaignSequenceStep;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.DocumentLetterhead;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CampaignSequenceStepRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.DocumentLetterheadRepository;
import dev.swirlit.indezy.repository.ForwardedExpenseDraftRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkLikeRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.NetworkPageViewRepository;
import dev.swirlit.indezy.repository.NetworkPostDismissalRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.NetworkTagFollowRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;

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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 14 targeted branch coverage for {@link ProspectionSequenceJob}, {@link DocumentLetterheadService},
 * {@link ImageDimensions}, {@link ContactRetentionService} unlinked PII, and {@code NetworkLimits.notSuspended}.
 */
class Pass14BranchCoverageTest {

    private static final Instant NOW = Instant.parse("2026-06-10T10:00:00Z");
    private static final Clock FIXED = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void prospectionSequenceJobCoversOptimisticRaceRepliedStopDeferAndBookingUrlBranches() {
        CampaignRecipientRepository recipients = mock(CampaignRecipientRepository.class);
        CampaignSequenceStepRepository steps = mock(CampaignSequenceStepRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        UserRepository users = mock(UserRepository.class);
        BookingPageRepository bookingPages = mock(BookingPageRepository.class);
        ContactEmailService contactEmails = mock(ContactEmailService.class);
        MailProperties mailProps = mock(MailProperties.class);
        when(mailProps.appUrl()).thenReturn("https://indezy.test");

        ProspectionSequenceJob job = new ProspectionSequenceJob(
            recipients, steps, contacts, interactions, freelances, users, bookingPages,
            contactEmails, mailProps, Transactions.inline(), FIXED);

        // 1) Optimistic lock race & already-replied contact
        CampaignRecipient rRace = new CampaignRecipient();
        rRace.setId(1L);
        CampaignRecipient rReplied = new CampaignRecipient();
        rReplied.setId(2L);
        rReplied.setFreelanceId(10L);
        rReplied.setContactId(20L);
        rReplied.setCampaignId(30L);
        rReplied.setStatus(CampaignRecipientStatus.ACTIVE);
        rReplied.setCurrentStep(1);
        rReplied.setNextSendAt(NOW.minusSeconds(60));
        rReplied.setCreatedAt(LocalDateTime.of(2026, 6, 1, 9, 0));

        CampaignRecipient rDefer = new CampaignRecipient();
        rDefer.setId(3L);
        rDefer.setFreelanceId(10L);
        rDefer.setContactId(21L);
        rDefer.setCampaignId(30L);
        rDefer.setStatus(CampaignRecipientStatus.ACTIVE);
        rDefer.setCurrentStep(1);
        rDefer.setNextSendAt(NOW.minusSeconds(60));
        rDefer.setCreatedAt(LocalDateTime.of(2026, 6, 1, 9, 0));

        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(rRace, rReplied, rDefer));
        when(recipients.findById(1L)).thenThrow(new OptimisticLockingFailureException("race"));
        when(recipients.findById(2L)).thenReturn(Optional.of(rReplied));
        when(recipients.findById(3L)).thenReturn(Optional.of(rDefer));

        Client client = new Client();
        client.setCompanyName("Acme");
        Contact c20 = new Contact();
        c20.setId(20L);
        c20.setFirstName("Ada");
        c20.setLastName("Lovelace");
        c20.setEmail("ada@acme.test");
        c20.setClient(client);
        Contact c21 = new Contact();
        c21.setId(21L);
        c21.setFirstName("Grace");
        c21.setLastName("Hopper");
        c21.setEmail("grace@acme.test");
        c21.setClient(client);
        when(contacts.findWithClientById(20L)).thenReturn(Optional.of(c20));
        when(contacts.findWithClientById(21L)).thenReturn(Optional.of(c21));

        Freelance fl = new Freelance();
        fl.setId(10L);
        fl.setEmail("owner@indezy.test");
        when(freelances.findById(10L)).thenReturn(Optional.of(fl));
        User owner = new User();
        owner.setId(99L);
        owner.setLanguagePreference("en");
        when(users.findByEmail("owner@indezy.test")).thenReturn(Optional.of(owner));

        ContactInteraction reply = new ContactInteraction();
        reply.setCreatedAt(LocalDateTime.of(2026, 6, 2, 12, 0));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(20L)).thenReturn(List.of(reply));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(21L)).thenReturn(List.of());

        CampaignSequenceStep step1 = new CampaignSequenceStep();
        step1.setStepOrder(1);
        step1.setSubjectTemplate("Hello {{firstName}} at {{company}}");
        step1.setBodyTemplate("Hi {{fullName}}");
        step1.setIncludeBookingLink(true);
        when(steps.findByCampaignIdOrderByStepOrderAsc(30L)).thenReturn(List.of(step1));

        BookingPage page = new BookingPage();
        page.setEnabled(true);
        page.setSlug("alice-call");
        when(bookingPages.findByFreelanceId(10L)).thenReturn(Optional.of(page));

        // Send throws InvalidStateException (daily cap) -> defer to next business slot
        when(contactEmails.send(eq(99L), eq(10L), eq(21L), any()))
            .thenThrow(new InvalidStateException("Daily send limit reached"));

        assertThat(job.dispatchDue()).isZero();
        assertThat(rReplied.getStatus()).isEqualTo(CampaignRecipientStatus.REPLIED);
        assertThat(rDefer.getStatus()).isEqualTo(CampaignRecipientStatus.ACTIVE);
        assertThat(rDefer.getNextSendAt()).isAfter(NOW);
    }

    @Test
    void documentLetterheadServiceReclaimsUnreferencedAndKeepsReferenced() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        DocumentLetterheadRepository letterheads = mock(DocumentLetterheadRepository.class);
        InvoiceRepository invoices = mock(InvoiceRepository.class);
        QuoteRepository quotes = mock(QuoteRepository.class);
        MalwareScanner scanner = mock(MalwareScanner.class);

        DocumentLetterheadService service = new DocumentLetterheadService(freelances, letterheads, scanner, Transactions.inline());
        service.setDocumentReferences(invoices, quotes);

        Freelance fl = new Freelance();
        fl.setId(5L);
        BillingIdentity b = new BillingIdentity();
        b.setLetterheadId(100L);
        fl.setBilling(b);
        when(freelances.findById(5L)).thenReturn(Optional.of(fl));
        when(freelances.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        // Referenced by invoice -> kept
        when(invoices.existsBySellerLetterheadId(100L)).thenReturn(true);
        service.remove(5L);
        verify(letterheads, never()).deleteById(100L);

        // Unreferenced -> reclaimed
        b.setLetterheadId(101L);
        when(invoices.existsBySellerLetterheadId(101L)).thenReturn(false);
        when(quotes.existsBySellerLetterheadId(101L)).thenReturn(false);
        service.remove(5L);
        verify(letterheads).deleteById(101L);

        // Empty / oversized bytes rejected before scanning
        assertThatThrownBy(() -> service.upload(5L, "empty.pdf", new byte[0]))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.upload(5L, "huge.pdf", new byte[DocumentLetterhead.MAX_BYTES + 1]))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void imageDimensionsCoversNullEmptyShortWebpAndZeroDimensionRejection() {
        assertThatCode(() -> ImageDimensions.checkMaxPixels(null, ImageDimensions.MAX_PIXELS)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels(new byte[0], ImageDimensions.MAX_PIXELS)).doesNotThrowAnyException();

        // VP8 lossy with 0 width -> rejected by enforceBounds
        byte[] vp8Zero = new byte[30];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, vp8Zero, 0, 4);
        System.arraycopy("WEBPVP8 ".getBytes(StandardCharsets.US_ASCII), 0, vp8Zero, 8, 8);
        vp8Zero[23] = (byte) 0x9D;
        vp8Zero[24] = 0x01;
        vp8Zero[25] = 0x2A;
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8Zero, ImageDimensions.MAX_PIXELS))
            .isInstanceOf(IllegalArgumentException.class);

        // Truncated VP8L (< 25 bytes) and bad signature byte -> tolerated
        byte[] vp8lShort = "RIFF0000WEBPVP8L123456".getBytes(StandardCharsets.US_ASCII);
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8lShort, ImageDimensions.MAX_PIXELS)).doesNotThrowAnyException();
        byte[] vp8lBadSig = new byte[25];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, vp8lBadSig, 0, 4);
        System.arraycopy("WEBPVP8L".getBytes(StandardCharsets.US_ASCII), 0, vp8lBadSig, 8, 8);
        vp8lBadSig[20] = 0x11;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8lBadSig, ImageDimensions.MAX_PIXELS)).doesNotThrowAnyException();
    }

    @Test
    void contactRetentionScrubsUnlinkedEmailAndValidatorPii() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        AccountEventService events = mock(AccountEventService.class);
        BookingRepository bookingRepo = mock(BookingRepository.class);
        TestimonialRepository testimonialRepo = mock(TestimonialRepository.class);
        ForwardedExpenseDraftRepository forwardedRepo = mock(ForwardedExpenseDraftRepository.class);
        InboxEmailRepository inboxRepo = mock(InboxEmailRepository.class);
        ActivityReportRepository reportRepo = mock(ActivityReportRepository.class);

        ContactRetentionService retention = new ContactRetentionService(freelances, contacts, events);
        retention.setBookingRepository(bookingRepo);
        retention.setCleanupRepositories(null, null, inboxRepo, testimonialRepo, null);
        retention.setForwardedExpenseDraftRepository(forwardedRepo);
        retention.setActivityReportRepository(reportRepo);

        Contact c = new Contact();
        c.setId(50L);
        c.setFirstName("Claire");
        c.setLastName("Moreau");
        when(freelances.findContactRetentionWorkspaces()).thenReturn(List.<Object[]>of(new Object[] {10L, 1L, 3}));
        when(contacts.findDormant(any(), any(), any())).thenReturn(List.of(50L));
        when(contacts.findNonBlankEmailsByIdIn(List.of(50L))).thenReturn(List.of("Claire@Client.fr"));
        when(contacts.findAllById(List.of(50L))).thenReturn(List.of(c));

        assertThat(retention.anonymizeDormant(LocalDateTime.of(2026, 12, 31, 3, 0))).isEqualTo(1);
        verify(bookingRepo).anonymizeByEmails(eq(10L), eq(List.of("claire@client.fr")), any());
        verify(testimonialRepo).anonymizeByEmails(eq(10L), eq(List.of("claire@client.fr")), any());
        verify(forwardedRepo).clearSenderByEmails(10L, List.of("claire@client.fr"));
        verify(inboxRepo).anonymizeBySenders(10L, List.of("claire@client.fr"));
        verify(reportRepo).anonymizeValidatorNames(eq(10L), eq(List.of("claire moreau")), any());
    }

    @Test
    void networkServicesRejectSuspendedMembers() {
        NetworkLimits limits = mock(NetworkLimits.class);
        doThrow(new InvalidStateException("Suspended")).when(limits).notSuspended(anyLong());

        NetworkService network = mock(NetworkService.class);
        NetworkMember member = new NetworkMember();
        member.setUserId(7L);
        when(network.requireMember(7L)).thenReturn(member);

        NetworkPageViewService pageViews = new NetworkPageViewService(
            network, mock(NetworkFollowService.class), mock(NetworkMemberRepository.class),
            mock(NetworkPageViewRepository.class), mock(NetworkRestrictionRepository.class), FIXED);
        pageViews.setLimits(limits);
        assertThatThrownBy(() -> pageViews.setPrivateViewing(7L, true)).isInstanceOf(InvalidStateException.class);

        NetworkNotificationService notifications = new NetworkNotificationService(
            mock(NetworkCommunityRepository.class), mock(NetworkIdeaRepository.class),
            mock(NetworkMeetupRepository.class), network, mock(NetworkMemberRepository.class),
            mock(NetworkNotificationRepository.class), mock(NetworkRestrictionRepository.class),
            mock(NetworkPostRepository.class), mock(NetworkEvents.class));
        notifications.setLimits(limits);
        assertThatThrownBy(() -> notifications.saveSettings(7L, null)).isInstanceOf(InvalidStateException.class);

        NetworkForYouService forYou = new NetworkForYouService(
            network, mock(NetworkPostService.class), mock(NetworkFollowService.class),
            mock(NetworkPostRepository.class), mock(NetworkMemberRepository.class),
            mock(NetworkRestrictionRepository.class), mock(NetworkTagFollowRepository.class),
            mock(NetworkLikeRepository.class), mock(NetworkPostDismissalRepository.class), FIXED);
        forYou.setLimits(limits);
        assertThatThrownBy(() -> forYou.dismiss(7L, 1L, true)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> forYou.resetDismissals(7L)).isInstanceOf(InvalidStateException.class);

        NetworkConversationService convs = new NetworkConversationService(
            network, mock(NetworkFollowService.class), mock(NetworkConversations.class),
            mock(NetworkMessageLimits.class), mock(NetworkConversationRepository.class),
            mock(NetworkConversationMemberRepository.class), mock(NetworkMessageRepository.class),
            null, FIXED, mock(NetworkEvents.class));
        convs.setNetworkLimits(limits);
        assertThatThrownBy(() -> convs.settings(7L, 1L, new NetworkMessageDtos.Settings(true, false)))
            .isInstanceOf(InvalidStateException.class);
    }
}
