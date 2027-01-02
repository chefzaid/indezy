package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BookingDtos;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.mail.BookingEmailComposer;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.BookingWindow;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.UnavailabilityPeriod;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.push.PushService;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UnavailabilityPeriodRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T08:00:00Z"); // Monday

    @Mock
    private BookingPageRepository pages;
    @Mock
    private BookingRepository bookings;
    @Mock
    private InterviewStepRepository steps;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private UserRepository users;
    @Mock
    private ClientRepository clients;
    @Mock
    private ContactRepository contacts;
    @Mock
    private ContactInteractionRepository interactions;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ProjectService projectService;
    @Mock
    private ResendMailer mailer;
    @Mock
    private BookingEmailComposer emailComposer;
    @Mock
    private UnavailabilityPeriodRepository unavailability;
    @Mock
    private PushService pushService;

    private BookingService service;
    private Freelance freelance;
    private User user;

    @BeforeEach
    void setUp() {
        service = new BookingService(pages, bookings, steps, freelances, Clock.fixed(NOW, ZoneOffset.UTC));
        service.setUsers(users);
        service.setCrmDependencies(clients, contacts, projectService);
        service.setConversionDependencies(interactions, projectRepository);
        service.setMailDependencies(mailer, emailComposer);
        service.setUnavailability(unavailability);
        service.setPushService(pushService);

        freelance = new Freelance();
        freelance.setId(1L);
        freelance.setEmail("dev@indezy.test");
        freelance.setFirstName("Zaid");
        freelance.setLastName("Dev");

        user = new User();
        user.setId(5L);
        user.setEmail("dev@indezy.test");
        user.setLanguagePreference("en");

        lenient().when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        lenient().when(users.findByEmail("dev@indezy.test")).thenReturn(Optional.of(user));
        lenient().when(mailer.configured()).thenReturn(true);
        lenient().when(unavailability.findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(
            eq(1L), any(), any())).thenReturn(List.of());
    }

    @Test
    void pageSaveRenewValidationAndListExport() {
        when(pages.findByFreelanceId(1L)).thenReturn(Optional.empty());
        assertThat(service.page(1L).slug()).isNull();

        // Invalid window (end <= start) and overlapping windows rejected
        BookingDtos.Settings badRange = new BookingDtos.Settings(true, "Call", 30, 0, 0, 7,
            List.of(new BookingDtos.Window(DayOfWeek.TUESDAY, LocalTime.of(12, 0), LocalTime.of(10, 0))));
        assertThatThrownBy(() -> service.save(1L, badRange)).isInstanceOf(FieldRejectedException.class);

        BookingDtos.Settings overlap = new BookingDtos.Settings(true, "Call", 30, 0, 0, 7,
            List.of(
                new BookingDtos.Window(DayOfWeek.TUESDAY, LocalTime.of(9, 0), LocalTime.of(11, 0)),
                new BookingDtos.Window(DayOfWeek.TUESDAY, LocalTime.of(10, 30), LocalTime.of(12, 0))));
        assertThatThrownBy(() -> service.save(1L, overlap)).isInstanceOf(FieldRejectedException.class);

        // Valid save + renewLink
        when(pages.saveAndFlush(any())).thenAnswer(inv -> {
            BookingPage p = inv.getArgument(0);
            p.setId(10L);
            return p;
        });
        BookingDtos.Settings valid = new BookingDtos.Settings(true, "  Intro Call  ", 30, 15, 0, 7,
            List.of(new BookingDtos.Window(DayOfWeek.TUESDAY, LocalTime.of(9, 0), LocalTime.of(12, 0))),
            "https://meet.example", null);
        BookingDtos.Page saved = service.save(1L, valid);
        assertThat(saved.slug()).hasSize(16);
        assertThat(saved.settings().title()).isEqualTo("Intro Call");

        BookingPage stored = new BookingPage();
        stored.setId(10L);
        stored.setFreelanceId(1L);
        stored.setSlug("oldslug123456789");
        when(pages.findByFreelanceId(1L)).thenReturn(Optional.of(stored));
        assertThat(service.renewLink(1L).slug()).isNotEqualTo("oldslug123456789");

        Booking b = new Booking();
        b.setId(1L);
        b.setFreelanceId(1L);
        b.setStartsAt(NOW.plusSeconds(3600));
        b.setEndsAt(NOW.plusSeconds(5400));
        b.setName("Rec");
        b.setEmail("rec@esn.fr");
        when(bookings.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(1L), any())).thenReturn(List.of(b));
        when(bookings.findByFreelanceIdOrderByStartsAtAsc(1L)).thenReturn(List.of(b));
        assertThat(service.list(1L)).hasSize(1);
        assertThat(service.export(1L)).hasSize(1);
    }

    @Test
    void publicPageBookCancelIcsAndTokenCancellation() throws Exception {
        BookingPage page = new BookingPage();
        page.setFreelanceId(1L);
        page.setEnabled(true);
        page.setTitle("Discovery");
        page.setDurationMinutes(30);
        page.setBufferMinutes(0);
        page.setMinNoticeHours(0);
        page.setMaxDaysAhead(7);
        page.setLocation("https://meet.example");
        page.setWindows(List.of(new BookingWindow(DayOfWeek.TUESDAY, LocalTime.of(10, 0), LocalTime.of(12, 0))));

        UnavailabilityPeriod vac = new UnavailabilityPeriod();
        vac.setStartDate(LocalDate.of(2026, 6, 17));
        vac.setEndDate(LocalDate.of(2026, 6, 18));
        vac.setBlockBooking(true);
        when(unavailability.findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(
            eq(1L), any(), any())).thenReturn(List.of(vac));
        when(pages.findBySlug("slug1")).thenReturn(Optional.of(page));
        when(pages.lockBySlug("slug1")).thenReturn(Optional.of(page));
        when(pages.findByFreelanceId(1L)).thenReturn(Optional.of(page));
        when(bookings.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(1L), any())).thenReturn(List.of());
        when(steps.findByFreelanceIdAndDateBetween(eq(1L), any(), any())).thenReturn(List.of());

        BookingDtos.PublicPage pub = service.publicPage("slug1");
        assertThat(pub.days()).isNotEmpty();
        Instant firstFree = pub.days().getFirst().starts().getFirst();

        // Book a free slot (MailException tolerated)
        when(bookings.countByFreelanceIdAndCreatedAtAfter(eq(1L), any())).thenReturn(0L);
        when(bookings.save(any())).thenAnswer(inv -> {
            Booking b = inv.getArgument(0);
            b.setId(50L);
            return b;
        });
        Email mail = new Email("rec@esn.fr", "Subj", "<p>x</p>", "x", Map.of(), "k");
        when(emailComposer.composeRecruiterConfirmation(any(), any(), any(), any(), any(), any(), any())).thenReturn(mail);
        doThrow(new MailException("temp")).when(mailer).send(mail);

        BookingDtos.Confirmation conf = service.book("slug1",
            new BookingDtos.Request(firstFree, "Alice Martin", "rec@esn.fr", "ESN", "Hello", "0600000000"), "1.2.3.4");
        assertThat(conf.cancelToken()).isNotBlank();

        // Unavailable slot & daily limit rejected
        assertThatThrownBy(() -> service.book("slug1",
            new BookingDtos.Request(NOW.minusSeconds(3600), "A", "a@b.fr", null, null), "1.2.3.4"))
            .isInstanceOf(InvalidStateException.class);
        when(bookings.countByFreelanceIdAndCreatedAtAfter(eq(1L), any())).thenReturn((long) BookingService.PER_DAY);
        assertThatThrownBy(() -> service.book("slug1",
            new BookingDtos.Request(firstFree, "A", "a@b.fr", null, null), "1.2.3.4"))
            .isInstanceOf(TooManyRequestsException.class);

        // ICS download + owner cancel + recruiter token cancel + past call guard
        Booking stored = new Booking();
        stored.setId(50L);
        stored.setFreelanceId(1L);
        stored.setStartsAt(firstFree);
        stored.setEndsAt(firstFree.plusSeconds(1800));
        stored.setName("Alice");
        stored.setEmail("rec@esn.fr");
        stored.setProjectId(99L);
        stored.setCancelToken(Tokens.sha256Hex("raw-tok"));
        InterviewStep linkedStep = new InterviewStep();
        linkedStep.setStatus(StepStatus.PLANNED);
        linkedStep.setDate(LocalDateTime.ofInstant(firstFree, BookingSlots.PARIS));

        when(bookings.findByIdAndFreelanceId(50L, 1L)).thenReturn(Optional.of(stored));
        when(bookings.findByCancelToken(Tokens.sha256Hex("raw-tok"))).thenReturn(Optional.of(stored));
        when(steps.findByProjectId(99L)).thenReturn(List.of(linkedStep));
        when(emailComposer.composeCancellation(any(), any(), any(), anyBoolean(), any())).thenReturn(mail);

        assertThat(service.ics(1L, 50L)).contains("BEGIN:VCALENDAR");
        assertThat(service.icsByCancelToken("raw-tok")).contains("BEGIN:VCALENDAR");
        assertThat(service.cancelByToken("raw-tok").cancelToken()).isEqualTo("raw-tok");
        assertThat(linkedStep.getStatus()).isEqualTo(StepStatus.CANCELED);

        stored.setCancelledAt(null);
        assertThat(service.cancel(1L, 50L).cancelledAt()).isEqualTo(NOW);

        stored.setEndsAt(NOW.minusSeconds(60));
        assertThatThrownBy(() -> service.cancelByToken("raw-tok")).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.cancelByToken("   ")).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void convertToCrmCreatesClientContactProjectStepAndInteraction() {
        Booking b = new Booking();
        b.setId(60L);
        b.setFreelanceId(1L);
        b.setStartsAt(NOW.plusSeconds(7200));
        b.setEndsAt(NOW.plusSeconds(9000));
        b.setName("Claire Dupont");
        b.setEmail("claire@esn.fr");
        b.setCompany("ESN Alpha");
        b.setPhone("0611223344");
        b.setMessage("Mission Java 700 EUR");

        when(bookings.findByIdAndFreelanceId(60L, 1L)).thenReturn(Optional.of(b));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(1L, "ESN Alpha")).thenReturn(Optional.empty());
        when(clients.save(any())).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(10L);
            return c;
        });
        when(contacts.save(any())).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(20L);
            return c;
        });
        ProjectDto createdDto = new ProjectDto();
        createdDto.setId(30L);
        when(projectService.create(any())).thenReturn(createdDto);
        Project storedProj = new Project();
        storedProj.setId(30L);
        when(projectRepository.findById(30L)).thenReturn(Optional.of(storedProj));

        BookingDtos.ConvertResult res = service.convertToCrm(1L, 60L, new BookingDtos.ConvertRequest(true, null));
        assertThat(res.clientId()).isEqualTo(10L);
        assertThat(res.contactId()).isEqualTo(20L);
        assertThat(res.projectId()).isEqualTo(30L);
        verify(steps).save(any());
        verify(interactions).save(any());
    }

    @Test
    void convertToCrmReusesExistingContactBackfillsPhoneTruncatesLongNoteAndHonorsEnLanguage() {
        user.setLanguagePreference("en");
        Client existingClient = new Client();
        existingClient.setId(12L);
        Contact existingContact = new Contact();
        existingContact.setId(22L);
        existingContact.setEmail("claire@esn.fr");
        existingContact.setClient(existingClient);

        Booking b = new Booking();
        b.setId(61L);
        b.setFreelanceId(1L);
        b.setStartsAt(NOW.plusSeconds(7200));
        b.setEndsAt(NOW.plusSeconds(9000));
        b.setName("Madonna");
        b.setEmail("claire@esn.fr");
        b.setPhone("0699887766");
        b.setMessage("x".repeat(dev.swirlit.indezy.model.ContactInteraction.SUMMARY_MAX + 50));

        when(bookings.findByIdAndFreelanceId(61L, 1L)).thenReturn(Optional.of(b));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(existingContact));
        ProjectDto createdDto = new ProjectDto();
        createdDto.setId(31L);
        when(projectService.create(any())).thenReturn(createdDto);
        Project storedProj = new Project();
        storedProj.setId(31L);
        when(projectRepository.findById(31L)).thenReturn(Optional.of(storedProj));

        BookingDtos.ConvertResult res = service.convertToCrm(1L, 61L, new BookingDtos.ConvertRequest(true, "  Lead Java  "));
        assertThat(res.clientId()).isEqualTo(12L);
        assertThat(res.contactId()).isEqualTo(22L);
        assertThat(existingContact.getPhone()).isEqualTo("0699887766");
        verify(contacts).saveAndFlush(existingContact);
        verify(interactions).save(any());

        // Export and missing CRM dependencies guard
        when(bookings.findByFreelanceIdOrderByStartsAtAsc(1L)).thenReturn(List.of(b));
        assertThat(service.export(1L)).hasSize(1);

        service.setCrmDependencies(null, null, null);
        assertThatThrownBy(() -> service.convertToCrm(1L, 61L, null))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void convertCancelledBookingMarksStepCanceledAndCoversBusySlotsInactiveOwnerAndIdempotentCancel() {
        Booking cancelled = new Booking();
        cancelled.setId(62L);
        cancelled.setFreelanceId(1L);
        cancelled.setStartsAt(NOW.plusSeconds(7200));
        cancelled.setEndsAt(NOW.plusSeconds(9000));
        cancelled.setCancelledAt(NOW.minusSeconds(60));
        cancelled.setName("   ");
        cancelled.setEmail("");
        cancelled.setMessage("   ");

        user.setLanguagePreference("fr");
        when(bookings.findByIdAndFreelanceId(62L, 1L)).thenReturn(Optional.of(cancelled));
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(1L, "Contact")).thenReturn(Optional.empty());
        when(clients.save(any())).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(15L);
            return c;
        });
        when(contacts.save(any())).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(25L);
            return c;
        });
        ProjectDto dto = new ProjectDto();
        dto.setId(35L);
        when(projectService.create(any())).thenReturn(dto);
        Project proj = new Project();
        proj.setId(35L);
        when(projectRepository.findById(35L)).thenReturn(Optional.of(proj));

        org.mockito.ArgumentCaptor<InterviewStep> stepCap = org.mockito.ArgumentCaptor.forClass(InterviewStep.class);
        service.convertToCrm(1L, 62L, new BookingDtos.ConvertRequest(true, null));
        verify(steps).save(stepCap.capture());
        assertThat(stepCap.getValue().getStatus()).isEqualTo(StepStatus.CANCELED);
        assertThat(stepCap.getValue().getTitle()).isEqualTo("Appel de découverte");

        // Already cancelled booking: cancel() is idempotent
        assertThat(service.cancel(1L, 62L).cancelledAt()).isEqualTo(NOW.minusSeconds(60));

        // Busy slots filtering: active booking + planned step + canceled step + non-blocking unavailability
        BookingPage page = new BookingPage();
        page.setFreelanceId(1L);
        page.setEnabled(true);
        page.setTitle("Call");
        page.setDurationMinutes(30);
        page.setBufferMinutes(0);
        page.setMinNoticeHours(0);
        page.setMaxDaysAhead(7);
        page.setWindows(List.of(new BookingWindow(DayOfWeek.TUESDAY, LocalTime.of(10, 0), LocalTime.of(12, 0))));
        when(pages.findBySlug("slug-busy")).thenReturn(Optional.of(page));

        Booking active = new Booking();
        active.setStartsAt(Instant.parse("2026-06-16T08:00:00Z"));
        active.setEndsAt(Instant.parse("2026-06-16T08:30:00Z"));
        Booking ignoredCancelled = new Booking();
        ignoredCancelled.setCancelledAt(NOW);
        InterviewStep plannedStep = new InterviewStep();
        plannedStep.setDate(LocalDateTime.of(2026, 6, 16, 11, 0));
        plannedStep.setStatus(StepStatus.PLANNED);
        InterviewStep failedStep = new InterviewStep();
        failedStep.setDate(LocalDateTime.of(2026, 6, 16, 11, 30));
        failedStep.setStatus(StepStatus.FAILED);
        UnavailabilityPeriod nonBlocking = new UnavailabilityPeriod();
        nonBlocking.setStartDate(LocalDate.of(2026, 6, 16));
        nonBlocking.setEndDate(LocalDate.of(2026, 6, 16));
        nonBlocking.setBlockBooking(false);

        when(bookings.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(1L), any())).thenReturn(List.of(active, ignoredCancelled));
        when(steps.findByFreelanceIdAndDateBetween(eq(1L), any(), any())).thenReturn(List.of(plannedStep, failedStep));
        when(unavailability.findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(
            eq(1L), any(), any())).thenReturn(List.of(nonBlocking));

        assertThat(service.publicPage("slug-busy").days()).isNotEmpty();

        // Inactive owner hides booking page + missing page on renewLink throws 404
        user.setDisabledAt(LocalDateTime.of(2026, 6, 1, 0, 0));
        assertThatThrownBy(() -> service.publicPage("slug-busy")).isInstanceOf(ResourceNotFoundException.class);
        when(pages.findByFreelanceId(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.renewLink(1L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversLegacyTokenFallbackOptimisticLockAndInterruptedMailSend() throws Exception {
        // Optimistic lock mismatch on save
        BookingPage existing = new BookingPage();
        existing.setId(10L);
        existing.setFreelanceId(1L);
        existing.setVersion(5L);
        when(pages.findByFreelanceId(1L)).thenReturn(Optional.of(existing));
        BookingDtos.Settings stale = new BookingDtos.Settings(true, "Call", 30, 0, 0, 7, List.of(), null, 2L);
        assertThatThrownBy(() -> service.save(1L, stale))
            .isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);

        // Legacy plain cancel token fallback + InterruptedException on cancellation email send
        Booking b = new Booking();
        b.setId(70L);
        b.setFreelanceId(1L);
        b.setStartsAt(NOW.plusSeconds(3600));
        b.setEndsAt(NOW.plusSeconds(5400));
        b.setName("Rec");
        b.setEmail("rec@esn.fr");
        b.setCancelToken("plain-legacy-token");
        when(bookings.findByCancelToken(Tokens.sha256Hex("plain-legacy-token"))).thenReturn(Optional.empty());
        when(bookings.findByCancelToken("plain-legacy-token")).thenReturn(Optional.of(b));
        Email cancelMail = new Email("dev@indezy.test", "Subj", "<p>x</p>", "x", Map.of(), "k");
        when(emailComposer.composeCancellation(any(), any(), any(), anyBoolean(), any())).thenReturn(cancelMail);
        doThrow(new InterruptedException("stop")).when(mailer).send(cancelMail);
        assertThat(service.cancelByToken("plain-legacy-token").cancelToken()).isEqualTo("plain-legacy-token");
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void coversRateLimitPerAddressAlreadyLinkedConvertNoSyncAndNullOptionalDeps() {
        BookingPage page = new BookingPage();
        page.setFreelanceId(1L);
        page.setEnabled(true);
        page.setTitle("Call");
        page.setDurationMinutes(30);
        page.setBufferMinutes(0);
        page.setMinNoticeHours(0);
        page.setMaxDaysAhead(7);
        page.setWindows(List.of(new BookingWindow(DayOfWeek.TUESDAY, LocalTime.of(10, 0), LocalTime.of(15, 0))));
        when(pages.findBySlug("rate-slug")).thenReturn(Optional.of(page));
        when(pages.lockBySlug("rate-slug")).thenReturn(Optional.of(page));
        when(bookings.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(1L), any())).thenReturn(List.of());
        when(steps.findByFreelanceIdAndDateBetween(eq(1L), any(), any())).thenReturn(List.of());
        when(bookings.countByFreelanceIdAndCreatedAtAfter(eq(1L), any())).thenReturn(0L);
        when(bookings.save(any())).thenAnswer(inv -> {
            Booking b = inv.getArgument(0);
            b.setId(80L);
            return b;
        });

        List<Instant> starts = service.publicPage("rate-slug").days().getFirst().starts();
        // 5 calls from same IP succeed, 6th throws TooManyRequestsException
        service.setMailDependencies(null, null);
        service.setPushService(null);
        for (int i = 0; i < BookingService.PER_ADDRESS_PER_HOUR; i++) {
            service.book("rate-slug", new BookingDtos.Request(starts.get(i), "Rec", "rec@esn.fr", null, null), "9.9.9.9");
        }
        assertThatThrownBy(() -> service.book("rate-slug",
            new BookingDtos.Request(starts.get(5), "Rec", "rec@esn.fr", null, null), "9.9.9.9"))
            .isInstanceOf(TooManyRequestsException.class);

        // convertToCrm when contact & project already linked skips project/step/interaction creation
        Client existingClient = new Client();
        existingClient.setId(10L);
        Contact existingContact = new Contact();
        existingContact.setId(20L);
        existingContact.setEmail("rec@esn.fr");
        existingContact.setPhone("0600000000");
        existingContact.setClient(existingClient);
        Booking linked = new Booking();
        linked.setId(81L);
        linked.setFreelanceId(1L);
        linked.setStartsAt(NOW.plusSeconds(3600));
        linked.setEndsAt(NOW.plusSeconds(5400));
        linked.setName("Rec");
        linked.setEmail("rec@esn.fr");
        linked.setContactId(20L);
        linked.setProjectId(30L);
        linked.setMessage("Note");
        when(bookings.findByIdAndFreelanceId(81L, 1L)).thenReturn(Optional.of(linked));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(existingContact));
        BookingDtos.ConvertResult res = service.convertToCrm(1L, 81L, new BookingDtos.ConvertRequest(false, null));
        assertThat(res.projectId()).isEqualTo(30L);

        // Null users repo allows publicPage (ownerActive defaults true) & ownerLanguage defaults FR;
        // cancelByToken on already-cancelled booking is idempotent
        service.setUsers(null);
        assertThat(service.publicPage("rate-slug").days()).isNotEmpty();
        linked.setCancelledAt(NOW.minusSeconds(10));
        when(bookings.findByCancelToken(Tokens.sha256Hex("done-tok"))).thenReturn(Optional.of(linked));
        assertThat(service.cancelByToken("done-tok").cancelToken()).isEqualTo("done-tok");
    }

    @Test
    void coversAfterCommitMailUnmatchedStepsTargetRateAndMissingClientOnExistingContact() throws Exception {
        // Active transaction synchronization defers mail send until afterCommit
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            Booking b = new Booking();
            b.setId(90L);
            b.setFreelanceId(1L);
            b.setStartsAt(NOW.plusSeconds(3600));
            b.setEndsAt(NOW.plusSeconds(5400));
            b.setName("Paul");
            b.setEmail("paul@esn.fr");
            b.setProjectId(99L);
            InterviewStep otherDate = new InterviewStep();
            otherDate.setStatus(StepStatus.PLANNED);
            otherDate.setDate(LocalDateTime.ofInstant(NOW.plusSeconds(9999), BookingSlots.PARIS));
            InterviewStep validated = new InterviewStep();
            validated.setStatus(StepStatus.VALIDATED);
            validated.setDate(LocalDateTime.ofInstant(NOW.plusSeconds(3600), BookingSlots.PARIS));
            when(bookings.findByIdAndFreelanceId(90L, 1L)).thenReturn(Optional.of(b));
            when(steps.findByProjectId(99L)).thenReturn(List.of(otherDate, validated));
            Email mail = new Email("paul@esn.fr", "Cancelled", "<p>x</p>", "x", Map.of(), "k");
            when(emailComposer.composeCancellation(any(), any(), any(), anyBoolean(), any())).thenReturn(mail);

            service.cancel(1L, 90L);
            assertThat(otherDate.getStatus()).isEqualTo(StepStatus.PLANNED);
            assertThat(validated.getStatus()).isEqualTo(StepStatus.VALIDATED);
            for (var sync : org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(mailer).send(mail);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }

        // Existing contact with null client still creates/reuses a client & uses positive targetDailyRate
        Contact orphanContact = new Contact();
        orphanContact.setId(71L);
        orphanContact.setEmail("paul@esn.fr");
        orphanContact.setPhone("0600000001");
        Booking b2 = new Booking();
        b2.setId(91L);
        b2.setFreelanceId(1L);
        b2.setStartsAt(NOW.plusSeconds(7200));
        b2.setEndsAt(NOW.plusSeconds(9000));
        b2.setName("Paul");
        b2.setEmail("paul@esn.fr");
        b2.setCompany("  Beta ESN  ");
        b2.setPhone("0600000002");
        Client existingClient = new Client();
        existingClient.setId(44L);
        when(bookings.findByIdAndFreelanceId(91L, 1L)).thenReturn(Optional.of(b2));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(orphanContact));
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(1L, "Beta ESN")).thenReturn(Optional.of(existingClient));
        when(freelances.findTargetDailyRate(1L)).thenReturn(Optional.of(650));
        ProjectDto created = new ProjectDto();
        created.setId(55L);
        org.mockito.ArgumentCaptor<ProjectDto> projCap = org.mockito.ArgumentCaptor.forClass(ProjectDto.class);
        when(projectService.create(projCap.capture())).thenReturn(created);
        when(projectRepository.findById(55L)).thenReturn(Optional.empty());

        BookingDtos.ConvertResult res = service.convertToCrm(1L, 91L, new BookingDtos.ConvertRequest(true, "   "));
        assertThat(res.clientId()).isEqualTo(44L);
        assertThat(orphanContact.getPhone()).isEqualTo("0600000001");
        assertThat(projCap.getValue().getDailyRate()).isEqualTo(650);
    }

    @Test
    void coversOverlappingWindowsBlockingUnavailabilityPushWithCompanyNullEmailAndMailFailure() throws Exception {
        // Overlapping windows & inverted window rejected
        BookingDtos.Settings overlap = new BookingDtos.Settings(true, "Call", 30, 0, 0, 7, List.of(
            new BookingDtos.Window(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(12, 0)),
            new BookingDtos.Window(DayOfWeek.MONDAY, LocalTime.of(11, 0), LocalTime.of(14, 0))));
        assertThatThrownBy(() -> service.save(1L, overlap))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);
        BookingDtos.Settings inverted = new BookingDtos.Settings(true, "Call", 30, 0, 0, 7, List.of(
            new BookingDtos.Window(DayOfWeek.MONDAY, LocalTime.of(12, 0), LocalTime.of(10, 0))));
        assertThatThrownBy(() -> service.save(1L, inverted))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);

        // Blocking unavailability period + null-date interview step handled in free()
        BookingPage page = new BookingPage();
        page.setFreelanceId(1L);
        page.setEnabled(true);
        page.setTitle("Call");
        page.setDurationMinutes(30);
        page.setBufferMinutes(0);
        page.setMinNoticeHours(0);
        page.setMaxDaysAhead(7);
        page.setWindows(List.of(new BookingWindow(DayOfWeek.TUESDAY, LocalTime.of(10, 0), LocalTime.of(11, 0))));
        when(pages.findBySlug("block-slug")).thenReturn(Optional.of(page));
        when(bookings.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(1L), any())).thenReturn(List.of());
        InterviewStep nullDateStep = new InterviewStep();
        nullDateStep.setStatus(StepStatus.PLANNED);
        when(steps.findByFreelanceIdAndDateBetween(eq(1L), any(), any())).thenReturn(List.of(nullDateStep));
        UnavailabilityPeriod blocking = new UnavailabilityPeriod();
        blocking.setStartDate(LocalDate.of(2026, 6, 15));
        blocking.setEndDate(LocalDate.of(2026, 6, 25));
        blocking.setBlockBooking(true);
        when(unavailability.findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(
            eq(1L), any(), any())).thenReturn(List.of(blocking));
        assertThat(service.publicPage("block-slug").days()).isEmpty();

        // Null cancel token rejected; cancelByToken with company triggers push with company, handles MailException & unconfigured mailer
        assertThatThrownBy(() -> service.cancelByToken(null)).isInstanceOf(ResourceNotFoundException.class);
        Booking withCo = new Booking();
        withCo.setId(95L);
        withCo.setFreelanceId(1L);
        withCo.setStartsAt(NOW.plusSeconds(3600));
        withCo.setEndsAt(NOW.plusSeconds(5400));
        withCo.setName("Alice");
        withCo.setEmail("alice@esn.fr");
        withCo.setCompany("ESN Co");
        when(bookings.findByCancelToken(Tokens.sha256Hex("co-tok"))).thenReturn(Optional.of(withCo));
        Email mail = new Email("dev@indezy.test", "Subj", "<p>x</p>", "x", Map.of(), "k");
        when(emailComposer.composeCancellation(any(), any(), any(), anyBoolean(), any())).thenReturn(mail);
        doThrow(new dev.swirlit.indezy.mail.MailException("smtp down")).when(mailer).send(mail);
        assertThat(service.cancelByToken("co-tok").cancelToken()).isEqualTo("co-tok");

        // Unconfigured mailer skips send; convertToCrm handles null booking name/company, null-email contact, and null interactions repo
        when(mailer.configured()).thenReturn(false);
        withCo.setCancelledAt(null);
        when(bookings.findByIdAndFreelanceId(95L, 1L)).thenReturn(Optional.of(withCo));
        service.cancel(1L, 95L);

        Contact nameless = new Contact();
        nameless.setId(77L);
        nameless.setEmail(null);
        Booking bare = new Booking();
        bare.setId(96L);
        bare.setFreelanceId(1L);
        bare.setStartsAt(NOW.plusSeconds(3600));
        bare.setEndsAt(NOW.plusSeconds(5400));
        bare.setName(null);
        bare.setEmail("new@esn.fr");
        bare.setCompany("   ");
        bare.setMessage("Hi");
        when(bookings.findByIdAndFreelanceId(96L, 1L)).thenReturn(Optional.of(bare));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(nameless));
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(1L, "Contact")).thenReturn(Optional.empty());
        when(clients.save(any())).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(97L);
            return c;
        });
        when(contacts.save(any())).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(98L);
            return c;
        });
        service.setConversionDependencies(null, null);
        assertThat(service.convertToCrm(1L, 96L, null).contactId()).isEqualTo(98L);
    }

    @Test
    void coversRemainingBookingServiceEdgeBranches() throws Exception {
        // 1. Multiple non-overlapping windows on same day + existing page save + renewLink not found
        BookingPage existing = new BookingPage();
        existing.setId(5L);
        existing.setFreelanceId(1L);
        existing.setSlug("old-slug");
        existing.setVersion(1L);
        when(pages.findByFreelanceId(1L)).thenReturn(Optional.of(existing));
        when(pages.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        BookingDtos.Settings twoWin = new BookingDtos.Settings(true, "Call", 30, 0, 0, 7, List.of(
            new BookingDtos.Window(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(11, 0)),
            new BookingDtos.Window(DayOfWeek.MONDAY, LocalTime.of(14, 0), LocalTime.of(16, 0))), "Zoom", 1L);
        assertThat(service.save(1L, twoWin).settings().windows()).hasSize(2);
        when(pages.findByFreelanceId(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.renewLink(99L)).isInstanceOf(ResourceNotFoundException.class);

        // 2. cancel() idempotent on already cancelled; cancelByToken on past booking throws; legacy unhashed cancelToken fallback
        Booking past = new Booking();
        past.setId(101L);
        past.setFreelanceId(1L);
        past.setStartsAt(NOW.minusSeconds(3600));
        past.setEndsAt(NOW.minusSeconds(1800));
        past.setCancelledAt(NOW.minusSeconds(3000));
        when(bookings.findByIdAndFreelanceId(101L, 1L)).thenReturn(Optional.of(past));
        assertThat(service.cancel(1L, 101L).cancelledAt()).isNotNull();
        when(bookings.findByCancelToken(Tokens.sha256Hex("legacy-tok"))).thenReturn(Optional.empty());
        when(bookings.findByCancelToken("legacy-tok")).thenReturn(Optional.of(past));
        assertThatThrownBy(() -> service.cancelByToken("legacy-tok")).isInstanceOf(InvalidStateException.class);

        // 3. convertToCrm: EN language, cancelled booking creates CANCELED step, long message truncated, updates blank contact phone,
        //    null clients throws IllegalStateException
        User enUser = new User();
        enUser.setId(1L);
        enUser.setLanguagePreference("en");
        when(users.findByEmail("dev@indezy.test")).thenReturn(Optional.of(enUser));
        Contact noPhone = new Contact();
        noPhone.setId(80L);
        noPhone.setEmail("en@esn.fr");
        noPhone.setPhone("  ");
        Client cl = new Client();
        cl.setId(81L);
        noPhone.setClient(cl);
        Booking enBooking = new Booking();
        enBooking.setId(102L);
        enBooking.setFreelanceId(1L);
        enBooking.setStartsAt(NOW.plusSeconds(3600));
        enBooking.setEndsAt(NOW.plusSeconds(5400));
        enBooking.setName("Jane");
        enBooking.setEmail("en@esn.fr");
        enBooking.setPhone("0611223344");
        enBooking.setCancelledAt(NOW);
        enBooking.setMessage("M".repeat(600));
        when(bookings.findByIdAndFreelanceId(102L, 1L)).thenReturn(Optional.of(enBooking));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(noPhone));
        ProjectDto createdProj = new ProjectDto();
        createdProj.setId(82L);
        when(projectService.create(any())).thenReturn(createdProj);
        Project linkedEntity = new Project();
        linkedEntity.setId(82L);
        when(projectRepository.findById(82L)).thenReturn(Optional.of(linkedEntity));

        BookingDtos.ConvertResult conv = service.convertToCrm(1L, 102L, new BookingDtos.ConvertRequest(true, "Lead Java"));
        assertThat(conv.projectId()).isEqualTo(82L);
        assertThat(noPhone.getPhone()).isEqualTo("0611223344");

        service.setCrmDependencies(null, null, null);
        assertThatThrownBy(() -> service.convertToCrm(1L, 102L, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void coversNonBlockingUnavailabilityCanceledStepAndInterruptedMailSend() throws Exception {
        Booking past = new Booking();
        past.setId(101L);
        past.setFreelanceId(1L);
        past.setStartsAt(NOW.minusSeconds(3600));
        past.setEndsAt(NOW.minusSeconds(1800));
        past.setCancelledAt(NOW.minusSeconds(3000));

        // 4. free() ignores cancelled bookings, CANCELED steps, and non-blocking unavailability; sendAfterCommit handles InterruptedException
        BookingPage page = new BookingPage();
        page.setFreelanceId(1L);
        page.setEnabled(true);
        page.setTitle("Call");
        page.setDurationMinutes(30);
        page.setBufferMinutes(0);
        page.setMinNoticeHours(0);
        page.setMaxDaysAhead(7);
        page.setWindows(List.of(new BookingWindow(DayOfWeek.TUESDAY, LocalTime.of(10, 0), LocalTime.of(11, 0))));
        when(pages.findBySlug("nonblock-slug")).thenReturn(Optional.of(page));
        when(bookings.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(1L), any())).thenReturn(List.of(past));
        InterviewStep canceledStep = new InterviewStep();
        canceledStep.setDate(LocalDateTime.of(2026, 6, 16, 10, 0));
        canceledStep.setStatus(StepStatus.CANCELED);
        when(steps.findByFreelanceIdAndDateBetween(eq(1L), any(), any())).thenReturn(List.of(canceledStep));
        UnavailabilityPeriod nonBlocking = new UnavailabilityPeriod();
        nonBlocking.setStartDate(LocalDate.of(2026, 6, 15));
        nonBlocking.setEndDate(LocalDate.of(2026, 6, 25));
        nonBlocking.setBlockBooking(false);
        when(unavailability.findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(
            eq(1L), any(), any())).thenReturn(List.of(nonBlocking));
        assertThat(service.publicPage("nonblock-slug").days()).isNotEmpty();

        Booking active = new Booking();
        active.setId(103L);
        active.setFreelanceId(1L);
        active.setStartsAt(NOW.plusSeconds(3600));
        active.setEndsAt(NOW.plusSeconds(5400));
        active.setName("Bob");
        active.setEmail("bob@esn.fr");
        when(bookings.findByIdAndFreelanceId(103L, 1L)).thenReturn(Optional.of(active));
        Email mail = new Email("bob@esn.fr", "Subj", "<p>x</p>", "x", Map.of(), "k");
        when(emailComposer.composeCancellation(any(), any(), any(), anyBoolean(), any())).thenReturn(mail);
        doThrow(new InterruptedException("stop")).when(mailer).send(mail);
        service.cancel(1L, 103L);
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void coversSplitNameMultiWordNullDependenciesAndRemainingBookingGuards() {
        // Two-word name exercises splitName(space >= 0), blank phone, zero targetDailyRate, and null projectRepository
        Booking multi = new Booking();
        multi.setId(200L);
        multi.setFreelanceId(1L);
        multi.setStartsAt(NOW.plusSeconds(3600));
        multi.setEndsAt(NOW.plusSeconds(5400));
        multi.setName("Jean Dupont");
        multi.setEmail("jean@esn.fr");
        multi.setCompany("Dupont ESN");
        multi.setPhone("  ");
        multi.setMessage(null);
        when(bookings.findByIdAndFreelanceId(200L, 1L)).thenReturn(Optional.of(multi));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(1L, "Dupont ESN")).thenReturn(Optional.empty());
        when(clients.save(any())).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(201L);
            return c;
        });
        org.mockito.ArgumentCaptor<Contact> contactCap = org.mockito.ArgumentCaptor.forClass(Contact.class);
        when(contacts.save(contactCap.capture())).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(202L);
            return c;
        });
        when(freelances.findTargetDailyRate(1L)).thenReturn(Optional.of(0));
        ProjectDto createdProj = new ProjectDto();
        createdProj.setId(203L);
        when(projectService.create(any())).thenReturn(createdProj);
        service.setConversionDependencies(null, null);

        BookingDtos.ConvertResult res = service.convertToCrm(1L, 200L, new BookingDtos.ConvertRequest(true, "Dev"));
        assertThat(res.projectId()).isEqualTo(203L);
        assertThat(contactCap.getValue().getFirstName()).isEqualTo("Jean");
        assertThat(contactCap.getValue().getLastName()).isEqualTo("Dupont");

        // Re-converting with createProject=true when projectId already set skips creating a second project;
        // existingContact with null phone and booking with null phone skips phone update
        Contact existingNullPhone = new Contact();
        existingNullPhone.setId(202L);
        existingNullPhone.setEmail("other@esn.fr");
        Contact matchingNullPhone = new Contact();
        matchingNullPhone.setId(204L);
        matchingNullPhone.setEmail("jean@esn.fr");
        matchingNullPhone.setClient(new Client());
        matchingNullPhone.getClient().setId(201L);
        multi.setPhone(null);
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(existingNullPhone, matchingNullPhone));
        assertThat(service.convertToCrm(1L, 200L, new BookingDtos.ConvertRequest(true, "Ignored")).projectId()).isEqualTo(203L);

        // Partial CRM repo nulls throw IllegalStateException
        service.setCrmDependencies(clients, null, projectService);
        assertThatThrownBy(() -> service.convertToCrm(1L, 200L, null)).isInstanceOf(IllegalStateException.class);
        service.setCrmDependencies(clients, contacts, null);
        assertThatThrownBy(() -> service.convertToCrm(1L, 200L, null)).isInstanceOf(IllegalStateException.class);

        // Blank cancel token, inactive owner on cancelByToken, missing owner email, null emailComposer, and null unavailability repo
        assertThatThrownBy(() -> service.cancelByToken("   ")).isInstanceOf(ResourceNotFoundException.class);
        user.setDisabledAt(LocalDateTime.of(2026, 6, 1, 0, 0));
        when(bookings.findByCancelToken(Tokens.sha256Hex("inactive-tok"))).thenReturn(Optional.of(multi));
        assertThatThrownBy(() -> service.cancelByToken("inactive-tok")).isInstanceOf(ResourceNotFoundException.class);
        user.setDisabledAt(null);

        // Missing ownerEmail + null emailComposer on cancel & cancelByToken + blank freelance firstName
        freelance.setFirstName(" ");
        freelance.setLastName("Dev");
        freelance.setEmail(null);
        Booking active = new Booking();
        active.setId(205L);
        active.setFreelanceId(1L);
        active.setStartsAt(NOW.plusSeconds(3600));
        active.setEndsAt(NOW.plusSeconds(5400));
        active.setName("Solo");
        active.setEmail("solo@esn.fr");
        when(bookings.findByIdAndFreelanceId(205L, 1L)).thenReturn(Optional.of(active));
        service.setMailDependencies(mailer, null);
        service.cancel(1L, 205L);

        active.setCancelledAt(null);
        service.setUsers(null);
        when(bookings.findByCancelToken(Tokens.sha256Hex("no-owner-mail"))).thenReturn(Optional.of(active));
        assertThat(service.cancelByToken("no-owner-mail").freelancer()).isEqualTo("Dev");

        // ownerEmail present but emailComposer null
        freelance.setEmail("owner@esn.fr");
        active.setCancelledAt(null);
        assertThat(service.cancelByToken("no-owner-mail").cancelToken()).isEqualTo("no-owner-mail");

        // Null unavailability repo in free()
        service.setUnavailability(null);
        BookingPage page = new BookingPage();
        page.setFreelanceId(1L);
        page.setEnabled(true);
        page.setTitle("Call");
        page.setDurationMinutes(30);
        page.setBufferMinutes(0);
        page.setMinNoticeHours(0);
        page.setMaxDaysAhead(7);
        page.setWindows(List.of(new BookingWindow(DayOfWeek.TUESDAY, LocalTime.of(10, 0), LocalTime.of(11, 0))));
        when(pages.findBySlug("no-unavail")).thenReturn(Optional.of(page));
        when(bookings.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(1L), any())).thenReturn(List.of());
        when(steps.findByFreelanceIdAndDateBetween(eq(1L), any(), any())).thenReturn(List.of());
        assertThat(service.publicPage("no-unavail").days()).isNotEmpty();
    }

    @Test
    void coversBlankBookingPhoneNullFreelanceNameBlankEmailEmptyNameAndNullMail() {
        // Existing contact with blank phone + booking with blank phone; freelance with null firstName; null email from composer
        Contact existingBlankPhone = new Contact();
        existingBlankPhone.setId(301L);
        existingBlankPhone.setEmail("blank@esn.fr");
        existingBlankPhone.setPhone("   ");
        Client client = new Client();
        client.setId(302L);
        existingBlankPhone.setClient(client);

        Booking withBlankPhone = new Booking();
        withBlankPhone.setId(300L);
        withBlankPhone.setFreelanceId(1L);
        withBlankPhone.setStartsAt(NOW.plusSeconds(3600));
        withBlankPhone.setEndsAt(NOW.plusSeconds(5400));
        withBlankPhone.setName("   ");
        withBlankPhone.setEmail("blank@esn.fr");
        withBlankPhone.setPhone("   ");
        when(bookings.findByIdAndFreelanceId(300L, 1L)).thenReturn(Optional.of(withBlankPhone));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(existingBlankPhone));
        service.convertToCrm(1L, 300L, new BookingDtos.ConvertRequest(false, null));
        assertThat(existingBlankPhone.getPhone()).isEqualTo("   ");

        // Blank/null booking email & empty booking name -> splitName falls back to "Contact"
        Booking noEmail = new Booking();
        noEmail.setId(305L);
        noEmail.setFreelanceId(1L);
        noEmail.setStartsAt(NOW.plusSeconds(3600));
        noEmail.setEndsAt(NOW.plusSeconds(5400));
        noEmail.setName("   ");
        noEmail.setEmail("   ");
        noEmail.setCompany("Anon Co");
        when(bookings.findByIdAndFreelanceId(305L, 1L)).thenReturn(Optional.of(noEmail));
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(1L, "Anon Co")).thenReturn(Optional.of(client));
        org.mockito.ArgumentCaptor<Contact> savedContact = org.mockito.ArgumentCaptor.forClass(Contact.class);
        when(contacts.save(savedContact.capture())).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(306L);
            return c;
        });
        service.convertToCrm(1L, 305L, new BookingDtos.ConvertRequest(false, null));
        assertThat(savedContact.getValue().getFirstName()).isEqualTo("Contact");

        noEmail.setEmail(null);
        noEmail.setName("Madonna");
        noEmail.setContactId(null);
        service.convertToCrm(1L, 305L, new BookingDtos.ConvertRequest(false, null));

        // Null freelance firstName in name() + composer returning null email + null mailer in sendAfterCommit()
        freelance.setFirstName(null);
        freelance.setLastName("Solo");
        Booking toCancel = new Booking();
        toCancel.setId(307L);
        toCancel.setFreelanceId(1L);
        toCancel.setStartsAt(NOW.plusSeconds(3600));
        toCancel.setEndsAt(NOW.plusSeconds(5400));
        toCancel.setName("Rec");
        toCancel.setEmail("rec@esn.fr");
        when(bookings.findByIdAndFreelanceId(307L, 1L)).thenReturn(Optional.of(toCancel));
        when(emailComposer.composeCancellation(any(), any(), any(), anyBoolean(), any())).thenReturn(null);
        service.cancel(1L, 307L);
        assertThat(toCancel.getCancelledAt()).isEqualTo(NOW);

        toCancel.setCancelledAt(null);
        service.setMailDependencies(null, emailComposer);
        when(emailComposer.composeCancellation(any(), any(), any(), anyBoolean(), any()))
            .thenReturn(new Email("rec@esn.fr", "Subj", "<p>x</p>", "x", Map.of(), "k"));
        service.cancel(1L, 307L);
        assertThat(toCancel.getCancelledAt()).isEqualTo(NOW);
    }
}
