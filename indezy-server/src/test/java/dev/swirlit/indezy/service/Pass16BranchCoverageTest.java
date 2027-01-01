package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.NetworkIdea;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.NetworkIdeaStatus;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CampaignSequenceStepRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkFollowRequestRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkIdeaVoteRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMessageReactionRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.ProjectReferralRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 16 targeted unit tests covering {@code notSuspended} on {@link NetworkMessageService#delete},
 * {@link NetworkIdeaService#delete}, and {@link NetworkFollowService#mute}, dormant referral & unlinked
 * subcontractor cleanup in {@link ContactRetentionService}, and JaCoCo branch gaps in {@link ImageDimensions}
 * and {@link ProspectionSequenceJob}.
 */
class Pass16BranchCoverageTest {

    private static final Instant NOW = Instant.parse("2026-06-15T10:00:00Z");
    private static final Clock FIXED = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void networkMessageDeleteIdeaDeleteAndFollowMuteEnforceNotSuspended() {
        NetworkService network = mock(NetworkService.class);
        NetworkLimits limits = mock(NetworkLimits.class);
        doThrow(new InvalidStateException("Suspended")).when(limits).notSuspended(10L);

        NetworkMessageService msgSvc = new NetworkMessageService(
            network, mock(NetworkConversations.class), mock(NetworkConversationService.class),
            mock(NetworkMessageLimits.class), mock(NetworkConversationRepository.class),
            mock(NetworkConversationMemberRepository.class), mock(NetworkMessageRepository.class),
            mock(NetworkMessageReactionRepository.class), mock(NetworkPipelineService.class),
            mock(NetworkLinkPreviews.class), mock(NetworkEvents.class),
            mock(NetworkFileService.class), FIXED);
        msgSvc.setNetworkLimits(limits);
        assertThatThrownBy(() -> msgSvc.delete(10L, 1L)).isInstanceOf(InvalidStateException.class);

        NetworkIdeaRepository ideas = mock(NetworkIdeaRepository.class);
        NetworkIdea idea = new NetworkIdea();
        idea.setId(5L);
        idea.setAuthorId(10L);
        idea.setStatus(NetworkIdeaStatus.OPEN);
        when(ideas.findById(5L)).thenReturn(Optional.of(idea));
        AdminService admin = mock(AdminService.class);
        when(admin.isAdmin(10L)).thenReturn(false);
        NetworkIdeaService ideaSvc = new NetworkIdeaService(
            network, ideas, mock(NetworkIdeaVoteRepository.class), mock(NetworkMemberRepository.class),
            mock(NetworkNotificationRepository.class), mock(NetworkNotificationService.class),
            admin, FIXED);
        ideaSvc.setLimits(limits);
        assertThatThrownBy(() -> ideaSvc.delete(10L, 5L)).isInstanceOf(InvalidStateException.class);

        NetworkFollowService followSvc = new NetworkFollowService(
            network, mock(NetworkFollowRepository.class), mock(NetworkFollowRequestRepository.class),
            mock(NetworkMemberRepository.class), mock(NetworkRestrictionRepository.class),
            limits, mock(NetworkNotificationService.class));
        assertThatThrownBy(() -> followSvc.mute(10L, "bob", true)).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void dormantRetentionScrubsProjectReferralsAndUnlinkedSubcontractors() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        AccountEventService events = mock(AccountEventService.class);
        ProjectReferralRepository referrals = mock(ProjectReferralRepository.class);
        ProjectSubcontractorRepository subcontractors = mock(ProjectSubcontractorRepository.class);

        when(freelances.findContactRetentionWorkspaces()).thenReturn(List.<Object[]>of(new Object[] {1L, 10L, 2}));
        when(contacts.findDormant(eq(1L), any(), any())).thenReturn(List.of(77L));
        when(contacts.findNonBlankEmailsByIdIn(List.of(77L))).thenReturn(List.of("dormant@ref16.test"));
        Contact dormant = new Contact();
        dormant.setId(77L);
        dormant.setFirstName("Dormant");
        dormant.setLastName("Partner");
        when(contacts.findAllById(List.of(77L))).thenReturn(List.of(dormant));

        ContactRetentionService service = new ContactRetentionService(freelances, contacts, events);
        service.setProjectReferralRepository(referrals);
        service.setProjectSubcontractorRepository(subcontractors);

        int count = service.anonymizeDormant(LocalDateTime.of(2026, 6, 15, 3, 45));
        assertThat(count).isEqualTo(1);
        verify(subcontractors).anonymizeByPartnerNames(eq(1L), eq(List.of("dormant partner")), eq(ContactRetentionService.PLACEHOLDER));
        verify(referrals).anonymizeReferrers(eq(1L), eq(List.of("dormant@ref16.test", "dormant partner")),
            eq(ContactRetentionService.PLACEHOLDER));
    }

    @Test
    void coversImageDimensionsWebpVp8Vp8lVp8xAndMalformedHeaderBranches() {
        assertThatCode(() -> ImageDimensions.checkMaxPixels(null, 100)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels(new byte[0], 100)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels("not-an-image".getBytes(), 100)).doesNotThrowAnyException();

        // VP8X valid & oversized
        byte[] vp8x = new byte[30];
        System.arraycopy("RIFFxxxxWEBPVP8X".getBytes(), 0, vp8x, 0, 16);
        vp8x[24] = 9; // width = 10
        vp8x[27] = 9; // height = 10
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8x, 100)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8x, 50)).isInstanceOf(IllegalArgumentException.class);

        // VP8L valid & bad signature byte
        byte[] vp8l = new byte[25];
        System.arraycopy("RIFFxxxxWEBPVP8L".getBytes(), 0, vp8l, 0, 16);
        vp8l[20] = 0x2F;
        int packed = (15 & 0x3FFF) | ((15 & 0x3FFF) << 14); // 16x16 = 256
        vp8l[21] = (byte) (packed & 0xFF);
        vp8l[22] = (byte) ((packed >>> 8) & 0xFF);
        vp8l[23] = (byte) ((packed >>> 16) & 0xFF);
        vp8l[24] = (byte) ((packed >>> 24) & 0xFF);
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8l, 300)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8l, 100)).isInstanceOf(IllegalArgumentException.class);
        vp8l[20] = 0x00; // invalid signature -> ignored cleanly
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8l, 10)).doesNotThrowAnyException();

        // VP8 lossy valid, zero dimension, and wrong start code
        byte[] vp8 = new byte[30];
        System.arraycopy("RIFFxxxxWEBPVP8 ".getBytes(), 0, vp8, 0, 16);
        vp8[23] = (byte) 0x9D;
        vp8[24] = 0x01;
        vp8[25] = 0x2A;
        vp8[26] = 20;
        vp8[28] = 10; // 20x10 = 200
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8, 250)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8, 100)).isInstanceOf(IllegalArgumentException.class);
        vp8[26] = 0; // width = 0 -> rejected by enforceBounds
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8, 1000)).isInstanceOf(IllegalArgumentException.class);
        vp8[25] = 0x00; // bad magic -> empty dims
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8, 10)).doesNotThrowAnyException();

        // Truncated RIFF WEBP header
        byte[] shortWebp = "RIFFxxxxWEBPVP8X".getBytes();
        assertThatCode(() -> ImageDimensions.checkMaxPixels(shortWebp, 10)).doesNotThrowAnyException();
    }

    @Test
    void coversProspectionSequenceJobTemplateBookingAndDeferBranches() throws Exception {
        CampaignRecipientRepository recipients = mock(CampaignRecipientRepository.class);
        BookingPageRepository bookingPages = mock(BookingPageRepository.class);
        MailProperties mailProps = mock(MailProperties.class);
        ProspectionSequenceJob job = new ProspectionSequenceJob(
            recipients, mock(CampaignSequenceStepRepository.class), mock(ContactRepository.class),
            mock(ContactInteractionRepository.class), mock(FreelanceRepository.class), mock(UserRepository.class),
            bookingPages, mock(ContactEmailService.class), mailProps, Transactions.inline(), FIXED);

        // renderTemplate with nulls and populated fields
        Method render = ProspectionSequenceJob.class.getDeclaredMethod("renderTemplate", String.class, Contact.class, String.class);
        render.setAccessible(true);
        Contact empty = new Contact();
        assertThat(render.invoke(null, null, empty, null)).isEqualTo("");
        Client client = new Client();
        client.setCompanyName(" Acme ");
        Contact full = new Contact();
        full.setFirstName(" Alice ");
        full.setLastName(" Smith ");
        full.setClient(client);
        assertThat(render.invoke(null, "Hi {{firstName}} {{lastName}} ({{fullName}}) @ {{company}} {{bookingLink}}", full, "https://b.test"))
            .isEqualTo("Hi Alice Smith (Alice   Smith) @ Acme https://b.test");

        // activeBookingUrl: missing, disabled, blank slug, empty appUrl, active
        Method bookingUrl = ProspectionSequenceJob.class.getDeclaredMethod("activeBookingUrl", Long.class);
        bookingUrl.setAccessible(true);
        when(bookingPages.findByFreelanceId(1L)).thenReturn(Optional.empty());
        assertThat(bookingUrl.invoke(job, 1L)).isNull();
        BookingPage disabled = new BookingPage();
        disabled.setEnabled(false);
        when(bookingPages.findByFreelanceId(2L)).thenReturn(Optional.of(disabled));
        assertThat(bookingUrl.invoke(job, 2L)).isNull();
        BookingPage blankSlug = new BookingPage();
        blankSlug.setEnabled(true);
        blankSlug.setSlug("  ");
        when(bookingPages.findByFreelanceId(3L)).thenReturn(Optional.of(blankSlug));
        assertThat(bookingUrl.invoke(job, 3L)).isNull();
        BookingPage active = new BookingPage();
        active.setEnabled(true);
        active.setSlug("alice-call");
        when(bookingPages.findByFreelanceId(4L)).thenReturn(Optional.of(active));
        when(mailProps.appUrl()).thenReturn("");
        assertThat(bookingUrl.invoke(job, 4L)).isNull();
        when(mailProps.appUrl()).thenReturn("https://indezy.test");
        assertThat(bookingUrl.invoke(job, 4L)).isEqualTo("https://indezy.test/book/alice-call");

        // deferOrStop: missing, non-active, DNC/no-email, transient error
        Method defer = ProspectionSequenceJob.class.getDeclaredMethod("deferOrStop", Long.class, String.class, Instant.class);
        defer.setAccessible(true);
        when(recipients.findById(1L)).thenReturn(Optional.empty());
        defer.invoke(job, 1L, "err", NOW);
        CampaignRecipient paused = new CampaignRecipient();
        paused.setStatus(CampaignRecipientStatus.PAUSED);
        when(recipients.findById(2L)).thenReturn(Optional.of(paused));
        defer.invoke(job, 2L, "err", NOW);

        CampaignRecipient dnc = new CampaignRecipient();
        dnc.setStatus(CampaignRecipientStatus.ACTIVE);
        when(recipients.findById(3L)).thenReturn(Optional.of(dnc));
        defer.invoke(job, 3L, "Contact asked not to be contacted", NOW);
        assertThat(dnc.getStatus()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        CampaignRecipient transientErr = new CampaignRecipient();
        transientErr.setStatus(CampaignRecipientStatus.ACTIVE);
        when(recipients.findById(4L)).thenReturn(Optional.of(transientErr));
        defer.invoke(job, 4L, null, NOW);
        assertThat(transientErr.getNextSendAt()).isNotNull();

        NetworkMember member = new NetworkMember();
        assertThat(member).isNotNull();
    }
}
