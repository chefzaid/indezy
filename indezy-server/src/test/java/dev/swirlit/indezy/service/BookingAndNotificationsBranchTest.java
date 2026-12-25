package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.BookingDtos;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.mail.BookingEmailComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BookingAndNotificationsBranchTest {

    @Test
    void bookingServiceCoversValidationCancelIcsAndCrmConversionBranches() {
        BookingPageRepository pages = mock(BookingPageRepository.class);
        BookingRepository bookings = mock(BookingRepository.class);
        InterviewStepRepository steps = mock(InterviewStepRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        UserRepository users = mock(UserRepository.class);
        ClientRepository clients = mock(ClientRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        ProjectRepository projectRepo = mock(ProjectRepository.class);
        ProjectService projectService = mock(ProjectService.class);
        ResendMailer mailer = mock(ResendMailer.class);
        BookingEmailComposer composer = mock(BookingEmailComposer.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);

        BookingService service = new BookingService(pages, bookings, steps, freelances, clock);
        service.setUsers(users);
        service.setMailDependencies(mailer, composer);

        // Inverted & overlapping windows rejected
        BookingDtos.Settings inverted = new BookingDtos.Settings(true, "Call", 30, 15, 24, 21,
            List.of(new BookingDtos.Window(DayOfWeek.MONDAY, LocalTime.of(12, 0), LocalTime.of(10, 0))));
        assertThatThrownBy(() -> service.save(1L, inverted)).isInstanceOf(FieldRejectedException.class);
        BookingDtos.Settings overlap = new BookingDtos.Settings(true, "Call", 30, 15, 24, 21,
            List.of(
                new BookingDtos.Window(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(11, 0)),
                new BookingDtos.Window(DayOfWeek.MONDAY, LocalTime.of(10, 30), LocalTime.of(12, 0))));
        assertThatThrownBy(() -> service.save(1L, overlap)).isInstanceOf(FieldRejectedException.class);

        // Missing CRM deps throws IllegalStateException
        Booking booking = new Booking();
        booking.setId(5L);
        booking.setFreelanceId(1L);
        booking.setName("Claire Dupont");
        booking.setEmail("claire@acme.fr");
        booking.setPhone("0601020304");
        booking.setCompany("Acme");
        booking.setMessage("Discuss Java mission");
        booking.setStartsAt(Instant.parse("2026-10-20T10:00:00Z"));
        booking.setEndsAt(Instant.parse("2026-10-20T10:30:00Z"));
        booking.setCancelToken(Tokens.sha256Hex("cancel-tok"));
        when(bookings.findByIdAndFreelanceId(5L, 1L)).thenReturn(Optional.of(booking));
        when(bookings.findByCancelToken(Tokens.sha256Hex("cancel-tok"))).thenReturn(Optional.of(booking));
        assertThatThrownBy(() -> service.convertToCrm(1L, 5L, new BookingDtos.ConvertRequest(true, null)))
            .isInstanceOf(IllegalStateException.class);

        // Wire CRM deps & convert to CRM + project + step
        service.setCrmDependencies(clients, contacts, projectService);
        service.setConversionDependencies(interactions, projectRepo);
        Freelance f = new Freelance();
        f.setId(1L);
        f.setFirstName("Zaid");
        f.setLastName("Dev");
        f.setEmail("z@ex.com");
        User enUser = new User();
        enUser.setEmail("z@ex.com");
        enUser.setLanguagePreference("en");
        when(freelances.findById(1L)).thenReturn(Optional.of(f));
        when(users.findByEmail("z@ex.com")).thenReturn(Optional.of(enUser));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(1L, "Acme")).thenReturn(Optional.empty());
        when(clients.save(any())).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(11L);
            return c;
        });
        when(contacts.save(any())).thenAnswer(inv -> {
            Contact ct = inv.getArgument(0);
            ct.setId(22L);
            return ct;
        });
        ProjectDto createdDto = new ProjectDto();
        createdDto.setId(33L);
        when(projectService.create(any())).thenReturn(createdDto);
        Project linked = new Project();
        linked.setId(33L);
        when(projectRepo.findById(33L)).thenReturn(Optional.of(linked));

        BookingDtos.ConvertResult conv = service.convertToCrm(1L, 5L, new BookingDtos.ConvertRequest(true, ""));
        assertThat(conv.projectId()).isEqualTo(33L);
        verify(steps).save(any());
        assertIcsAndCancellation(service, pages, bookings, steps, booking);
    }

    private static void assertIcsAndCancellation(BookingService service, BookingPageRepository pages,
                                                 BookingRepository bookings, InterviewStepRepository steps,
                                                 Booking booking) {
        BookingPage page = new BookingPage();
        page.setLocation("https://meet.example/zaid");
        when(pages.findByFreelanceId(1L)).thenReturn(Optional.of(page));
        assertThat(service.ics(1L, 5L)).contains("BEGIN:VCALENDAR");
        assertThat(service.icsByCancelToken("cancel-tok")).contains("BEGIN:VCALENDAR");

        InterviewStep planned = new InterviewStep();
        planned.setStatus(StepStatus.PLANNED);
        planned.setDate(LocalDateTime.ofInstant(booking.getStartsAt(), BookingSlots.PARIS));
        when(steps.findByProjectId(33L)).thenReturn(List.of(planned));
        service.cancelByToken("cancel-tok");
        assertThat(planned.getStatus()).isEqualTo(StepStatus.CANCELED);

        Booking past = new Booking();
        past.setId(6L);
        past.setFreelanceId(1L);
        past.setEndsAt(Instant.parse("2026-10-01T10:00:00Z"));
        when(bookings.findByCancelToken(Tokens.sha256Hex("past-tok"))).thenReturn(Optional.of(past));
        assertThatThrownBy(() -> service.cancelByToken("past-tok")).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void networkNotificationCoversMentionsPrivacyAdminBypassAndSystemNotices() {
        NetworkCommunityRepository communities = mock(NetworkCommunityRepository.class);
        NetworkIdeaRepository ideas = mock(NetworkIdeaRepository.class);
        NetworkMeetupRepository meetups = mock(NetworkMeetupRepository.class);
        NetworkService network = mock(NetworkService.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        NetworkNotificationRepository notifications = mock(NetworkNotificationRepository.class);
        NetworkRestrictionRepository restrictions = mock(NetworkRestrictionRepository.class);
        NetworkPostRepository posts = mock(NetworkPostRepository.class);
        NetworkEvents events = mock(NetworkEvents.class);
        NetworkCommunityMemberRepository cmRepo = mock(NetworkCommunityMemberRepository.class);
        NetworkFollowRepository followRepo = mock(NetworkFollowRepository.class);
        AdminService admin = mock(AdminService.class);

        NetworkNotificationService service = new NetworkNotificationService(
            communities, ideas, meetups, network, members, notifications, restrictions, posts, events);
        service.setPrivacyDependencies(cmRepo, followRepo, admin);

        // Self/null/duplicate/system/moderation branches
        service.notify(null, 1L, NetworkNotificationType.LIKE, 10L);
        service.notify(1L, 1L, NetworkNotificationType.LIKE, 10L);
        NetworkMember m2 = new NetworkMember();
        m2.setUserId(2L);
        m2.setActive(true);
        m2.setHandle("alice");
        when(members.findByUserId(2L)).thenReturn(Optional.of(m2));
        when(restrictions.blockedEitherWay(2L)).thenReturn(List.of());
        when(notifications.existsByRecipientIdAndActorIdAndTypeAndPostId(2L, 1L, NetworkNotificationType.LIKE, 10L)).thenReturn(true);
        service.notify(2L, 1L, NetworkNotificationType.LIKE, 10L);

        service.idea(2L, 50L);
        service.meetup(2L, NetworkNotificationType.MEETUP_REMINDER, 60L);
        service.moderation(2L, NetworkNotificationType.WARNED);

        // Private community + private author mentions: non-member skipped, admin member & follower notified
        NetworkCommunity privComm = new NetworkCommunity();
        privComm.setPrivateCommunity(true);
        NetworkMember author = new NetworkMember();
        author.setUserId(1L);
        author.setPrivateCard(true);
        NetworkMember bob = new NetworkMember();
        bob.setUserId(3L);
        bob.setActive(true);
        bob.setHandle("bob");

        when(communities.findById(99L)).thenReturn(Optional.of(privComm));
        when(members.findByUserId(1L)).thenReturn(Optional.of(author));
        when(members.findByUserId(3L)).thenReturn(Optional.of(bob));
        when(members.findByHandle("alice")).thenReturn(Optional.of(m2));
        when(members.findByHandle("bob")).thenReturn(Optional.of(bob));
        when(admin.isAdmin(2L)).thenReturn(true);
        when(admin.isAdmin(3L)).thenReturn(false);
        when(cmRepo.findByCommunityIdAndUserId(99L, 3L)).thenReturn(Optional.of(new NetworkCommunityMember()));
        when(followRepo.findByFollowerIdAndFollowedId(2L, 1L)).thenReturn(Optional.of(new NetworkFollow()));
        when(followRepo.findByFollowerIdAndFollowedId(3L, 1L)).thenReturn(Optional.empty());
        when(restrictions.blockedEitherWay(3L)).thenReturn(List.of());

        service.newMentions("Hi @bob", "Hi @bob and @alice", 1L, 10L, 99L);
        service.mentions("Hi @bob", 1L, 10L, 99L);
        assertThat(NetworkNotificationService.extractMentions("   ")).isEmpty();
        verify(events, atLeastOnce()).notice(2L);
    }
}
