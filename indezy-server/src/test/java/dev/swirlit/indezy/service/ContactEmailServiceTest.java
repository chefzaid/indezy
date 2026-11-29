package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ServiceUnavailableException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ContactEmailComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContactEmailServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-22T10:00:00Z");

    @Mock
    private ResendMailer mailer;
    @Mock
    private ContactEmailComposer composer;
    @Mock
    private ContactRepository contacts;
    @Mock
    private ContactInteractionRepository interactions;
    @Mock
    private ProjectRepository projects;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private DossierService dossiers;

    @Test
    void sendsAtMostFiftyEmailsADayForAWorkspace() throws Exception {
        ContactEmailService service = new ContactEmailService(mailer, composer, contacts, interactions, projects, freelances, dossiers,
            Clock.fixed(NOW, ZoneOffset.UTC), Transactions.inline());
        Contact contact = new Contact();
        contact.setEmail("lea@acme.example");
        when(mailer.configured()).thenReturn(true);
        when(contacts.findById(3L)).thenReturn(Optional.of(contact));
        when(freelances.findById(1L)).thenReturn(Optional.of(new Freelance()));
        when(interactions.countByContactFreelanceIdAndEmailSentAtAfter(eq(1L), any())).thenReturn(50L);

        assertThatThrownBy(() -> service.send(1L, 3L, message(false)))
            .isInstanceOf(InvalidStateException.class).hasMessageStartingWith("Up to 50 emails a day go from Indezy");
        verify(mailer, never()).send(any());
        verify(interactions, never()).save(any());
    }

    private ContactEmailService service() {
        return new ContactEmailService(mailer, composer, contacts, interactions, projects, freelances, dossiers, Clock.fixed(NOW, ZoneOffset.UTC),
            Transactions.inline());
    }

    private static ContactEmailService.Message message(boolean copy) {
        return new ContactEmailService.Message(null, "Relance", "Bonjour", false, copy, null, false, null, null);
    }

    private static final Email EMAIL = new Email("lea@acme.example", "Relance", "<p>Bonjour</p>", "Bonjour", Map.of(), "key", "Alice", null, List.of());

    private Contact contact(String email) {
        Contact contact = new Contact();
        contact.setFirstName("Léa");
        contact.setEmail(email);
        when(mailer.configured()).thenReturn(true);
        when(contacts.findById(3L)).thenReturn(Optional.of(contact));
        return contact;
    }

    @Test
    void sendsNothingToAContactWithoutAnEmailOrWithTheirExchangesFull() throws Exception {
        contact(" ");
        assertThatThrownBy(() -> service().send(1L, 3L, message(false))).isInstanceOf(FieldRejectedException.class)
            .hasMessageContaining("no email address");

        contact("lea@acme.example");
        when(freelances.findById(1L)).thenReturn(Optional.of(new Freelance()));
        when(interactions.countByContactId(3L)).thenReturn((long) ContactInteractionService.MAX_INTERACTIONS);
        assertThatThrownBy(() -> service().send(1L, 3L, message(false))).isInstanceOf(InvalidStateException.class);
        verify(mailer, never()).send(any());
    }

    @Test
    void sendsTheEmailEvenWhenItsCopyCannotGoAndSaysSoWhenTheEmailItselfCannot() throws Exception {
        contact("lea@acme.example");
        Freelance workspace = new Freelance();
        workspace.setEmail("alice@example.com");
        when(freelances.findById(1L)).thenReturn(Optional.of(workspace));
        when(composer.compose(any(), any(), any(), any(), any(), any(ContactEmailComposer.Delivery.class))).thenReturn(EMAIL);
        Email copy = new Email("alice@example.com", "Copie", "<p>Bonjour</p>", "Bonjour", Map.of(), "key-copy", "Indezy", null, List.of());
        when(composer.copy(any(), any(), any(), any(), any(), any())).thenReturn(copy);
        // The email goes; its copy to the sender does not.
        org.mockito.Mockito.doAnswer(invocation -> {
            if (invocation.getArgument(0) == copy) {
                throw new MailException("Resend down");
            }
            return null;
        }).when(mailer).send(any());

        assertThat(service().send(1L, 3L, message(true)).summary()).isEqualTo("Relance");
        verify(mailer).send(EMAIL);

        org.mockito.Mockito.doThrow(new InterruptedException()).when(mailer).send(any());
        assertThatThrownBy(() -> service().send(1L, 3L, message(false))).isInstanceOf(ServiceUnavailableException.class);
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void answersThatAnUnknownObjectionLinkLeadsNowhere() {
        when(interactions.findByObjectionToken("unknown")).thenReturn(Optional.empty());
        assertThat(service().object("unknown")).isFalse();
    }
}
