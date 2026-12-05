package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.ActivityReportLinkDto;
import dev.swirlit.indezy.mail.ActivityReportEmailComposer;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.ActivityReportService.DecisionNotice;
import dev.swirlit.indezy.service.ActivityReportService.LinkNotice;
import dev.swirlit.indezy.service.ActivityReportService.PdfFile;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.YearMonth;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The validation's emails go once the change is saved, in the freelancer's language, and never fail the change. */
class ActivityReportEmailsTest {

    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);

    private final ResendMailer mailer = mock(ResendMailer.class);
    private final ActivityReportEmailComposer composer = mock(ActivityReportEmailComposer.class);
    private final ActivityReportService reports = mock(ActivityReportService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ActivityReportEmails emails = new ActivityReportEmails(mailer, composer, reports, users);
    private final Instant expires = Instant.parse("2026-12-03T10:00:00Z");
    private final LinkNotice notice = new LinkNotice("Jean", "jean@capgemini.example", "Zoé Martin", "zoe@martin.example", "Développeur",
        "Capgemini", NOVEMBER, 20, new PdfFile("CRA.pdf", new byte[0]));

    private ActivityReportLinkDto link() {
        ActivityReportDto report = new ActivityReportDto();
        report.setId(40L);
        report.setValidatorContactName("Jean Dupont");
        return new ActivityReportLinkDto("tok", expires, report);
    }

    @Test
    void sendLink_ShouldEmailTheValidatorInTheFreelancersLanguageAndSaySo() throws InterruptedException {
        when(mailer.configured()).thenReturn(true);
        when(reports.linkNotice(7L, NOVEMBER)).thenReturn(Optional.of(notice));
        User user = new User();
        user.setLanguagePreference("en");
        when(users.findByEmail("zoe@martin.example")).thenReturn(Optional.of(user));
        Email email = mock(Email.class);
        when(composer.validationRequest(notice, DocumentLanguage.EN, "tok", expires, "activity-report-link-40-" + expires.toEpochMilli()))
            .thenReturn(email);

        assertThat(emails.sendLink(7L, NOVEMBER, link()).getEmailedTo()).isEqualTo("Jean Dupont");
        verify(mailer).send(email);
    }

    @Test
    void sendLink_ShouldLeaveTheLinkToPassOnWhenNothingCanBeEmailed() throws InterruptedException {
        // No mail relay, then no validator: nothing sent.
        assertThat(emails.sendLink(7L, NOVEMBER, link()).getEmailedTo()).isNull();
        when(mailer.configured()).thenReturn(true);
        when(reports.linkNotice(7L, NOVEMBER)).thenReturn(Optional.empty());
        assertThat(emails.sendLink(7L, NOVEMBER, link()).getEmailedTo()).isNull();
        verify(mailer, never()).send(any());

        // The relay refusing it: the link is still answered, in French without a preference.
        when(reports.linkNotice(7L, NOVEMBER)).thenReturn(Optional.of(notice));
        when(users.findByEmail(any())).thenReturn(Optional.empty());
        when(composer.validationRequest(eq(notice), eq(DocumentLanguage.FR), any(), any(), any())).thenReturn(mock(Email.class));
        when(mailer.send(any())).thenThrow(new MailException("Resend answered 422"));
        assertThat(emails.sendLink(7L, NOVEMBER, link()).getEmailedTo()).isNull();
    }

    @Test
    void sendDecision_ShouldTellTheFreelancerOnce() throws InterruptedException {
        DecisionNotice decision = new DecisionNotice("zoe@martin.example", "Développeur", "Capgemini", NOVEMBER, true, "Jean Dupont", null);
        emails.sendDecision("tok");
        when(mailer.configured()).thenReturn(true);
        when(reports.decisionNotice("tok")).thenReturn(Optional.of(new DecisionNotice(null, "Développeur", "Capgemini", NOVEMBER, true,
            "Jean Dupont", null)));
        emails.sendDecision("tok");
        verify(mailer, never()).send(any());

        when(reports.decisionNotice("tok")).thenReturn(Optional.of(decision));
        Email email = mock(Email.class);
        when(composer.decision(eq(decision), eq(DocumentLanguage.FR), any())).thenReturn(email);
        emails.sendDecision("tok");
        verify(mailer).send(email);
    }
}
