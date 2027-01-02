package dev.swirlit.indezy.service;

import dev.swirlit.indezy.controller.ProfileImportController;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.CampaignSequenceStep;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CampaignSequenceStepRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 19 targeted unit tests covering Batch EN {@code notSuspended} & ClamAV upload scanning,
 * and closing JaCoCo branch gaps in {@link ProspectionSequenceJob} and {@link NetworkReviewNudgeService}.
 */
class Pass19BranchCoverageTest {

    private static final Instant NOW = Instant.parse("2026-08-05T10:00:00Z");
    private static final Clock FIXED = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void batchEnSuspensionAndProfileImportClamAvChecks() {
        NetworkService network = mock(NetworkService.class);
        NetworkLimits limits = mock(NetworkLimits.class);
        doThrow(new InvalidStateException("Suspended")).when(limits).notSuspended(42L);

        NetworkCommunityService communityService = new NetworkCommunityService(
            network, mock(NetworkPostService.class), mock(NetworkFeedService.class),
            mock(NetworkCommunityRepository.class), mock(NetworkCommunityMemberRepository.class),
            mock(NetworkMemberRepository.class), mock(dev.swirlit.indezy.repository.NetworkPostRepository.class),
            mock(dev.swirlit.indezy.admin.AdminService.class), mock(NetworkNotificationService.class));
        communityService.setLimits(limits);
        assertThatThrownBy(() -> communityService.leave(42L, "java")).isInstanceOf(InvalidStateException.class);

        NetworkGroupService groupService = new NetworkGroupService(
            network, mock(NetworkFollowService.class), mock(NetworkConversationService.class),
            mock(NetworkMessageLimits.class), mock(NetworkConversationRepository.class),
            mock(NetworkConversationMemberRepository.class), mock(NetworkFollowRepository.class),
            mock(dev.swirlit.indezy.repository.NetworkRestrictionRepository.class),
            mock(dev.swirlit.indezy.realtime.NetworkEvents.class));
        groupService.setNetworkLimits(limits);
        assertThatThrownBy(() -> groupService.leave(42L, 9L)).isInstanceOf(InvalidStateException.class);

        MalwareScanner scanner = mock(MalwareScanner.class);
        when(scanner.scan(any())).thenReturn(Optional.of("Eicar-Test-Signature"));
        ProfileImportController controller = new ProfileImportController(FIXED);
        ReflectionTestUtils.invokeMethod(controller, "setMalwareScanner", scanner);

        MockMultipartFile infectedCv = new MockMultipartFile("file", "cv.pdf", "application/pdf", "%PDF-1.4 payload".getBytes());
        assertThatThrownBy(() -> controller.cv(infectedCv))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Eicar-Test-Signature");

        MockMultipartFile infectedLinkedin = new MockMultipartFile("file", "profile.pdf", "application/pdf", "%PDF-1.4 payload".getBytes());
        assertThatThrownBy(() -> controller.linkedin(infectedLinkedin))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Eicar-Test-Signature");

        MockMultipartFile empty = new MockMultipartFile("file", "cv.pdf", "application/pdf", new byte[0]);
        assertThatThrownBy(() -> controller.cv(empty)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.linkedin(empty)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void prospectionSequenceJobCoversSkipAndStopBranches() {
        CampaignRecipientRepository recipients = mock(CampaignRecipientRepository.class);
        CampaignSequenceStepRepository steps = mock(CampaignSequenceStepRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        UserRepository users = mock(UserRepository.class);
        BookingPageRepository bookingPages = mock(BookingPageRepository.class);
        ContactEmailService contactEmails = mock(ContactEmailService.class);
        ProspectionSequenceJob job = new ProspectionSequenceJob(
            recipients, steps, contacts, interactions, freelances, users, bookingPages,
            contactEmails, null, Transactions.inline(), FIXED);

        CampaignRecipient rRace = recipient(1L, 10L, 100L, 200L, 1, NOW.minusSeconds(60));
        CampaignRecipient rNotActive = recipient(2L, 10L, 101L, 200L, 1, NOW.minusSeconds(60));
        rNotActive.setStatus(CampaignRecipientStatus.PAUSED);
        CampaignRecipient rDnc = recipient(3L, 10L, 102L, 200L, 1, NOW.minusSeconds(60));
        CampaignRecipient rNoOwner = recipient(4L, 11L, 103L, 200L, 1, NOW.minusSeconds(60));
        CampaignRecipient rReplied = recipient(5L, 10L, 104L, 200L, 1, NOW.minusSeconds(60));
        rReplied.setCreatedAt(LocalDateTime.of(2026, 8, 1, 9, 0));
        CampaignRecipient rNoStep = recipient(6L, 10L, 105L, 201L, 3, NOW.minusSeconds(60));

        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(any(), any(), any()))
            .thenReturn(List.of(rRace, rNotActive, rDnc, rNoOwner, rReplied, rNoStep));
        when(recipients.findById(1L)).thenThrow(new OptimisticLockingFailureException("race"));
        when(recipients.findById(2L)).thenReturn(Optional.of(rNotActive));
        when(recipients.findById(3L)).thenReturn(Optional.of(rDnc));
        when(recipients.findById(4L)).thenReturn(Optional.of(rNoOwner));
        when(recipients.findById(5L)).thenReturn(Optional.of(rReplied));
        when(recipients.findById(6L)).thenReturn(Optional.of(rNoStep));

        Freelance f10 = new Freelance();
        f10.setId(10L);
        f10.setEmail("owner@indezy.test");
        when(freelances.findById(10L)).thenReturn(Optional.of(f10));
        when(freelances.findById(11L)).thenReturn(Optional.empty());
        User owner = new User();
        owner.setId(50L);
        owner.setEmail("owner@indezy.test");
        when(users.findByEmail("owner@indezy.test")).thenReturn(Optional.of(owner));

        when(contacts.findWithClientById(102L)).thenReturn(Optional.of(contact(102L, "Dnc", "User", "dnc@test.example", true)));
        when(contacts.findWithClientById(103L)).thenReturn(Optional.of(contact(103L, "No", "Owner", "no@test.example", false)));
        when(contacts.findWithClientById(104L)).thenReturn(Optional.of(contact(104L, "Rep", "Lied", "rep@test.example", false)));
        when(contacts.findWithClientById(105L)).thenReturn(Optional.of(contact(105L, "No", "Step", "ns@test.example", false)));

        ContactInteraction replyEx = new ContactInteraction();
        replyEx.setCreatedAt(LocalDateTime.of(2026, 8, 2, 10, 0));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(104L)).thenReturn(List.of(replyEx));
        when(steps.findByCampaignIdOrderByStepOrderAsc(201L)).thenReturn(List.of(step(1, 0, "Hi", "Body", false)));

        assertThat(job.dispatchDue()).isZero();
        assertThat(rDnc.getStatus()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);
        assertThat(rReplied.getStatus()).isEqualTo(CampaignRecipientStatus.REPLIED);
        assertThat(rNoStep.getStatus()).isEqualTo(CampaignRecipientStatus.COMPLETED);
    }

    @Test
    void prospectionSequenceJobCoversSendAdvanceDeferAndBookingBranches() {
        CampaignRecipientRepository recipients = mock(CampaignRecipientRepository.class);
        CampaignSequenceStepRepository steps = mock(CampaignSequenceStepRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        UserRepository users = mock(UserRepository.class);
        BookingPageRepository bookingPages = mock(BookingPageRepository.class);
        ContactEmailService contactEmails = mock(ContactEmailService.class);
        MailProperties mailProps = new MailProperties("re_key", "Indezy <noreply@indezy.test>", "https://indezy.test/", "https://api.resend.com");
        ProspectionSequenceJob job = new ProspectionSequenceJob(
            recipients, steps, contacts, interactions, freelances, users, bookingPages,
            contactEmails, mailProps, Transactions.inline(), FIXED);

        CampaignRecipient rSendNext = recipient(7L, 10L, 106L, 202L, 1, NOW.minusSeconds(60));
        CampaignRecipient rSendDone = recipient(8L, 10L, 107L, 203L, 1, NOW.minusSeconds(60));
        CampaignRecipient rDncError = recipient(9L, 10L, 108L, 202L, 1, NOW.minusSeconds(60));
        CampaignRecipient rDeferError = recipient(10L, 10L, 109L, 202L, 1, NOW.minusSeconds(60));
        CampaignRecipient rRuntimeErr = recipient(11L, 10L, 110L, 202L, 1, NOW.minusSeconds(60));
        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(any(), any(), any()))
            .thenReturn(List.of(rSendNext, rSendDone, rDncError, rDeferError, rRuntimeErr));
        when(recipients.findById(7L)).thenReturn(Optional.of(rSendNext));
        when(recipients.findById(8L)).thenReturn(Optional.of(rSendDone));
        when(recipients.findById(9L)).thenReturn(Optional.of(rDncError));
        when(recipients.findById(10L)).thenReturn(Optional.of(rDeferError));
        when(recipients.findById(11L)).thenReturn(Optional.of(rRuntimeErr));

        Freelance f10 = new Freelance();
        f10.setId(10L);
        f10.setEmail("owner@indezy.test");
        when(freelances.findById(10L)).thenReturn(Optional.of(f10));
        User owner = new User();
        owner.setId(50L);
        owner.setEmail("owner@indezy.test");
        owner.setLanguagePreference("en");
        when(users.findByEmail("owner@indezy.test")).thenReturn(Optional.of(owner));

        when(contacts.findWithClientById(106L)).thenReturn(Optional.of(contact(106L, "Alice", "Dupont", "alice@test.example", false)));
        when(contacts.findWithClientById(107L)).thenReturn(Optional.of(contact(107L, "Bob", "Martin", "bob@test.example", false)));
        when(contacts.findWithClientById(108L)).thenReturn(Optional.of(contact(108L, "Err", "Dnc", "errdnc@test.example", false)));
        when(contacts.findWithClientById(109L)).thenReturn(Optional.of(contact(109L, "Err", "Defer", "errdef@test.example", false)));
        when(contacts.findWithClientById(110L)).thenReturn(Optional.of(contact(110L, "Err", "Rt", "errrt@test.example", false)));

        CampaignSequenceStep step1 = step(1, 0, "Hello {{firstName}}", "Hi {{fullName}} at {{company}}", true);
        CampaignSequenceStep step2 = step(2, 3, "Follow-up", "Ping", false);
        when(steps.findByCampaignIdOrderByStepOrderAsc(202L)).thenReturn(List.of(step1, step2));
        when(steps.findByCampaignIdOrderByStepOrderAsc(203L)).thenReturn(List.of(step1));

        BookingPage page = new BookingPage();
        page.setEnabled(true);
        page.setSlug("alice-call");
        when(bookingPages.findByFreelanceId(10L)).thenReturn(Optional.of(page));

        doThrow(new InvalidStateException("Contact asked not to be contacted"))
            .when(contactEmails).send(any(), any(), org.mockito.ArgumentMatchers.eq(108L), any());
        doThrow(new InvalidStateException("Daily send quota reached"))
            .when(contactEmails).send(any(), any(), org.mockito.ArgumentMatchers.eq(109L), any());
        doThrow(new IllegalStateException("SMTP timeout"))
            .when(contactEmails).send(any(), any(), org.mockito.ArgumentMatchers.eq(110L), any());

        assertThat(job.dispatchDue()).isEqualTo(2);
        assertThat(rSendNext.getCurrentStep()).isEqualTo(2);
        assertThat(rSendDone.getStatus()).isEqualTo(CampaignRecipientStatus.COMPLETED);
        assertThat(rDncError.getStatus()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);
        assertThat(rDeferError.getStatus()).isEqualTo(CampaignRecipientStatus.ACTIVE);
        verify(contactEmails).send(org.mockito.ArgumentMatchers.eq(50L), org.mockito.ArgumentMatchers.eq(10L),
            org.mockito.ArgumentMatchers.eq(106L), any());
    }

    @Test
    void networkReviewNudgeServiceCoversPaidThreeMonthsInterviewAndDedupBranches() {
        NetworkService network = mock(NetworkService.class);
        NetworkReviewRepository reviews = mock(NetworkReviewRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        InvoiceRepository invoices = mock(InvoiceRepository.class);

        NetworkReviewNudgeService service = new NetworkReviewNudgeService(network, reviews, projects);
        service.setInvoices(invoices);
        service.setClock(FIXED);

        Client paidClient = client(1L, "Paid Client", true);
        Client esn = client(2L, "ESN Partner", false);
        Client oldMissionClient = client(3L, "Long Mission Co", true);
        Client lostClient = client(4L, "Lost Interview Co", true);
        Client staleLostClient = client(5L, "Stale Lost Co", true);

        Project wonPaid = new Project();
        wonPaid.setId(10L);
        wonPaid.setRole("Lead Dev");
        wonPaid.setStatus(ProjectStatus.WON);
        wonPaid.setClient(paidClient);
        wonPaid.setMiddleman(esn);
        wonPaid.setStartDate(LocalDate.of(2026, 7, 15));

        Project wonThreeMonths = new Project();
        wonThreeMonths.setId(11L);
        wonThreeMonths.setRole("Architect");
        wonThreeMonths.setStatus(ProjectStatus.WON);
        wonThreeMonths.setClient(oldMissionClient);
        wonThreeMonths.setMiddleman(oldMissionClient);
        wonThreeMonths.setStartDate(LocalDate.of(2026, 3, 1));

        Project lostRecent = new Project();
        lostRecent.setId(12L);
        lostRecent.setRole("Staff Eng");
        lostRecent.setStatus(ProjectStatus.LOST);
        lostRecent.setClient(lostClient);
        lostRecent.setUpdatedAt(LocalDateTime.of(2026, 7, 20, 12, 0));

        Project withdrawnOld = new Project();
        withdrawnOld.setId(13L);
        withdrawnOld.setRole("Old Role");
        withdrawnOld.setStatus(ProjectStatus.WITHDRAWN);
        withdrawnOld.setClient(staleLostClient);
        withdrawnOld.setUpdatedAt(LocalDateTime.of(2026, 1, 1, 12, 0));

        when(reviews.findByAuthorId(7L)).thenReturn(List.of());
        when(projects.findByFreelanceId(10L)).thenReturn(List.of(wonPaid, wonThreeMonths, lostRecent, withdrawnOld));
        when(invoices.findPaidClientAndProjectIds(10L)).thenReturn(List.<Object[]>of(new Object[] {1L, 10L}));
        when(projects.findInterviewedClientAndMiddlemanIds(10L)).thenReturn(List.<Object[]>of(new Object[] {4L, null}));

        var nudges = service.nudges(7L, 10L);
        assertThat(nudges).hasSize(4);
        assertThat(nudges.get(0).reasonCode()).isEqualTo("PAID_INVOICE");
        assertThat(nudges.get(0).kind()).isEqualTo(NetworkReviewKind.CLIENT);
        assertThat(nudges.get(1).kind()).isEqualTo(NetworkReviewKind.ESN);
        assertThat(nudges.get(2).reasonCode()).isEqualTo("THREE_MONTHS_ON_MISSION");
        assertThat(nudges.get(3).track()).isEqualTo(NetworkReviewTrack.INTERVIEW);
        assertThat(nudges.get(3).reasonCode()).isEqualTo("POST_INTERVIEW_CLOSED");
    }

    private static CampaignRecipient recipient(Long id, Long freelanceId, Long contactId, Long campaignId, int step, Instant nextSend) {
        CampaignRecipient r = new CampaignRecipient();
        r.setId(id);
        r.setFreelanceId(freelanceId);
        r.setContactId(contactId);
        r.setCampaignId(campaignId);
        r.setCurrentStep(step);
        r.setStatus(CampaignRecipientStatus.ACTIVE);
        r.setNextSendAt(nextSend);
        return r;
    }

    private static Contact contact(Long id, String first, String last, String email, boolean dnc) {
        Contact c = new Contact();
        c.setId(id);
        c.setFirstName(first);
        c.setLastName(last);
        c.setEmail(email);
        c.setDoNotContact(dnc);
        Client client = new Client();
        client.setCompanyName("Acme");
        c.setClient(client);
        return c;
    }

    private static CampaignSequenceStep step(int order, int delay, String subject, String body, boolean booking) {
        CampaignSequenceStep s = new CampaignSequenceStep();
        s.setStepOrder(order);
        s.setDelayBusinessDays(delay);
        s.setSubjectTemplate(subject);
        s.setBodyTemplate(body);
        s.setIncludeBookingLink(booking);
        return s;
    }

    private static Client client(Long id, String name, boolean isFinal) {
        Client c = new Client();
        c.setId(id);
        c.setCompanyName(name);
        c.setIsFinal(isFinal);
        return c;
    }
}
