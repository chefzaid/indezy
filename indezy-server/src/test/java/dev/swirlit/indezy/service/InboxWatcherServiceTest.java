package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.AiService;
import dev.swirlit.indezy.ai.InboxReadingAiService;
import dev.swirlit.indezy.dto.InterviewStepDto;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ReplyForwardComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.AutopilotDraft;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InboxEmail;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.InboxEmailAction;
import dev.swirlit.indezy.model.enums.InboxEmailKind;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.RefusedBy;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InboxWatcherServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void readsTheSenderFromTheEnvelopeOrFromTheMessageTheMemberForwardedByHand() {
        assertThat(InboxWatcherService.sender("Léa Martin <Lea@Acme.example>", "", "alice@example.com")).isEqualTo("lea@acme.example");
        String forwarded = """
            À voir.

            ---------- Forwarded message ---------
            De : Léa Martin <lea@acme.example>
            Date: lun. 23 nov. 2026
            Subject: Mission Java""";
        assertThat(InboxWatcherService.sender("Alice <alice@example.com>", forwarded, "alice@example.com")).isEqualTo("lea@acme.example");
        assertThat(InboxWatcherService.sender("alice@example.com", "> From: Alice <alice@example.com>\n> From: paul@esn.example",
            "alice@example.com")).isEqualTo("paul@esn.example");
        assertThat(InboxWatcherService.sender("alice@example.com", "Rien", "alice@example.com")).isNull();
        assertThat(InboxWatcherService.sender(null, null, null)).isNull();
    }

    @Test
    void knowsThePublicMailboxProvidersWhoseDomainSaysNothingOfACompany() {
        assertThat(InboxWatcherService.webmail("gmail.com")).isTrue();
        assertThat(InboxWatcherService.webmail("Outlook.fr")).isTrue();
        assertThat(InboxWatcherService.webmail("yahoo.co.uk")).isTrue();
        assertThat(InboxWatcherService.webmail("acme.example")).isFalse();
        assertThat(InboxWatcherService.webmail("liveperson.com")).isFalse();
    }

    @Test
    void readsACompanysDomainWhateverWayItIsWritten() {
        assertThat(InboxWatcherService.bare("https://www.Acme.example/jobs")).isEqualTo("acme.example");
        assertThat(InboxWatcherService.bare(" acme.example ")).isEqualTo("acme.example");
    }

    @Test
    void namesANewContactFromTheirAddressWhenItSpellsAName() {
        assertThat(InboxWatcherService.name("jean.dupont")).containsExactly("Jean", "Dupont");
        assertThat(InboxWatcherService.name("jean-pierre_de.la-tour")).containsExactly("Jean-Pierre", "De La-Tour");
        assertThat(InboxWatcherService.name("élodie.marchand")).containsExactly("Élodie", "Marchand");
        assertThat(InboxWatcherService.name("recrutement")).containsExactly("recrutement", null);
        assertThat(InboxWatcherService.name("jdupont42.rh")).containsExactly("jdupont42.rh", null);
        assertThat(InboxWatcherService.name("jean..dupont")).containsExactly("jean..dupont", null);
    }

    @Test
    void namesANewContactAsTheHeaderDoesWhenItNamesTheirAddress() {
        assertThat(InboxWatcherService.displayName("Léa Morel <lea.morel@kappa.example>", "lea.morel@kappa.example"))
            .hasValueSatisfying(name -> assertThat(name).containsExactly("Léa", "Morel"));
        assertThat(InboxWatcherService.displayName("\"Jean-Pierre de la Tour\" <JP@Kappa.example>", "jp@kappa.example"))
            .hasValueSatisfying(name -> assertThat(name).containsExactly("Jean-Pierre", "de la Tour"));
        // A role, a single word, someone else's address or none: the address's own name is taken instead.
        assertThat(InboxWatcherService.displayName("Recrutement <jobs@kappa.example>", "jobs@kappa.example")).isEmpty();
        assertThat(InboxWatcherService.displayName("Service RH 2 <rh@kappa.example>", "rh@kappa.example")).isEmpty();
        assertThat(InboxWatcherService.displayName("Alice Martin <alice@me.example>", "lea.morel@kappa.example")).isEmpty();
        assertThat(InboxWatcherService.displayName("lea.morel@kappa.example", "lea.morel@kappa.example")).isEmpty();
        assertThat(InboxWatcherService.displayName(null, "lea.morel@kappa.example")).isEmpty();
    }

    @Test
    void namesTheCompanyOfADomainPastACountrysSecondLevel() {
        assertThat(InboxWatcherService.companyName("acme.fr")).isEqualTo("Acme");
        assertThat(InboxWatcherService.companyName("mail.acme.fr")).isEqualTo("Acme");
        assertThat(InboxWatcherService.companyName("acme.co.uk")).isEqualTo("Acme");
        assertThat(InboxWatcherService.companyName("rh.acme.com.au")).isEqualTo("Acme");
        assertThat(InboxWatcherService.companyName("lyon.gouv.fr")).isEqualTo("Lyon");
        // A company whose own name is a second level, under a generic ending, keeps it.
        assertThat(InboxWatcherService.companyName("co.com")).isEqualTo("Co");
        assertThat(InboxWatcherService.companyName("localhost")).isEqualTo("Localhost");
    }

    private record Harness(
        InboxWatcherService service, UserRepository users, FreelanceRepository freelances, ContactRepository contacts,
        ClientRepository clients, ContactInteractionRepository interactions, ProjectRepository projects,
        ProjectService projectService, InterviewStepService steps, AutopilotDraftRepository drafts,
        InboxEmailRepository emails, InboxReadingAiService reading, AiService ai, BookingPageRepository bookingPages,
        MailProperties properties, ResendMailer mailer, ReplyForwardComposer composer,
        InterviewStepRepository stepRepo, BookingRepository bookingRepo) {
    }

    private Harness harness(boolean repliesEnabled) {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ClientRepository clients = mock(ClientRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        ProjectService projectService = mock(ProjectService.class);
        InterviewStepService steps = mock(InterviewStepService.class);
        AutopilotDraftRepository drafts = mock(AutopilotDraftRepository.class);
        InboxEmailRepository emails = mock(InboxEmailRepository.class);
        InboxReadingAiService reading = mock(InboxReadingAiService.class);
        AiService ai = mock(AiService.class);
        BookingPageRepository bookingPages = mock(BookingPageRepository.class);
        MailProperties properties = mock(MailProperties.class);
        when(properties.replies()).thenReturn(repliesEnabled);
        when(properties.replyDomain()).thenReturn("reply.indezy.fr");
        when(properties.appUrl()).thenReturn("https://app.indezy.fr");
        ResendMailer mailer = mock(ResendMailer.class);
        ReplyForwardComposer composer = mock(ReplyForwardComposer.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        InterviewStepRepository stepRepo = mock(InterviewStepRepository.class);
        BookingRepository bookingRepo = mock(BookingRepository.class);

        InboxWatcherService svc = new InboxWatcherService(users, freelances, contacts, clients, interactions, projects,
            projectService, steps, drafts, emails, reading, ai, bookingPages, properties, mailer, composer, FIXED_CLOCK, txManager);
        svc.setCalendarRepositories(stepRepo, bookingRepo);
        return new Harness(svc, users, freelances, contacts, clients, interactions, projects, projectService, steps, drafts,
            emails, reading, ai, bookingPages, properties, mailer, composer, stepRepo, bookingRepo);
    }

    @Test
    void watcherRenewDisableAndSeenManagePrivateAddress() {
        Harness h = harness(true);
        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        when(h.users.findById(1L)).thenReturn(Optional.of(user));
        when(h.emails.findTop20ByFreelanceIdOrderByCreatedAtDescIdDesc(10L)).thenReturn(List.of());
        when(h.emails.existsByEmailId("ev-1")).thenReturn(true);

        assertThat(h.service.seen("ev-1")).isTrue();
        assertThat(h.service.watcher(1L, 10L).address()).isNull();

        InboxWatcherService.Watcher renewed = h.service.renew(1L, 10L);
        assertThat(renewed.available()).isTrue();
        assertThat(renewed.address()).startsWith("inbox+").endsWith("@reply.indezy.fr");

        InboxWatcherService.Watcher disabled = h.service.disable(1L, 10L);
        assertThat(disabled.address()).isNull();

        Harness off = harness(false);
        when(off.users.findById(1L)).thenReturn(Optional.of(user));
        when(off.emails.findTop20ByFreelanceIdOrderByCreatedAtDescIdDesc(10L)).thenReturn(List.of());
        assertThat(off.service.renew(1L, 10L).available()).isFalse();
    }

    @Test
    void receiveForwardsGmailConfirmationAndHandlesMailerFailure() throws Exception {
        Harness h = harness(true);
        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        user.setLanguagePreference("en");
        Freelance workspace = new Freelance();
        workspace.setId(10L);
        when(h.freelances.findByEmail("alice@example.com")).thenReturn(Optional.of(workspace));
        Email composed = mock(Email.class);
        when(h.composer.compose(any())).thenReturn(composed);

        ResendMailer.Received received = new ResendMailer.Received("forwarding-noreply@google.com", "Gmail Forwarding", "Code 123");
        h.service.receive(user, "e-1", "forwarding-noreply@google.com", received);

        ArgumentCaptor<InboxEmail> saved = ArgumentCaptor.forClass(InboxEmail.class);
        verify(h.emails).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getKind()).isEqualTo(InboxEmailKind.FORWARDING_CONFIRMATION);
        assertThat(saved.getValue().getAction()).isEqualTo(InboxEmailAction.FORWARDED);

        doThrow(new MailException("smtp down")).when(h.mailer).send(composed);
        h.service.receive(user, "e-2", "forwarding-noreply@google.com", received);
        verify(h.emails, org.mockito.Mockito.times(2)).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getAction()).isEqualTo(InboxEmailAction.NONE);
    }

    @Test
    void receiveInterviewInviteCreatesContactCompanyProjectStepAndDraft() throws Exception {
        Harness h = harness(true);
        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        user.setTargetDailyRate(700);
        user.setLanguagePreference("fr");
        Freelance workspace = new Freelance();
        workspace.setId(10L);
        workspace.setFirstName("Alice");
        workspace.setLastName("Dev");
        when(h.freelances.findByEmail("alice@example.com")).thenReturn(Optional.of(workspace));
        when(h.ai.status(1L)).thenReturn(new dev.swirlit.indezy.ai.AiDtos.Status(true, null, false, null, java.util.Map.of(), 0.0, 10.0, java.util.Map.of(), null));

        BookingPage bp = new BookingPage();
        bp.setEnabled(true);
        bp.setSlug("alice");
        when(h.bookingPages.findByFreelanceId(10L)).thenReturn(Optional.of(bp));
        InterviewStep busyStep = new InterviewStep();
        busyStep.setDate(LocalDateTime.of(2026, 12, 11, 10, 0));
        busyStep.setStatus(StepStatus.PLANNED);
        when(h.stepRepo.findByFreelanceIdAndDateBetween(eq(10L), any(), any())).thenReturn(List.of(busyStep));
        Booking busyBooking = new Booking();
        busyBooking.setStartsAt(Instant.parse("2026-12-12T14:00:00Z"));
        busyBooking.setEndsAt(Instant.parse("2026-12-12T14:30:00Z"));
        when(h.bookingRepo.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(10L), any())).thenReturn(List.of(busyBooking));

        LocalDateTime slot1 = LocalDateTime.of(2026, 12, 14, 10, 0);
        LocalDateTime slot2 = LocalDateTime.of(2026, 12, 15, 14, 0);
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.INTERVIEW_INVITE, List.of(slot1, slot2), null, "Bonjour, ok pour mardi."));

        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of());
        when(h.clients.findByFreelanceId(10L)).thenReturn(List.of());
        when(h.clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(10L, "Kappa")).thenReturn(Optional.empty());
        when(h.clients.save(any(Client.class))).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(50L);
            return c;
        });
        when(h.contacts.save(any(Contact.class))).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(60L);
            return c;
        });
        when(h.interactions.findByContactIdOrderByOccurredOnDescIdDesc(60L)).thenReturn(List.of());
        when(h.projects.findByClientIdOrMiddlemanId(50L, 50L)).thenReturn(List.of());
        ProjectDto createdDto = new ProjectDto();
        createdDto.setId(70L);
        when(h.projectService.create(any(ProjectDto.class))).thenReturn(createdDto);
        Project createdEntity = new Project();
        createdEntity.setId(70L);
        createdEntity.setStatus(ProjectStatus.CONTACT);
        when(h.projects.findById(70L)).thenReturn(Optional.of(createdEntity));

        ResendMailer.Received received = new ResendMailer.Received("Léa Morel <lea.morel@kappa.fr>", "Fwd: Tr: Mission Java Senior",
            "On vous propose deux créneaux.");
        h.service.receive(user, "e-inv", "lea.morel@kappa.fr", received);

        ArgumentCaptor<InterviewStepDto> stepCaptor = ArgumentCaptor.forClass(InterviewStepDto.class);
        verify(h.steps).create(stepCaptor.capture());
        assertThat(stepCaptor.getValue().getStatus()).isEqualTo(StepStatus.TO_PLAN);
        assertThat(stepCaptor.getValue().getNotes()).contains("14/12/2026 10:00");
        verify(h.projectService).updateStatus(70L, ProjectStatus.INTERVIEW, null, null);
        verify(h.drafts).save(any(AutopilotDraft.class));
        ArgumentCaptor<InboxEmail> savedEmail = ArgumentCaptor.forClass(InboxEmail.class);
        verify(h.emails).saveAndFlush(savedEmail.capture());
        assertThat(savedEmail.getValue().getAction()).isEqualTo(InboxEmailAction.INTERVIEW_STEP);
        assertThat(savedEmail.getValue().getProjectId()).isEqualTo(70L);
    }

    @Test
    void receiveRejectionMarksProjectLostAndHandlesAiFailureAndAvailabilityAsk() throws Exception {
        Harness h = harness(true);
        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        Freelance workspace = new Freelance();
        workspace.setId(10L);
        when(h.freelances.findByEmail("alice@example.com")).thenReturn(Optional.of(workspace));
        when(h.ai.status(1L)).thenReturn(new dev.swirlit.indezy.ai.AiDtos.Status(true, null, false, null, java.util.Map.of(), 0.0, 10.0, java.util.Map.of(), null));
        when(h.bookingPages.findByFreelanceId(10L)).thenReturn(Optional.empty());

        Client client = new Client();
        client.setId(50L);
        client.setCompanyName("Acme");
        Contact known = new Contact();
        known.setId(60L);
        known.setEmail("recruiter@acme.fr");
        known.setClient(client);
        Project open = new Project();
        open.setId(70L);
        open.setFreelance(workspace);
        open.setStatus(ProjectStatus.INTERVIEW);

        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of(known));
        when(h.interactions.findByContactIdOrderByOccurredOnDescIdDesc(60L)).thenReturn(List.of());
        when(h.projects.findByClientIdOrMiddlemanId(50L, 50L)).thenReturn(List.of(open));
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.REJECTION, List.of(), LostReason.POSITION_FILLED, null));

        h.service.receive(user, "e-rej", "recruiter@acme.fr",
            new ResendMailer.Received("recruiter@acme.fr", "Suite entretien", "Le poste est pourvu."));
        verify(h.projectService).updateStatus(70L, ProjectStatus.LOST, RefusedBy.RECRUITER, LostReason.POSITION_FILLED);

        // Availability ask drafts reply
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.AVAILABILITY_ASK, List.of(), null, "Disponible dès janvier."));
        h.service.receive(user, "e-avail", "recruiter@acme.fr",
            new ResendMailer.Received("recruiter@acme.fr", "Re: Dispo", "Êtes-vous dispo ?"));
        verify(h.drafts).save(any(AutopilotDraft.class));

        // Runtime failure during AI read records email safely with action NONE
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenThrow(new RuntimeException("rate limited"));
        h.service.receive(user, "e-err", "recruiter@acme.fr",
            new ResendMailer.Received("recruiter@acme.fr", "Sujet", "Body"));
        ArgumentCaptor<InboxEmail> lastSaved = ArgumentCaptor.forClass(InboxEmail.class);
        verify(h.emails, org.mockito.Mockito.times(3)).saveAndFlush(lastSaved.capture());
        assertThat(lastSaved.getValue().getAction()).isEqualTo(InboxEmailAction.NONE);
        assertThat(lastSaved.getValue().getContactId()).isNull();

        // Missing workspace returns early without saving
        when(h.freelances.findByEmail("alice@example.com")).thenReturn(Optional.empty());
        h.service.receive(user, "e-none", "recruiter@acme.fr", new ResendMailer.Received("a@b.fr", "x", "y"));
        verify(h.emails, org.mockito.Mockito.times(3)).saveAndFlush(any());
        verify(h.steps, never()).create(any());
    }

    @Test
    void skipsBlankDraftMatchesDomainAndSiblingContactSchedulesSingleSlotAndIgnoresWebmailOrOther() throws Exception {
        Harness h = harness(true);
        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        user.setLanguagePreference("en");
        Freelance workspace = new Freelance();
        workspace.setId(10L);
        when(h.freelances.findByEmail("alice@example.com")).thenReturn(Optional.of(workspace));
        when(h.ai.status(1L)).thenReturn(new dev.swirlit.indezy.ai.AiDtos.Status(true, null, false, null, java.util.Map.of(), 0.0, 10.0, java.util.Map.of(), null));
        when(h.bookingPages.findByFreelanceId(10L)).thenReturn(Optional.empty());

        // 1. Blank AI answer on AVAILABILITY_ASK must not save an empty draft; company matched by domain
        Client domainClient = new Client();
        domainClient.setId(80L);
        domainClient.setCompanyName("Beta Corp");
        domainClient.setDomain("https://www.beta.io");
        when(h.clients.findByFreelanceId(10L)).thenReturn(List.of(domainClient));
        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of());
        when(h.contacts.save(any(Contact.class))).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(81L);
            return c;
        });
        when(h.interactions.findByContactIdOrderByOccurredOnDescIdDesc(81L)).thenReturn(List.of());
        when(h.projects.findByClientIdOrMiddlemanId(80L, 80L)).thenReturn(List.of());
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.AVAILABILITY_ASK, List.of(), null, "   "));

        h.service.receive(user, "e-blank-draft", "paul.martin@beta.io",
            new ResendMailer.Received("paul.martin@beta.io", "", "Are you free?"));
        verify(h.drafts, never()).save(any());

        // 2. Single slot interview invite (EN) + company matched via sibling contact + blank subject fallback
        Contact sibling = new Contact();
        sibling.setId(82L);
        sibling.setEmail("other@gamma.fr");
        Client gamma = new Client();
        gamma.setId(83L);
        gamma.setCompanyName("Gamma ESN");
        sibling.setClient(gamma);
        when(h.clients.findByFreelanceId(10L)).thenReturn(List.of());
        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of(sibling));
        when(h.contacts.save(any(Contact.class))).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(84L);
            return c;
        });
        when(h.interactions.findByContactIdOrderByOccurredOnDescIdDesc(84L)).thenReturn(List.of());
        when(h.projects.findByClientIdOrMiddlemanId(83L, 83L)).thenReturn(List.of());
        ProjectDto createdDto = new ProjectDto();
        createdDto.setId(85L);
        when(h.projectService.create(any(ProjectDto.class))).thenReturn(createdDto);
        Project createdEntity = new Project();
        createdEntity.setId(85L);
        createdEntity.setStatus(ProjectStatus.INTERVIEW);
        when(h.projects.findById(85L)).thenReturn(Optional.of(createdEntity));

        LocalDateTime onlySlot = LocalDateTime.of(2026, 12, 18, 15, 0);
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.INTERVIEW_INVITE, List.of(onlySlot), null, "Sounds good!"));

        h.service.receive(user, "e-single-slot", "jane.doe@gamma.fr",
            new ResendMailer.Received("jane.doe@gamma.fr", "   ", "Let us meet Friday 3pm."));
        ArgumentCaptor<InterviewStepDto> stepCap = ArgumentCaptor.forClass(InterviewStepDto.class);
        verify(h.steps).create(stepCap.capture());
        assertThat(stepCap.getValue().getTitle()).isEqualTo("Interview");
        assertThat(stepCap.getValue().getStatus()).isEqualTo(StepStatus.PLANNED);
        assertThat(stepCap.getValue().getDate()).isEqualTo(onlySlot);
        verify(h.drafts).save(any(AutopilotDraft.class));

        // 3. Webmail unknown sender and OTHER kind create no contact
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.AVAILABILITY_ASK, List.of(), null, "Hi"));
        h.service.receive(user, "e-webmail", "stranger@gmail.com",
            new ResendMailer.Received("stranger@gmail.com", "Hi", "Free?"));
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.OTHER, List.of(), null, null));
        h.service.receive(user, "e-other", "news@site.fr",
            new ResendMailer.Received("news@site.fr", "Newsletter", "News"));
    }

    @Test
    void stripsForwardPrefixesInDraftSubjectMatchesInteractionProjectAndHandlesCancelledBusyOrNoAi() throws Exception {
        Harness h = harness(true);
        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        user.setLanguagePreference("fr");
        Freelance workspace = new Freelance();
        workspace.setId(10L);
        when(h.freelances.findByEmail("alice@example.com")).thenReturn(Optional.of(workspace));

        // 1. AI disabled records email as OTHER / NONE without calling reading.read()
        when(h.ai.status(1L)).thenReturn(new dev.swirlit.indezy.ai.AiDtos.Status(
            false, null, false, null, java.util.Map.of(), 0.0, 10.0, java.util.Map.of(), null));
        h.service.receive(user, "e-no-ai", "rec@acme.fr", new ResendMailer.Received("   ", "Test", "Hi"));
        verify(h.reading, never()).read(any(), any(), any(), any(), any());

        // 2. Forwarded subject ("Fwd: Tr: Mission Java") produces clean "Re: Mission Java" draft subject,
        //    and matches open project from contact's latest interaction while filtering cancelled steps/bookings
        when(h.ai.status(1L)).thenReturn(new dev.swirlit.indezy.ai.AiDtos.Status(
            true, null, false, null, java.util.Map.of(), 0.0, 10.0, java.util.Map.of(), null));
        when(h.bookingPages.findByFreelanceId(10L)).thenReturn(Optional.empty());
        InterviewStep canceledStep = new InterviewStep();
        canceledStep.setDate(LocalDateTime.of(2026, 12, 11, 10, 0));
        canceledStep.setStatus(StepStatus.CANCELED);
        InterviewStep failedStep = new InterviewStep();
        failedStep.setDate(LocalDateTime.of(2026, 12, 11, 11, 0));
        failedStep.setStatus(StepStatus.FAILED);
        when(h.stepRepo.findByFreelanceIdAndDateBetween(eq(10L), any(), any())).thenReturn(List.of(canceledStep, failedStep));
        Booking cancelledBooking = new Booking();
        cancelledBooking.setStartsAt(Instant.parse("2026-12-12T10:00:00Z"));
        cancelledBooking.setEndsAt(Instant.parse("2026-12-12T10:30:00Z"));
        cancelledBooking.setCancelledAt(Instant.parse("2026-12-10T09:00:00Z"));
        Booking farBooking = new Booking();
        farBooking.setStartsAt(Instant.parse("2027-02-01T10:00:00Z"));
        farBooking.setEndsAt(Instant.parse("2027-02-01T10:30:00Z"));
        when(h.bookingRepo.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(10L), any()))
            .thenReturn(List.of(cancelledBooking, farBooking));

        Contact known = new Contact();
        known.setId(60L);
        known.setEmail("lea@acme.fr");
        Project openProj = new Project();
        openProj.setId(70L);
        openProj.setStatus(ProjectStatus.OFFER);
        dev.swirlit.indezy.model.ContactInteraction prev = new dev.swirlit.indezy.model.ContactInteraction();
        prev.setProject(openProj);
        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of(known));
        when(h.interactions.findByContactIdOrderByOccurredOnDescIdDesc(60L)).thenReturn(List.of(prev));
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.AVAILABILITY_ASK, List.of(), null, "Je suis disponible."));

        h.service.receive(user, "e-fwd", "lea@acme.fr",
            new ResendMailer.Received("lea@acme.fr", "Fwd: Tr: Re: Mission Java", "Dispo ?"));
        ArgumentCaptor<AutopilotDraft> draftCap = ArgumentCaptor.forClass(AutopilotDraft.class);
        verify(h.drafts).save(draftCap.capture());
        assertThat(draftCap.getValue().getSubject()).isEqualTo("Re: Mission Java");
        assertThat(draftCap.getValue().getProjectId()).isEqualTo(70L);

        // 3. Rejection from unknown sender creates no contact and leaves action NONE
        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of());
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.REJECTION, List.of(), LostReason.NO_RESPONSE, null));
        h.service.receive(user, "e-unknown-rej", "nobody@acme.fr",
            new ResendMailer.Received("nobody@acme.fr", "Non retenu", "Désolé"));
        verify(h.contacts, never()).save(any());
        verify(h.projectService, never()).updateStatus(any(), any(), any(), any());
    }

    @Test
    void stripsOutlookFwPrefixAndHandlesZeroSlotInterviewAndNullCreatedProject() throws Exception {
        Harness h = harness(true);
        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        user.setLanguagePreference("fr");
        Freelance workspace = new Freelance();
        workspace.setId(10L);
        when(h.freelances.findByEmail("alice@example.com")).thenReturn(Optional.of(workspace));
        when(h.ai.status(1L)).thenReturn(new dev.swirlit.indezy.ai.AiDtos.Status(
            true, null, false, null, java.util.Map.of(), 0.0, 10.0, java.util.Map.of(), null));
        when(h.bookingPages.findByFreelanceId(10L)).thenReturn(Optional.empty());

        Client client = new Client();
        client.setId(50L);
        client.setCompanyName("Delta");
        Contact known = new Contact();
        known.setId(60L);
        known.setEmail("rh@delta.fr");
        known.setClient(client);
        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of(known));
        when(h.interactions.findByContactIdOrderByOccurredOnDescIdDesc(60L)).thenReturn(List.of());
        when(h.projects.findByClientIdOrMiddlemanId(50L, 50L)).thenReturn(List.of());
        when(h.projectService.create(any(ProjectDto.class))).thenReturn(null);
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.INTERVIEW_INVITE, List.of(), null, "Merci pour votre retour."));

        h.service.receive(user, "e-fw", "rh@delta.fr",
            new ResendMailer.Received("rh@delta.fr", "FW: Re: Entretien Architecte Java", "Quand êtes-vous disponible ?"));

        ArgumentCaptor<ProjectDto> projCap = ArgumentCaptor.forClass(ProjectDto.class);
        verify(h.projectService).create(projCap.capture());
        assertThat(projCap.getValue().getRole()).isEqualTo("Entretien Architecte Java");

        ArgumentCaptor<AutopilotDraft> draftCap = ArgumentCaptor.forClass(AutopilotDraft.class);
        verify(h.drafts).save(draftCap.capture());
        assertThat(draftCap.getValue().getSubject()).isEqualTo("Re: Entretien Architecte Java");
        verify(h.steps, never()).create(any());
    }

    @Test
    void coversWatcherLifecycleHelpersDomainParsingDisplayNameAndWebmailBranches() throws Exception {
        Harness h = harness(true);
        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        user.setInboxToken("abc123");
        when(h.users.findById(1L)).thenReturn(Optional.of(user));
        when(h.emails.findTop20ByFreelanceIdOrderByCreatedAtDescIdDesc(10L)).thenReturn(List.of());
        when(h.emails.existsByEmailId("seen-1")).thenReturn(true);

        assertThat(h.service.seen("seen-1")).isTrue();
        var active = h.service.watcher(1L, 10L);
        assertThat(active.available()).isTrue();
        assertThat(active.address()).startsWith("inbox+abc123@");

        var renewed = h.service.renew(1L, 10L);
        assertThat(renewed.address()).isNotEqualTo(active.address());

        var disabled = h.service.disable(1L, 10L);
        assertThat(disabled.address()).isNull();

        // When replies are disabled, renew returns unavailable watcher without mutating token
        Harness off = harness(false);
        when(off.users.findById(1L)).thenReturn(Optional.of(user));
        when(off.emails.findTop20ByFreelanceIdOrderByCreatedAtDescIdDesc(10L)).thenReturn(List.of());
        assertThat(off.service.renew(1L, 10L).available()).isFalse();

        // Static domain, webmail, displayName, and local-part helpers
        assertThat(InboxWatcherService.companyName("mail.acme.co.uk")).isEqualTo("Acme");
        assertThat(InboxWatcherService.companyName("localhost")).isEqualTo("Localhost");
        assertThat(InboxWatcherService.bare("https://www.Acme.Example/path")).isEqualTo("acme.example");
        assertThat(InboxWatcherService.bare("acme.fr")).isEqualTo("acme.fr");
        assertThat(InboxWatcherService.webmail("outlook.fr")).isTrue();
        assertThat(InboxWatcherService.webmail("gmail.com")).isTrue();
        assertThat(InboxWatcherService.webmail("acme.fr")).isFalse();
        assertThat(InboxWatcherService.displayName(null, "a@b.fr")).isEmpty();
        assertThat(InboxWatcherService.displayName("\"Léa Morel\" <lea@b.fr>", "other@b.fr")).isEmpty();
        assertThat(InboxWatcherService.displayName("Single <lea@b.fr>", "lea@b.fr")).isEmpty();
        assertThat(InboxWatcherService.displayName("Jean 42 <j@b.fr>", "j@b.fr")).isEmpty();
        assertThat(InboxWatcherService.displayName("\"Jean-Pierre De La\" <jp@b.fr>", "jp@b.fr"))
            .isPresent().get().isEqualTo(new String[] {"Jean-Pierre", "De La"});
        assertThat(InboxWatcherService.name("jean-pierre_dupont")).containsExactly("Jean-Pierre", "Dupont");
        assertThat(InboxWatcherService.name("recrutement")).containsExactly("recrutement", null);
        assertThat(InboxWatcherService.name("jdupont42")).containsExactly("jdupont42", null);
        assertThat(InboxWatcherService.sender("alice@example.com", "No forwarded header", "alice@example.com")).isNull();
    }

    @Test
    void coversNullCalendarReposLongFieldsBlankFrenchSubjectAndProjectFiltering() throws Exception {
        Harness h = harness(true);
        h.service.setCalendarRepositories(null, null);
        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        user.setLanguagePreference("fr");
        user.setTargetDailyRate(0);
        Freelance workspace = new Freelance();
        workspace.setId(10L);
        when(h.freelances.findByEmail("alice@example.com")).thenReturn(Optional.of(workspace));
        when(h.users.findById(1L)).thenReturn(Optional.of(user));
        InboxEmail history = new InboxEmail();
        history.setId(99L);
        history.setSender("a@b.fr");
        history.setSubject("Sub");
        history.setKind(InboxEmailKind.OTHER);
        history.setAction(InboxEmailAction.NONE);
        when(h.emails.findTop20ByFreelanceIdOrderByCreatedAtDescIdDesc(10L)).thenReturn(List.of(history));
        assertThat(h.service.watcher(1L, 10L).recent()).hasSize(1);

        // FR forwarding confirmation + null header fallback + long subject cut
        Email composed = mock(Email.class);
        when(h.composer.compose(any())).thenReturn(composed);
        h.service.receive(user, "e-fr-conf", "forwarding-noreply@google.com",
            new ResendMailer.Received(null, "S".repeat(300), "Code"));

        // Disabled booking page + company matched by name + single-word local part + blank subject ("Entretien — ..." & "Re:")
        BookingPage disabledBp = new BookingPage();
        disabledBp.setEnabled(false);
        when(h.bookingPages.findByFreelanceId(10L)).thenReturn(Optional.of(disabledBp));
        when(h.ai.status(1L)).thenReturn(new dev.swirlit.indezy.ai.AiDtos.Status(
            true, null, false, null, java.util.Map.of(), 0.0, 10.0, java.util.Map.of(), null));

        Client noDomain = new Client();
        noDomain.setId(90L);
        noDomain.setCompanyName("Omega");
        noDomain.setDomain(null);
        Contact nullEmail = new Contact();
        nullEmail.setId(91L);
        nullEmail.setEmail(null);
        nullEmail.setClient(null);
        when(h.clients.findByFreelanceId(10L)).thenReturn(List.of(noDomain));
        when(h.clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(10L, "Omega")).thenReturn(Optional.of(noDomain));
        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of(nullEmail));
        when(h.contacts.save(any(Contact.class))).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(92L);
            return c;
        });
        when(h.interactions.findByContactIdOrderByOccurredOnDescIdDesc(92L)).thenReturn(List.of());
        // Company has only an archived project and a project of another workspace -> must not match
        Freelance otherWs = new Freelance();
        otherWs.setId(999L);
        Project otherProj = new Project();
        otherProj.setId(93L);
        otherProj.setFreelance(otherWs);
        otherProj.setStatus(ProjectStatus.CONTACT);
        Project archivedProj = new Project();
        archivedProj.setId(94L);
        archivedProj.setFreelance(workspace);
        archivedProj.setStatus(ProjectStatus.CONTACT);
        archivedProj.setArchivedAt(LocalDateTime.now());
        when(h.projects.findByClientIdOrMiddlemanId(90L, 90L)).thenReturn(List.of(otherProj, archivedProj));

        ProjectDto emptyIdDto = new ProjectDto();
        when(h.projectService.create(any(ProjectDto.class))).thenReturn(emptyIdDto);
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.INTERVIEW_INVITE, List.of(), null, "Ok"));

        h.service.receive(user, "e-omega", "recrutement@omega.fr",
            new ResendMailer.Received("recrutement@omega.fr", null, "   "));

        // Sender is null (self-forwarded with no From:) -> act() returns early
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.AVAILABILITY_ASK, List.of(), null, "Hi"));
        h.service.receive(user, "e-self", "alice@example.com",
            new ResendMailer.Received("alice@example.com", "Re : Reclamation", "No original sender"));

        // Contact with null client + interaction with null/closed project
        Contact noClientContact = new Contact();
        noClientContact.setId(95L);
        noClientContact.setEmail("solo@alpha.fr");
        noClientContact.setClient(null);
        dev.swirlit.indezy.model.ContactInteraction closedIx = new dev.swirlit.indezy.model.ContactInteraction();
        closedIx.setProject(archivedProj);
        dev.swirlit.indezy.model.ContactInteraction nullIx = new dev.swirlit.indezy.model.ContactInteraction();
        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of(noClientContact));
        when(h.interactions.findByContactIdOrderByOccurredOnDescIdDesc(95L)).thenReturn(List.of(nullIx, closedIx));
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.AVAILABILITY_ASK, List.of(), null, "Disponible"));
        h.service.receive(user, "e-solo", "solo@alpha.fr",
            new ResendMailer.Received("solo@alpha.fr", "Re : Sujet", "Body"));
        verify(h.drafts, org.mockito.Mockito.atLeast(2)).save(any(AutopilotDraft.class));
    }

    @Test
    void coversRemainingActBranchesPrefixEdgeCasesDomainAndDisplayNameNullGuards() throws Exception {
        Harness h = harness(true);
        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        user.setLanguagePreference("fr");
        Freelance workspace = new Freelance();
        workspace.setId(10L);
        when(h.freelances.findByEmail("alice@example.com")).thenReturn(Optional.of(workspace));
        when(h.ai.status(1L)).thenReturn(new dev.swirlit.indezy.ai.AiDtos.Status(
            true, null, false, null, java.util.Map.of(), 0.0, 10.0, java.util.Map.of(), null));
        when(h.bookingPages.findByFreelanceId(10L)).thenReturn(Optional.empty());

        // Step with null date ignored in profile()
        InterviewStep undated = new InterviewStep();
        undated.setDate(null);
        undated.setStatus(StepStatus.TO_PLAN);
        when(h.stepRepo.findByFreelanceIdAndDateBetween(eq(10L), any(), any())).thenReturn(List.of(undated));

        // 1. INTERVIEW_INVITE from webmail (contact == null) + FORWARDING_CONFIRMATION hitting default switch branch
        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of());
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.INTERVIEW_INVITE, List.of(), null, "Ok"));
        h.service.receive(user, "e-webmail-inv", "someone@gmail.com",
            new ResendMailer.Received("someone@gmail.com", "Re", null));

        // 2. INTERVIEW_INVITE for known contact with null client + subject "Re something" (no colon) + default switch branch
        Contact solo = new Contact();
        solo.setId(70L);
        solo.setEmail("solo@beta.fr");
        solo.setClient(null);
        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of(solo));
        when(h.interactions.findByContactIdOrderByOccurredOnDescIdDesc(70L)).thenReturn(List.of());
        h.service.receive(user, "e-solo-inv", "solo@beta.fr",
            new ResendMailer.Received("solo@beta.fr", "Re meeting", null));

        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.FORWARDING_CONFIRMATION, List.of(), null, null));
        h.service.receive(user, "e-default-switch", "solo@beta.fr",
            new ResendMailer.Received("solo@beta.fr", "Confirmation", "Body"));

        // 3. company() with non-matching domain client, contact with client & null email, contact with client & other domain,
        //    and project with null freelance; plus INTERVIEW_INVITE creating project with null bodyText
        Client otherDomain = new Client();
        otherDomain.setId(80L);
        otherDomain.setCompanyName("OtherCo");
        otherDomain.setDomain("other.fr");
        Client zeta = new Client();
        zeta.setId(81L);
        zeta.setCompanyName("Zeta");
        Contact noEmailWithClient = new Contact();
        noEmailWithClient.setId(71L);
        noEmailWithClient.setClient(otherDomain);
        noEmailWithClient.setEmail(null);
        Contact otherDomainContact = new Contact();
        otherDomainContact.setId(72L);
        otherDomainContact.setClient(otherDomain);
        otherDomainContact.setEmail("x@other.fr");
        when(h.clients.findByFreelanceId(10L)).thenReturn(List.of(otherDomain));
        when(h.clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(10L, "Zeta")).thenReturn(Optional.of(zeta));
        when(h.contacts.findByFreelanceId(10L)).thenReturn(List.of(noEmailWithClient, otherDomainContact));
        when(h.contacts.save(any(Contact.class))).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(73L);
            return c;
        });
        when(h.interactions.findByContactIdOrderByOccurredOnDescIdDesc(73L)).thenReturn(List.of());
        Project orphanProj = new Project();
        orphanProj.setId(82L);
        orphanProj.setFreelance(null);
        orphanProj.setStatus(ProjectStatus.CONTACT);
        when(h.projects.findByClientIdOrMiddlemanId(81L, 81L)).thenReturn(List.of(orphanProj));
        when(h.projectService.create(any(ProjectDto.class))).thenReturn(null);
        when(h.reading.read(eq(1L), any(), any(), any(), any())).thenReturn(
            new InboxReadingAiService.Read(InboxEmailKind.INTERVIEW_INVITE, List.of(), null, "Bonjour"));

        h.service.receive(user, "e-zeta", "lea@zeta.fr",
            new ResendMailer.Received("lea@zeta.fr", "Re", null));
        verify(h.projectService).create(any(ProjectDto.class));

        // 4. Static helpers: companyName 3-label .com & empty label, displayName null sender, resolveSender with From: line lacking email
        assertThat(InboxWatcherService.companyName("mail.acme.com")).isEqualTo("Acme");
        assertThat(InboxWatcherService.companyName(".fr")).isEqualTo(".fr");
        assertThat(InboxWatcherService.displayName("Alice <a@b.fr>", null)).isEmpty();
        assertThat(InboxWatcherService.sender("alice@example.com", "From: nobody here\nBody", "alice@example.com")).isNull();
    }
}
