package dev.swirlit.indezy.service;

import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.CampaignSequenceStep;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CampaignSequenceStepRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProspectionSequenceJobTest {

    private static final Instant NOW = Instant.parse("2026-10-14T08:00:00Z");

    @Mock private CampaignRecipientRepository recipients;
    @Mock private CampaignSequenceStepRepository steps;
    @Mock private ContactRepository contacts;
    @Mock private ContactInteractionRepository interactions;
    @Mock private FreelanceRepository freelances;
    @Mock private UserRepository users;
    @Mock private BookingPageRepository bookingPages;
    @Mock private ContactEmailService contactEmails;
    @Mock private Transactions transactions;

    private ProspectionSequenceJob job;

    @BeforeEach
    void setUp() {
        MailProperties props = new MailProperties("", "noreply@indezy.test", "https://indezy.test", "https://api.resend.com");
        job = new ProspectionSequenceJob(recipients, steps, contacts, interactions, freelances,
            users, bookingPages, contactEmails, props, transactions, Clock.fixed(NOW, ZoneOffset.UTC));
        lenient().when(transactions.read(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        lenient().when(transactions.write(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
    }

    private static CampaignRecipient recipient(Long id, int step, Instant nextSendAt) {
        CampaignRecipient r = new CampaignRecipient();
        r.setId(id);
        r.setCampaignId(10L);
        r.setFreelanceId(7L);
        r.setContactId(100L);
        r.setCurrentStep(step);
        r.setNextSendAt(nextSendAt);
        r.setStatus(CampaignRecipientStatus.ACTIVE);
        r.setCreatedAt(LocalDateTime.of(2026, 10, 10, 9, 0));
        return r;
    }

    private static Contact activeContact() {
        Contact c = new Contact();
        c.setId(100L);
        c.setFirstName("Nadia");
        c.setLastName("Martin");
        c.setEmail("nadia@acme.fr");
        Client client = new Client();
        client.setCompanyName("Acme");
        c.setClient(client);
        return c;
    }

    private static User activeUser() {
        User u = new User();
        u.setId(42L);
        u.setEmail("alice@indezy.test");
        u.setLanguagePreference("fr");
        return u;
    }

    private static Freelance freelance() {
        Freelance f = new Freelance();
        f.setId(7L);
        f.setEmail("alice@indezy.test");
        return f;
    }

    private static CampaignSequenceStep step(int order, int delay, String subject, String body, boolean booking) {
        CampaignSequenceStep s = new CampaignSequenceStep();
        s.setCampaignId(10L);
        s.setStepOrder(order);
        s.setDelayBusinessDays(delay);
        s.setSubjectTemplate(subject);
        s.setBodyTemplate(body);
        s.setIncludeBookingLink(booking);
        return s;
    }

    @Test
    void dispatchesStepWithBookingLinkAndAdvancesToNextStep() {
        CampaignRecipient r = recipient(1L, 1, NOW.minusSeconds(60));
        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(r));
        when(recipients.findById(1L)).thenReturn(Optional.of(r));
        when(contacts.findWithClientById(100L)).thenReturn(Optional.of(activeContact()));
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance()));
        when(users.findByEmail("alice@indezy.test")).thenReturn(Optional.of(activeUser()));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(100L)).thenReturn(List.of());
        when(steps.findByCampaignIdOrderByStepOrderAsc(10L)).thenReturn(List.of(
            step(1, 0, "Bonjour {{firstName}}", "Dispo pour {{company}}", true),
            step(2, 3, "Relance {{firstName}}", "Suivi", false)));
        BookingPage page = new BookingPage();
        page.setEnabled(true);
        page.setSlug("alice-call");
        when(bookingPages.findByFreelanceId(7L)).thenReturn(Optional.of(page));

        int sent = job.dispatchDue();

        assertThat(sent).isEqualTo(1);
        ArgumentCaptor<ContactEmailService.Message> msgCap = ArgumentCaptor.forClass(ContactEmailService.Message.class);
        verify(contactEmails).send(eq(42L), eq(7L), eq(100L), msgCap.capture());
        assertThat(msgCap.getValue().subject()).isEqualTo("Bonjour Nadia");
        assertThat(msgCap.getValue().body()).contains("Dispo pour Acme").contains("https://indezy.test/book/alice-call");
        assertThat(msgCap.getValue().campaignId()).isEqualTo(10L);
        assertThat(r.getCurrentStep()).isEqualTo(2);
        assertThat(r.getStatus()).isEqualTo(CampaignRecipientStatus.ACTIVE);
        assertThat(r.getNextSendAt()).isAfter(NOW);
    }

    @Test
    void marksCompletedAfterFinalStep() {
        CampaignRecipient r = recipient(2L, 2, NOW.minusSeconds(60));
        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(r));
        when(recipients.findById(2L)).thenReturn(Optional.of(r));
        when(contacts.findWithClientById(100L)).thenReturn(Optional.of(activeContact()));
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance()));
        when(users.findByEmail("alice@indezy.test")).thenReturn(Optional.of(activeUser()));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(100L)).thenReturn(List.of());
        when(steps.findByCampaignIdOrderByStepOrderAsc(10L)).thenReturn(List.of(
            step(1, 0, "Step 1", "Body 1", false),
            step(2, 3, "Step 2", "Body 2", false)));

        assertThat(job.dispatchDue()).isEqualTo(1);
        assertThat(r.getStatus()).isEqualTo(CampaignRecipientStatus.COMPLETED);
        assertThat(r.getNextSendAt()).isNull();
    }

    @Test
    void stopsOnUncontactableContactOrRecentReplyOrSkipsInactiveOwner() {
        CampaignRecipient uncontactable = recipient(3L, 1, NOW.minusSeconds(60));
        CampaignRecipient replied = recipient(4L, 1, NOW.minusSeconds(60));
        replied.setContactId(101L);
        CampaignRecipient inactiveOwner = recipient(5L, 1, NOW.minusSeconds(60));
        inactiveOwner.setContactId(102L);
        inactiveOwner.setFreelanceId(8L);

        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(uncontactable, replied, inactiveOwner));
        when(recipients.findById(3L)).thenReturn(Optional.of(uncontactable));
        when(recipients.findById(4L)).thenReturn(Optional.of(replied));
        when(recipients.findById(5L)).thenReturn(Optional.of(inactiveOwner));

        Contact noEmail = activeContact();
        noEmail.setEmail(" ");
        when(contacts.findWithClientById(100L)).thenReturn(Optional.of(noEmail));

        Contact cReplied = activeContact();
        cReplied.setId(101L);
        when(contacts.findWithClientById(101L)).thenReturn(Optional.of(cReplied));
        ContactInteraction manual = new ContactInteraction();
        manual.setCreatedAt(LocalDateTime.of(2026, 10, 12, 10, 0));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(101L)).thenReturn(List.of(manual));

        Contact cInactive = activeContact();
        cInactive.setId(102L);
        when(contacts.findWithClientById(102L)).thenReturn(Optional.of(cInactive));
        Freelance f8 = new Freelance();
        f8.setId(8L);
        f8.setEmail("disabled@indezy.test");
        User disabled = activeUser();
        disabled.setEmail("disabled@indezy.test");
        disabled.setDisabledAt(LocalDateTime.of(2026, 10, 1, 10, 0));
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance()));
        when(freelances.findById(8L)).thenReturn(Optional.of(f8));
        when(users.findByEmail("alice@indezy.test")).thenReturn(Optional.of(activeUser()));
        when(users.findByEmail("disabled@indezy.test")).thenReturn(Optional.of(disabled));

        assertThat(job.dispatchDue()).isZero();
        verify(contactEmails, never()).send(any(), any(), any(), any());
        assertThat(uncontactable.getStatus()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);
        assertThat(replied.getStatus()).isEqualTo(CampaignRecipientStatus.REPLIED);
        assertThat(inactiveOwner.getStatus()).isEqualTo(CampaignRecipientStatus.ACTIVE);
    }

    @Test
    void defersOnDailyCapAndStopsOnDncInvalidState() {
        CampaignRecipient capped = recipient(6L, 1, NOW.minusSeconds(60));
        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(capped));
        when(recipients.findById(6L)).thenReturn(Optional.of(capped));
        when(contacts.findWithClientById(100L)).thenReturn(Optional.of(activeContact()));
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance()));
        when(users.findByEmail("alice@indezy.test")).thenReturn(Optional.of(activeUser()));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(100L)).thenReturn(List.of());
        when(steps.findByCampaignIdOrderByStepOrderAsc(10L)).thenReturn(List.of(step(1, 0, "Hi", "Body", false)));
        doThrow(new InvalidStateException("Daily email limit reached"))
            .when(contactEmails).send(eq(42L), eq(7L), eq(100L), any());

        assertThat(job.dispatchDue()).isZero();
        assertThat(capped.getStatus()).isEqualTo(CampaignRecipientStatus.ACTIVE);
        assertThat(capped.getNextSendAt()).isAfter(NOW.plusSeconds(3600));
    }

    @Test
    void continuesLoopWhenAnotherReplicaClaimsRecipientConcurrently() {
        CampaignRecipient contended = recipient(7L, 1, NOW.minusSeconds(60));
        CampaignRecipient next = recipient(8L, 1, NOW.minusSeconds(60));
        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(contended, next));
        when(recipients.findById(7L)).thenThrow(new org.springframework.orm.ObjectOptimisticLockingFailureException(
            CampaignRecipient.class, 7L));
        when(recipients.findById(8L)).thenReturn(Optional.of(next));
        when(contacts.findWithClientById(100L)).thenReturn(Optional.of(activeContact()));
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance()));
        when(users.findByEmail("alice@indezy.test")).thenReturn(Optional.of(activeUser()));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(100L)).thenReturn(List.of());
        when(steps.findByCampaignIdOrderByStepOrderAsc(10L)).thenReturn(List.of(step(1, 0, "Hi", "Body", false)));

        assertThat(job.dispatchDue()).isEqualTo(1);
        assertThat(next.getStatus()).isEqualTo(CampaignRecipientStatus.COMPLETED);
    }

    @Test
    void coversDncStopUnexpectedRuntimeErrorMissingStepBookingEdgeCasesAndConcurrentAdvance() {
        // 1) InvalidStateException containing "not to be contacted" stops recipient with STOPPED_DNC
        CampaignRecipient dncAtSend = recipient(10L, 1, NOW.minusSeconds(60));
        // 2) Unexpected RuntimeException leaves recipient ACTIVE for retry after lease
        CampaignRecipient transientErr = recipient(11L, 1, NOW.minusSeconds(60));
        // 3) No matching step marks recipient COMPLETED immediately
        CampaignRecipient missingStep = recipient(12L, 99, NOW.minusSeconds(60));
        // 4) Recipient already paused / future nextSendAt skipped cleanly
        CampaignRecipient futureSlot = recipient(13L, 1, NOW.plusSeconds(600));
        // 5) Missing owner freelance skips cleanly
        CampaignRecipient noFreelance = recipient(14L, 1, NOW.minusSeconds(60));
        noFreelance.setFreelanceId(999L);

        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(dncAtSend, transientErr, missingStep, futureSlot, noFreelance));
        when(recipients.findById(10L)).thenReturn(Optional.of(dncAtSend));
        when(recipients.findById(11L)).thenReturn(Optional.of(transientErr));
        when(recipients.findById(12L)).thenReturn(Optional.of(missingStep));
        when(recipients.findById(13L)).thenReturn(Optional.of(futureSlot));
        when(recipients.findById(14L)).thenReturn(Optional.of(noFreelance));

        when(contacts.findWithClientById(100L)).thenReturn(Optional.of(activeContact()));
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance()));
        when(freelances.findById(999L)).thenReturn(Optional.empty());
        User englishOwner = activeUser();
        englishOwner.setLanguagePreference("en");
        when(users.findByEmail("alice@indezy.test")).thenReturn(Optional.of(englishOwner));
        // Own campaign email interaction does NOT trigger REPLIED
        ContactInteraction ownEmail = new ContactInteraction();
        ownEmail.setCampaignId(10L);
        ownEmail.setEmailSentAt(Instant.parse("2026-10-12T10:00:00Z"));
        ownEmail.setCreatedAt(LocalDateTime.of(2026, 10, 12, 10, 0));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(100L)).thenReturn(List.of(ownEmail));
        when(steps.findByCampaignIdOrderByStepOrderAsc(10L)).thenReturn(List.of(
            step(1, 0, "Hello {{fullName}}", "Book here: {{bookingLink}}", true)));
        // Disabled booking page -> activeBookingUrl returns null
        BookingPage disabledPage = new BookingPage();
        disabledPage.setEnabled(false);
        disabledPage.setSlug("alice-call");
        when(bookingPages.findByFreelanceId(7L)).thenReturn(Optional.of(disabledPage));

        doThrow(new InvalidStateException("Contact asked not to be contacted"))
            .doThrow(new IllegalStateException("SMTP timeout"))
            .when(contactEmails).send(eq(42L), eq(7L), eq(100L), any());

        assertThat(job.dispatchDue()).isZero();
        assertThat(dncAtSend.getStatus()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);
        assertThat(dncAtSend.getNextSendAt()).isNull();
        assertThat(transientErr.getStatus()).isEqualTo(CampaignRecipientStatus.ACTIVE);
        assertThat(missingStep.getStatus()).isEqualTo(CampaignRecipientStatus.COMPLETED);
        assertThat(futureSlot.getStatus()).isEqualTo(CampaignRecipientStatus.ACTIVE);
        assertThat(noFreelance.getStatus()).isEqualTo(CampaignRecipientStatus.ACTIVE);

        // 6) Booking link already embedded via {{bookingLink}} is not duplicated; advanceAfterSend skips when status changed concurrently
        CampaignRecipient embedded = recipient(15L, 1, NOW.minusSeconds(60));
        CampaignRecipient pausedAfterSend = recipient(15L, 1, NOW.minusSeconds(60));
        pausedAfterSend.setStatus(CampaignRecipientStatus.PAUSED);
        BookingPage activePage = new BookingPage();
        activePage.setEnabled(true);
        activePage.setSlug("alice-call");
        when(bookingPages.findByFreelanceId(7L)).thenReturn(Optional.of(activePage));
        when(recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(eq(CampaignRecipientStatus.ACTIVE), eq(NOW), any()))
            .thenReturn(List.of(embedded));
        when(recipients.findById(15L)).thenReturn(Optional.of(embedded), Optional.of(pausedAfterSend));
        org.mockito.Mockito.reset(contactEmails);

        assertThat(job.dispatchDue()).isEqualTo(1);
        ArgumentCaptor<ContactEmailService.Message> cap = ArgumentCaptor.forClass(ContactEmailService.Message.class);
        verify(contactEmails).send(eq(42L), eq(7L), eq(100L), cap.capture());
        assertThat(cap.getValue().body()).isEqualTo("Book here: https://indezy.test/book/alice-call");
        assertThat(cap.getValue().language()).isEqualTo(dev.swirlit.indezy.model.enums.DocumentLanguage.EN);
    }
}
