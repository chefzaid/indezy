package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ContactPersonalDataDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.AutopilotDraft;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.ContactRelation;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InboxEmail;
import dev.swirlit.indezy.model.ScheduledContactEmail;
import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContactPrivacyServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void exportsMinimalPersonalDataWithoutOptionalRepositoriesAndErasesContact() {
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        ContactRelationRepository relations = mock(ContactRelationRepository.class);
        ContactService contactService = mock(ContactService.class);
        AccountEventService accountEvents = mock(AccountEventService.class);
        ContactPrivacyService service = new ContactPrivacyService(contacts, interactions, relations, contactService, accountEvents, CLOCK);

        when(contacts.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.personalData(99L, 1L)).isInstanceOf(ResourceNotFoundException.class);

        Contact contact = new Contact();
        contact.setId(10L);
        contact.setFirstName("Alice");
        contact.setLastName("Martin");
        contact.setDoNotContact(true);

        Contact peer = new Contact();
        peer.setId(11L);
        ContactRelation rel = new ContactRelation();
        rel.setFirst(contact);
        rel.setSecond(peer);
        rel.setNote("Met at meetup");

        when(contacts.findById(10L)).thenReturn(Optional.of(contact));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(10L)).thenReturn(List.of());
        when(relations.findInvolving(List.of(10L))).thenReturn(List.of(rel));

        ContactPersonalDataDto dto = service.personalData(10L, 1L);
        assertThat(dto.keptBy()).isNull();
        assertThat(dto.company()).isNull();
        assertThat(dto.doNotContact()).isTrue();
        assertThat(dto.exportedOn()).isEqualTo(LocalDate.of(2026, 6, 15));
        assertThat(dto.worksWith()).hasSize(1);
        assertThat(dto.worksWith().get(0).company()).isNull();
        assertThat(dto.scheduledEmails()).isEmpty();
        assertThat(dto.autopilotDrafts()).isEmpty();
        assertThat(dto.inboxEmails()).isEmpty();
        assertThat(dto.testimonials()).isEmpty();
        assertThat(dto.invitedToNetwork()).isFalse();
        assertThat(dto.bookings()).isEmpty();
        verify(accountEvents).record(1L, AccountEventType.CONTACT_DATA_EXPORTED, "contact 10");

        service.erase(10L, 1L);
        verify(contactService).delete(10L);
        verify(accountEvents).record(1L, AccountEventType.CONTACT_ERASED, "contact 10");
    }

    @Test
    void exportsAllSupplementaryRecordsWhenRepositoriesAreWired() {
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        ContactRelationRepository relations = mock(ContactRelationRepository.class);
        ContactService contactService = mock(ContactService.class);
        AccountEventService accountEvents = mock(AccountEventService.class);
        ScheduledContactEmailRepository scheduledRepo = mock(ScheduledContactEmailRepository.class);
        AutopilotDraftRepository draftRepo = mock(AutopilotDraftRepository.class);
        InboxEmailRepository inboxRepo = mock(InboxEmailRepository.class);
        TestimonialRepository testimonialRepo = mock(TestimonialRepository.class);
        NetworkInvitationRepository invitationRepo = mock(NetworkInvitationRepository.class);
        BookingRepository bookingRepo = mock(BookingRepository.class);

        ContactPrivacyService service = new ContactPrivacyService(contacts, interactions, relations, contactService, accountEvents, CLOCK);
        service.setSupplementaryRepositories(scheduledRepo, draftRepo, inboxRepo, testimonialRepo, invitationRepo);
        service.setBookingRepository(bookingRepo);

        Freelance freelance = new Freelance();
        freelance.setFirstName("Zaid");
        freelance.setLastName(" ");
        Client client = new Client();
        client.setCompanyName("Acme");
        Contact contact = new Contact();
        contact.setId(20L);
        contact.setFreelance(freelance);
        contact.setClient(client);
        contact.setFirstName("Bob");
        contact.setLastName("Lee");

        Contact peer = new Contact();
        peer.setId(21L);
        peer.setClient(client);
        ContactRelation rel = new ContactRelation();
        rel.setFirst(contact);
        rel.setSecond(peer);

        ContactInteraction interaction = new ContactInteraction();
        interaction.setSummary("Call");
        ScheduledContactEmail scheduled = new ScheduledContactEmail();
        scheduled.setSubject("Follow-up");
        AutopilotDraft draft = new AutopilotDraft();
        draft.setSubject("Draft");
        InboxEmail inbox = new InboxEmail();
        inbox.setSender("bob@acme.fr");
        Testimonial testimonial = new Testimonial();
        testimonial.setStatus(TestimonialStatus.APPROVED);
        testimonial.setRecipientName("Bob Lee");
        Booking booking = new Booking();
        booking.setCompany("Acme");

        when(contacts.findById(20L)).thenReturn(Optional.of(contact));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(20L)).thenReturn(List.of(interaction));
        when(relations.findInvolving(List.of(20L))).thenReturn(List.of(rel));
        when(scheduledRepo.findByContactIdOrderBySendAtAsc(20L)).thenReturn(List.of(scheduled));
        when(draftRepo.findByContactIdOrderByCreatedAtDesc(20L)).thenReturn(List.of(draft));
        when(inboxRepo.findByContactIdOrderByCreatedAtDesc(20L)).thenReturn(List.of(inbox));
        when(testimonialRepo.findByContactIdOrderByIdDesc(20L)).thenReturn(List.of(testimonial));
        when(invitationRepo.existsByContactId(20L)).thenReturn(true);
        when(bookingRepo.findByContactIdOrderByStartsAtAsc(20L)).thenReturn(List.of(booking));

        ContactPersonalDataDto dto = service.personalData(20L, 2L);
        assertThat(dto.keptBy()).isEqualTo("Zaid");
        assertThat(dto.company()).isEqualTo("Acme");
        assertThat(dto.worksWith().get(0).company()).isEqualTo("Acme");
        assertThat(dto.exchanges()).hasSize(1);
        assertThat(dto.scheduledEmails()).hasSize(1);
        assertThat(dto.autopilotDrafts()).hasSize(1);
        assertThat(dto.inboxEmails()).hasSize(1);
        assertThat(dto.testimonials()).hasSize(1);
        assertThat(dto.invitedToNetwork()).isTrue();
        assertThat(dto.bookings()).hasSize(1);
    }
}
