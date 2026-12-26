package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.UnavailabilityPeriod;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.model.enums.UnavailabilityKind;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.UnavailabilityPeriodRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CalendarIcsServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T10:00:00Z");

    @Mock
    private InterviewStepRepository steps;
    @Mock
    private BookingRepository bookings;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private UserRepository users;
    @Mock
    private BookingPageRepository bookingPages;
    @Mock
    private UnavailabilityPeriodRepository unavailability;

    private CalendarIcsService service;
    private Freelance freelance;

    @BeforeEach
    void setUp() {
        service = new CalendarIcsService(steps, bookings, freelances, users);
        service.setBookingPages(bookingPages);
        service.setUnavailability(unavailability);
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));

        freelance = new Freelance();
        freelance.setId(1L);
        freelance.setEmail("dev@indezy.test");
        lenient().when(freelances.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void feedTokenLifecycleAndExportByFeedToken() {
        when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        // Generates new token when none set
        String token1 = service.feedToken(1L);
        assertThat(token1).isNotBlank();
        assertThat(freelance.getCalendarFeedTokenEnc()).isEqualTo(token1);
        assertThat(freelance.getCalendarFeedTokenHash()).isEqualTo(Tokens.sha256Hex(token1));
        // Second call returns existing encrypted token
        assertThat(service.feedToken(1L)).isEqualTo(token1);

        // Legacy plaintext token migrated cleanly
        Freelance legacy = new Freelance();
        legacy.setId(2L);
        legacy.setCalendarFeedToken("legacy-token");
        when(freelances.findById(2L)).thenReturn(Optional.of(legacy));
        assertThat(service.feedToken(2L)).isEqualTo("legacy-token");
        assertThat(legacy.getCalendarFeedToken()).isNull();

        // Renew generates a different token
        String renewed = service.renewFeedToken(1L);
        assertThat(renewed).isNotEqualTo(token1);

        // exportByFeedToken validates blank, unknown, inactive owner, and active owner
        assertThatThrownBy(() -> service.exportByFeedToken("  ")).isInstanceOf(ResourceNotFoundException.class);
        User user = new User();
        when(users.findByEmail("dev@indezy.test")).thenReturn(Optional.of(user));
        when(freelances.findByCalendarFeedTokenHash(Tokens.sha256Hex(renewed))).thenReturn(Optional.of(freelance));
        when(steps.findDatedByFreelanceId(1L)).thenReturn(List.of());
        when(bookingPages.findByFreelanceId(1L)).thenReturn(Optional.empty());
        when(bookings.findByFreelanceIdOrderByStartsAtAsc(1L)).thenReturn(List.of());
        when(unavailability.findByFreelanceIdOrderByStartDateAscIdAsc(1L)).thenReturn(List.of());

        String ics = service.exportByFeedToken(renewed);
        assertThat(ics).contains("BEGIN:VCALENDAR", "END:VCALENDAR");

        user.setDisabledAt(LocalDateTime.of(2026, 6, 1, 0, 0));
        assertThatThrownBy(() -> service.exportByFeedToken(renewed)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void exportWorkspaceStepAndBookingProduceValidEscapedFoldedIcs() {
        Client client = new Client();
        client.setCompanyName("Acme, Corp; Test");
        Project project = new Project();
        project.setRole("Architecte Java");
        project.setClient(client);
        project.setWorkAddress("12 rue de la Paix, Paris; France");

        InterviewStep planned = new InterviewStep();
        planned.setId(10L);
        planned.setTitle("Entretien technique");
        planned.setDate(LocalDateTime.of(2026, 6, 20, 14, 0));
        planned.setStatus(StepStatus.PLANNED);
        planned.setNotes("Questions sur architecture\\microservices,\nKubernetes et observabilité " + "x".repeat(90));
        planned.setProject(project);

        InterviewStep canceled = new InterviewStep();
        canceled.setId(11L);
        canceled.setDate(LocalDateTime.of(2026, 6, 21, 10, 0));
        canceled.setStatus(StepStatus.CANCELED);

        InterviewStep undated = new InterviewStep();
        undated.setId(12L);
        undated.setStatus(StepStatus.PLANNED);

        BookingPage page = new BookingPage();
        page.setLocation("https://meet.example/room");

        Booking activeBooking = new Booking();
        activeBooking.setId(20L);
        activeBooking.setName("Alice Martin");
        activeBooking.setCompany("ESN Alpha");
        activeBooking.setEmail("alice@esn.fr");
        activeBooking.setMessage("Discuss TJM & start date");
        activeBooking.setStartsAt(Instant.parse("2026-06-22T09:00:00Z"));
        activeBooking.setEndsAt(Instant.parse("2026-06-22T09:30:00Z"));

        Booking cancelledBooking = new Booking();
        cancelledBooking.setId(21L);
        cancelledBooking.setCancelledAt(NOW);

        UnavailabilityPeriod vac = new UnavailabilityPeriod();
        vac.setId(30L);
        vac.setKind(UnavailabilityKind.VACATION);
        vac.setLabel("Congés d'été");
        vac.setStartDate(LocalDate.of(2026, 8, 1));
        vac.setEndDate(LocalDate.of(2026, 8, 15));

        UnavailabilityPeriod defaultLabel = new UnavailabilityPeriod();
        defaultLabel.setId(31L);
        defaultLabel.setKind(UnavailabilityKind.TRAINING);
        defaultLabel.setStartDate(LocalDate.of(2026, 9, 1));
        defaultLabel.setEndDate(LocalDate.of(2026, 9, 2));

        when(steps.findDatedByFreelanceId(1L)).thenReturn(List.of(planned, canceled, undated));
        when(bookingPages.findByFreelanceId(1L)).thenReturn(Optional.of(page));
        when(bookings.findByFreelanceIdOrderByStartsAtAsc(1L)).thenReturn(List.of(activeBooking, cancelledBooking));
        when(unavailability.findByFreelanceIdOrderByStartDateAscIdAsc(1L)).thenReturn(List.of(vac, defaultLabel));

        String workspaceIcs = service.exportWorkspace(1L);
        assertThat(workspaceIcs)
            .contains("UID:indezy-step-10@indezy")
            .doesNotContain("UID:indezy-step-11@indezy")
            .contains("UID:indezy-booking-20@indezy")
            .doesNotContain("UID:indezy-booking-21@indezy")
            .contains("UID:indezy-unavailability-30@indezy")
            .contains("SUMMARY:TRAINING")
            .contains("LOCATION:https://meet.example/room")
            .contains("\r\n ");

        // Single step export + undated rejection + 404
        when(steps.findById(10L)).thenReturn(Optional.of(planned));
        assertThat(service.exportStep(10L)).contains("UID:indezy-step-10@indezy");
        when(steps.findById(12L)).thenReturn(Optional.of(undated));
        assertThatThrownBy(() -> service.exportStep(12L)).isInstanceOf(IllegalArgumentException.class);
        when(steps.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.exportStep(99L)).isInstanceOf(ResourceNotFoundException.class);

        // Static bookingIcs helper
        String singleBooking = CalendarIcsService.bookingIcs(activeBooking, "Zaid Dev", NOW);
        assertThat(singleBooking).contains("SUMMARY:Call — Zaid Dev").contains("alice@esn.fr");

        // Blank company does not render empty parentheses in summary
        Booking blankCompany = new Booking();
        blankCompany.setId(22L);
        blankCompany.setName("Bob");
        blankCompany.setCompany("   ");
        blankCompany.setEmail("bob@example.com");
        blankCompany.setStartsAt(Instant.parse("2026-06-22T10:00:00Z"));
        blankCompany.setEndsAt(Instant.parse("2026-06-22T10:30:00Z"));
        assertThat(CalendarIcsService.bookingIcs(blankCompany, null, NOW))
            .contains("SUMMARY:Call — Bob\r\n")
            .doesNotContain("()");
    }

    @Test
    void coversOptionalDependenciesNullChecksCanceledExportAndBlankFallbacks() {
        service.setClock(null);
        service.setBookingPages(null);
        service.setUnavailability(null);

        // Missing workspace on feedToken / renewFeedToken
        when(freelances.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.feedToken(404L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.renewFeedToken(404L)).isInstanceOf(ResourceNotFoundException.class);

        // Blank encrypted & blank legacy token -> generates fresh token
        Freelance blankTok = new Freelance();
        blankTok.setId(3L);
        blankTok.setEmail("u@indezy.test");
        blankTok.setCalendarFeedTokenEnc("   ");
        blankTok.setCalendarFeedToken("   ");
        when(freelances.findById(3L)).thenReturn(Optional.of(blankTok));
        assertThat(service.feedToken(3L)).isNotBlank();

        // exportByFeedToken: null token -> 404; legacy plaintext token lookup + missing user -> 404
        assertThatThrownBy(() -> service.exportByFeedToken(null)).isInstanceOf(ResourceNotFoundException.class);
        when(freelances.findByCalendarFeedTokenHash(Tokens.sha256Hex("plain"))).thenReturn(Optional.empty());
        when(freelances.findByCalendarFeedToken("plain")).thenReturn(Optional.of(blankTok));
        when(users.findByEmail("u@indezy.test")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.exportByFeedToken("plain")).isInstanceOf(ResourceNotFoundException.class);

        // Step with null project & null title, step with blank role/null client/notes-only/blank address, and CANCELED single step
        InterviewStep bareStep = new InterviewStep();
        bareStep.setId(40L);
        bareStep.setTitle(null);
        bareStep.setDate(LocalDateTime.of(2026, 7, 1, 9, 0));
        bareStep.setStatus(StepStatus.PLANNED);

        Project sparseProject = new Project();
        sparseProject.setRole("   ");
        sparseProject.setClient(new Client());
        sparseProject.setWorkAddress("   ");
        InterviewStep notesOnly = new InterviewStep();
        notesOnly.setId(41L);
        notesOnly.setTitle("Call");
        notesOnly.setDate(LocalDateTime.of(2026, 7, 2, 10, 0));
        notesOnly.setStatus(StepStatus.CANCELED);
        notesOnly.setNotes("Solo notes");
        notesOnly.setProject(sparseProject);

        InterviewStep blankNotes = new InterviewStep();
        blankNotes.setId(42L);
        blankNotes.setTitle("Screen");
        blankNotes.setDate(LocalDateTime.of(2026, 7, 3, 11, 0));
        blankNotes.setStatus(StepStatus.PLANNED);
        blankNotes.setNotes("   ");
        Project noClientProject = new Project();
        noClientProject.setRole("Lead");
        blankNotes.setProject(noClientProject);

        InterviewStep nullRoleStep = new InterviewStep();
        nullRoleStep.setId(43L);
        nullRoleStep.setTitle("Intro");
        nullRoleStep.setDate(LocalDateTime.of(2026, 7, 4, 11, 0));
        nullRoleStep.setStatus(StepStatus.PLANNED);
        Project nullRoleProject = new Project();
        nullRoleProject.setRole(null);
        nullRoleStep.setProject(nullRoleProject);

        when(steps.findDatedByFreelanceId(3L)).thenReturn(List.of(bareStep, blankNotes, nullRoleStep));
        when(bookings.findByFreelanceIdOrderByStartsAtAsc(3L)).thenReturn(List.of());
        String ws = service.exportWorkspace(3L);
        assertThat(ws).contains("UID:indezy-step-40@indezy", "UID:indezy-step-42@indezy", "UID:indezy-step-43@indezy");

        when(steps.findById(41L)).thenReturn(Optional.of(notesOnly));
        assertThat(service.exportStep(41L)).contains("STATUS:CANCELLED", "DESCRIPTION:Solo notes");

        // Unavailability with blank label uses kind name
        service.setUnavailability(unavailability);
        UnavailabilityPeriod blankLabel = new UnavailabilityPeriod();
        blankLabel.setId(50L);
        blankLabel.setKind(UnavailabilityKind.VACATION);
        blankLabel.setLabel("   ");
        blankLabel.setStartDate(LocalDate.of(2026, 8, 1));
        blankLabel.setEndDate(LocalDate.of(2026, 8, 2));
        when(unavailability.findByFreelanceIdOrderByStartDateAscIdAsc(3L)).thenReturn(List.of(blankLabel));
        assertThat(service.exportWorkspace(3L)).contains("SUMMARY:VACATION");

        // Booking with phone, blank message, blank freelancerName, blank location, and cancelledAt set; plus blank phone
        Booking cancelled = new Booking();
        cancelled.setId(60L);
        cancelled.setName("Claire");
        cancelled.setEmail("claire@esn.fr");
        cancelled.setPhone("+33600000000");
        cancelled.setMessage("   ");
        cancelled.setCancelledAt(NOW);
        cancelled.setStartsAt(Instant.parse("2026-07-05T09:00:00Z"));
        cancelled.setEndsAt(Instant.parse("2026-07-05T09:30:00Z"));
        String cancelledIcs = CalendarIcsService.bookingIcs(cancelled, "   ", "   ", NOW);
        assertThat(cancelledIcs).contains("STATUS:CANCELLED", "+33600000000").doesNotContain("LOCATION:");
        cancelled.setPhone("   ");
        assertThat(CalendarIcsService.bookingIcs(cancelled, "   ", "   ", NOW)).doesNotContain("Phone:");
    }
}
