package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.mail.TestimonialRequestEmailComposer;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A testimonial's link emailed to its recipient when it has an address, in the freelancer's language; never failing the request. */
class TestimonialRequestEmailsTest {

    private final ResendMailer mailer = mock(ResendMailer.class);
    private final TestimonialRequestEmailComposer composer = mock(TestimonialRequestEmailComposer.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final TestimonialRequestEmails emails = new TestimonialRequestEmails(mailer, composer, freelances, users);
    private final Instant expires = Instant.parse("2026-12-29T10:00:00Z");

    private TestimonialDtos.Link link(String recipientEmail) {
        return new TestimonialDtos.Link("tok", new TestimonialDtos.Testimonial(4L, 9L, "Jean Dupont", recipientEmail, TestimonialStatus.REQUESTED,
            expires, null, null, null, null, 0L));
    }

    private Freelance freelance() {
        Freelance freelance = new Freelance();
        freelance.setFirstName(" Alice ");
        freelance.setLastName("Martin");
        freelance.setEmail("alice@example.com");
        return freelance;
    }

    @Test
    void emailsTheLinkInTheFreelancersLanguage() throws InterruptedException {
        when(mailer.configured()).thenReturn(true);
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance()));
        User user = new User();
        user.setLanguagePreference("en");
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        Email email = mock(Email.class);
        when(composer.compose("Jean Dupont", "jean@client.example", "Alice Martin", DocumentLanguage.EN, "tok", expires, "testimonial-request-4"))
            .thenReturn(email);

        assertThat(emails.send(7L, link("jean@client.example")).emailed()).isTrue();
        verify(mailer).send(email);
    }

    @Test
    void leavesTheLinkToShareWhenNothingCanBeEmailed() throws InterruptedException {
        // No address, no mail relay, no workspace: the link is shown to copy, nothing sent.
        assertThat(emails.send(7L, link(null)).emailed()).isFalse();
        assertThat(emails.send(7L, link("jean@client.example")).emailed()).isFalse();
        when(mailer.configured()).thenReturn(true);
        when(freelances.findById(7L)).thenReturn(Optional.empty());
        assertThat(emails.send(7L, link("jean@client.example")).emailed()).isFalse();
        verify(mailer, never()).send(any());

        // The relay refusing it: said, the request still answered (in French without a preference).
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance()));
        when(users.findByEmail(any())).thenReturn(Optional.empty());
        when(composer.compose(any(), any(), any(), eq(DocumentLanguage.FR), any(), any(), any())).thenReturn(mock(Email.class));
        when(mailer.send(any())).thenThrow(new MailException("Resend answered 422"));
        assertThat(emails.send(7L, link("jean@client.example")).emailed()).isFalse();

        // Null keySuffix, blank freelance email, and InterruptedException handling
        Freelance noEmail = new Freelance();
        noEmail.setFirstName(" ");
        noEmail.setLastName("Martin");
        when(freelances.findById(8L)).thenReturn(Optional.of(noEmail));
        doThrow(new InterruptedException("stop")).when(mailer).send(any());
        assertThat(emails.send(8L, link("jean@client.example"), null).emailed()).isFalse();
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void notifiesFreelancerWhenTestimonialReceivedAndHandlesErrors() throws InterruptedException {
        TestimonialService.ReceivedNotice notice = new TestimonialService.ReceivedNotice(4L, 7L, "Jean", "CTO", "Super mission.");
        emails.notifyReceived(null);
        emails.notifyReceived(notice);
        verify(mailer, never()).send(any());

        when(mailer.configured()).thenReturn(true);
        when(freelances.findById(7L)).thenReturn(Optional.empty());
        emails.notifyReceived(notice);

        Freelance blankEmail = freelance();
        blankEmail.setEmail(" ");
        when(freelances.findById(7L)).thenReturn(Optional.of(blankEmail));
        emails.notifyReceived(notice);
        blankEmail.setEmail(null);
        emails.notifyReceived(notice);
        verify(mailer, never()).send(any());

        when(freelances.findById(7L)).thenReturn(Optional.of(freelance()));
        User user = new User();
        user.setLanguagePreference("en");
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        Email received = mock(Email.class);
        when(composer.received("alice@example.com", "Jean", "CTO", "Super mission.", DocumentLanguage.EN, "testimonial-received-4"))
            .thenReturn(received);
        emails.notifyReceived(notice);
        verify(mailer).send(received);

        doThrow(new MailException("down")).when(mailer).send(received);
        emails.notifyReceived(notice);
        doThrow(new InterruptedException("stop")).when(mailer).send(received);
        emails.notifyReceived(notice);
        assertThat(Thread.interrupted()).isTrue();
    }
}
