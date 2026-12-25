package dev.swirlit.indezy.service;

import dev.swirlit.indezy.mail.BookingEmailComposer;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingNoticeServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T10:00:00Z");

    @Mock
    private BookingRepository bookings;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private UserRepository users;
    @Mock
    private BookingEmailComposer composer;
    @Mock
    private ResendMailer mailer;
    @Mock
    private TransactionTemplate transactions;
    @Mock
    private BookingPageRepository bookingPages;

    private BookingNoticeService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        service = new BookingNoticeService(bookings, freelances, users, composer, mailer, transactions,
            Clock.fixed(NOW, ZoneOffset.UTC));
        lenient().when(transactions.execute(any())).thenAnswer(inv ->
            ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        lenient().doAnswer(inv -> {
            ((Consumer<Object>) inv.getArgument(0)).accept(null);
            return null;
        }).when(transactions).executeWithoutResult(any());
    }

    @Test
    void skipsWhenMailerDisabledAndHandlesAllClaimAndSendOutcomes() throws Exception {
        when(mailer.configured()).thenReturn(false);
        assertThat(service.sendDue()).isZero();

        when(mailer.configured()).thenReturn(true);
        // IDs: 1=already claimed, 2=missing booking, 3=missing user, 4=inactive user, 5=opted-out user, 6=ok FR no bookingPages, 7=ok EN fail->release
        when(bookings.findIdsAwaitingNotice(any())).thenReturn(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L));
        when(bookings.claimNotice(1L, NOW)).thenReturn(0);
        for (long id : new long[] {2L, 3L, 4L, 5L, 6L, 7L}) {
            when(bookings.claimNotice(id, NOW)).thenReturn(1);
        }

        when(bookings.findById(2L)).thenReturn(Optional.empty());

        Booking b3 = booking(3L, 13L);
        when(bookings.findById(3L)).thenReturn(Optional.of(b3));
        when(freelances.findById(13L)).thenReturn(Optional.empty());

        Booking b4 = booking(4L, 14L);
        when(bookings.findById(4L)).thenReturn(Optional.of(b4));
        Freelance f4 = freelance(14L, "inactive@t.fr");
        when(freelances.findById(14L)).thenReturn(Optional.of(f4));
        User u4 = new User();
        u4.setEmail("inactive@t.fr");
        u4.setDisabledAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        when(users.findByEmail("inactive@t.fr")).thenReturn(Optional.of(u4));

        Booking b5 = booking(5L, 15L);
        when(bookings.findById(5L)).thenReturn(Optional.of(b5));
        Freelance f5 = freelance(15L, "optout@t.fr");
        when(freelances.findById(15L)).thenReturn(Optional.of(f5));
        User u5 = new User();
        u5.setEmail("optout@t.fr");
        u5.setBookingEmails(false);
        when(users.findByEmail("optout@t.fr")).thenReturn(Optional.of(u5));

        Booking b6 = booking(6L, 16L);
        when(bookings.findById(6L)).thenReturn(Optional.of(b6));
        Freelance f6 = freelance(16L, "fr@t.fr");
        when(freelances.findById(16L)).thenReturn(Optional.of(f6));
        User u6 = new User();
        u6.setEmail("fr@t.fr");
        u6.setLanguagePreference("fr");
        when(users.findByEmail("fr@t.fr")).thenReturn(Optional.of(u6));
        Email e6 = new Email("fr@t.fr", "Sub", "<p>x</p>", "x", Map.of(), "k6");
        when(composer.compose(b6, "fr@t.fr", DocumentLanguage.FR, null)).thenReturn(e6);

        Booking b7 = booking(7L, 17L);
        when(bookings.findById(7L)).thenReturn(Optional.of(b7));
        Freelance f7 = freelance(17L, "en@t.fr");
        when(freelances.findById(17L)).thenReturn(Optional.of(f7));
        User u7 = new User();
        u7.setEmail("en@t.fr");
        u7.setLanguagePreference("en");
        when(users.findByEmail("en@t.fr")).thenReturn(Optional.of(u7));
        Email e7 = new Email("en@t.fr", "Sub", "<p>y</p>", "y", Map.of(), "k7");
        when(composer.compose(b7, "en@t.fr", DocumentLanguage.EN, null)).thenReturn(e7);
        lenient().doThrow(new MailException("smtp down")).when(mailer).send(e7);

        assertThat(service.sendDue()).isEqualTo(1);
        verify(mailer).send(e6);
        verify(bookings).releaseNotice(7L);

        // With bookingPages set, passes meeting location to composer
        service.setBookingPages(bookingPages);
        BookingPage page = new BookingPage();
        page.setLocation("https://meet.test/1");
        when(bookingPages.findByFreelanceId(16L)).thenReturn(Optional.of(page));
        when(bookings.findIdsAwaitingNotice(any())).thenReturn(List.of(6L));
        when(composer.compose(b6, "fr@t.fr", DocumentLanguage.FR, "https://meet.test/1")).thenReturn(e6);
        assertThat(service.sendDue()).isEqualTo(1);
    }

    private static Booking booking(long id, long freelanceId) {
        Booking b = new Booking();
        b.setId(id);
        b.setFreelanceId(freelanceId);
        return b;
    }

    private static Freelance freelance(long id, String email) {
        Freelance f = new Freelance();
        f.setId(id);
        f.setEmail(email);
        return f;
    }
}
