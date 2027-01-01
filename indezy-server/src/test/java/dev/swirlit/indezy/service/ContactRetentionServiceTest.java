package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContactRetentionServiceTest {

    @Mock
    private FreelanceRepository freelances;
    @Mock
    private ContactRepository contacts;
    @Mock
    private AccountEventService accountEvents;
    @Mock
    private AutopilotDraftRepository drafts;
    @Mock
    private ScheduledContactEmailRepository scheduled;
    @Mock
    private InboxEmailRepository inbox;
    @Mock
    private TestimonialRepository testimonials;
    @Mock
    private NetworkInvitationRepository invitations;
    @Mock
    private BookingRepository bookings;

    @Test
    void anonymizesDormantContactsWithAndWithoutOptionalCleanupRepositories() {
        ContactRetentionService service = new ContactRetentionService(freelances, contacts, accountEvents);
        LocalDateTime now = LocalDateTime.of(2026, 6, 15, 10, 0);

        // No dormant contacts -> returns 0
        when(freelances.findContactRetentionWorkspaces()).thenReturn(List.<Object[]>of(new Object[] {1L, 10L, 3}));
        when(contacts.findDormant(eq(1L), any(), any())).thenReturn(List.of());
        assertThat(service.anonymizeDormant(now)).isZero();

        // Dormant contacts without optional repos
        when(contacts.findDormant(eq(1L), any(), any())).thenReturn(List.of(100L, 101L));
        assertThat(service.anonymizeDormant(now)).isEqualTo(2);
        verify(contacts).anonymize(List.of(100L, 101L), ContactRetentionService.PLACEHOLDER, now);
        verify(accountEvents).record(10L, AccountEventType.CONTACTS_ANONYMIZED, "2");

        // With all optional cleanup repositories wired
        service.setCleanupRepositories(drafts, scheduled, inbox, testimonials, invitations);
        service.setBookingRepository(bookings);
        assertThat(service.anonymizeDormant(now)).isEqualTo(2);
        verify(drafts).deleteByContactIdIn(List.of(100L, 101L));
        verify(scheduled).deleteByContactIdIn(List.of(100L, 101L));
        verify(inbox).anonymizeContacts(List.of(100L, 101L));
        verify(testimonials).anonymizeContacts(List.of(100L, 101L), ContactRetentionService.PLACEHOLDER);
        verify(invitations).deleteByContactIdIn(List.of(100L, 101L));
        verify(bookings).anonymizeContacts(List.of(100L, 101L), ContactRetentionService.PLACEHOLDER);
    }
}
