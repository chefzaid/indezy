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
import java.util.List;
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
    private final LinkNotice notice = new LinkNotice("Jean", "Jean Dupont", "jean@capgemini.example", "Zoé Martin", "zoe@martin.example",
        "Développeur", "Capgemini", NOVEMBER, 20, new PdfFile("CRA.pdf", new byte[0]), null);

    private ActivityReportLinkDto link() {
        ActivityReportDto report = new ActivityReportDto();
        report.setId(40L);
        report.setValidatorContactName("Jean Dupont");
        return new ActivityReportLinkDto("tok", expires, report);
    }

    @Test
    void sendLink_ShouldEmailTheValidatorInTheFreelancersLanguageAndSaySo() throws InterruptedException {
        when(mailer.configured()).thenReturn(true);
        when(reports.linkNotices(7L, NOVEMBER)).thenReturn(List.of(notice));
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
    void sendLink_ShouldEmailBothDesignatedValidatorsWhenTwoAreSet() throws InterruptedException {
        when(mailer.configured()).thenReturn(true);
        LinkNotice second = new LinkNotice("Claire", "Claire Bernard", "claire@client.example", "Zoé Martin", "zoe@martin.example", "Développeur",
            "Capgemini", NOVEMBER, 20, new PdfFile("CRA.pdf", new byte[0]), null);
        when(reports.linkNotices(7L, NOVEMBER)).thenReturn(List.of(notice, second));
        when(users.findByEmail("zoe@martin.example")).thenReturn(Optional.empty());
        Email firstEmail = mock(Email.class);
        Email secondEmail = mock(Email.class);
        when(composer.validationRequest(notice, DocumentLanguage.FR, "tok", expires, "activity-report-link-40-" + expires.toEpochMilli()))
            .thenReturn(firstEmail);
        when(composer.validationRequest(second, DocumentLanguage.FR, "tok", expires, "activity-report-link-40-" + expires.toEpochMilli() + "-2"))
            .thenReturn(secondEmail);
        ActivityReportLinkDto dto = link();
        dto.getReport().setSecondaryValidatorContactName("Claire Bernard");

        assertThat(emails.sendLink(7L, NOVEMBER, dto).getEmailedTo()).isEqualTo("Jean Dupont, Claire Bernard");
        verify(mailer).send(firstEmail);
        verify(mailer).send(secondEmail);
    }

    @Test
    void sendLink_ShouldUseTemplateLanguageAndNoticeFullNameWhenPrimaryEmailIsBlank() throws InterruptedException {
        when(mailer.configured()).thenReturn(true);
        LinkNotice secondaryOnly = new LinkNotice("Claire", "Claire Bernard", "claire@client.example", "Zoé Martin", "zoe@martin.example",
            "Développeur", "Capgemini", NOVEMBER, 20, new PdfFile("CRA-2026-11-developpeur.pdf", new byte[0]), DocumentLanguage.EN);
        when(reports.linkNotices(7L, NOVEMBER)).thenReturn(List.of(secondaryOnly));
        Email secondEmail = mock(Email.class);
        when(composer.validationRequest(secondaryOnly, DocumentLanguage.EN, "tok", expires, "activity-report-link-40-" + expires.toEpochMilli()))
            .thenReturn(secondEmail);
        ActivityReportLinkDto dto = link();
        dto.getReport().setValidatorContactName("Jean Dupont");
        dto.getReport().setSecondaryValidatorContactName("Claire Bernard");

        assertThat(emails.sendLink(7L, NOVEMBER, dto).getEmailedTo()).isEqualTo("Claire Bernard");
        verify(mailer).send(secondEmail);
    }

    @Test
    void sendLink_ShouldLeaveTheLinkToPassOnWhenNothingCanBeEmailed() throws InterruptedException {
        // No mail relay, then no validator: nothing sent.
        assertThat(emails.sendLink(7L, NOVEMBER, link()).getEmailedTo()).isNull();
        when(mailer.configured()).thenReturn(true);
        when(reports.linkNotices(7L, NOVEMBER)).thenReturn(List.of());
        assertThat(emails.sendLink(7L, NOVEMBER, link()).getEmailedTo()).isNull();
        verify(mailer, never()).send(any());

        // The relay refusing it: the link is still answered, in French without a preference.
        when(reports.linkNotices(7L, NOVEMBER)).thenReturn(List.of(notice));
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

    @Test
    void sendLink_ShouldFallBackThroughRecipientLabelHierarchyAndHandleNullValidatorNames() throws InterruptedException {
        when(mailer.configured()).thenReturn(true);
        LinkNotice blankFull = new LinkNotice("Marc", "  ", "marc@client.example", "Zoé", null,
            "Dev", "Client", NOVEMBER, 20, new PdfFile("CRA.pdf", new byte[0]), DocumentLanguage.FR);
        LinkNotice blankFirst = new LinkNotice("  ", null, "solo@client.example", "Zoé", null,
            "Dev", "Client", NOVEMBER, 20, new PdfFile("CRA.pdf", new byte[0]), DocumentLanguage.FR);
        LinkNotice nullFirst = new LinkNotice(null, null, "third@client.example", "Zoé", null,
            "Dev", "Client", NOVEMBER, 20, new PdfFile("CRA.pdf", new byte[0]), DocumentLanguage.FR);
        when(reports.linkNotices(7L, NOVEMBER)).thenReturn(List.of(blankFull, blankFirst, nullFirst));
        when(composer.validationRequest(any(), any(), any(), any(), any())).thenReturn(mock(Email.class));

        ActivityReportDto report = new ActivityReportDto();
        report.setId(41L);
        report.setValidatorContactName(null);
        report.setSecondaryValidatorContactName("  ");
        ActivityReportLinkDto dto = new ActivityReportLinkDto("tok", expires, report);
        assertThat(emails.sendLink(7L, NOVEMBER, dto).getEmailedTo()).isEqualTo("Marc, solo@client.example, third@client.example");

        // When validatorContactName is set and notice.contactFullName is blank, uses validatorContactName
        report.setValidatorContactName("Named Validator");
        when(reports.linkNotices(7L, NOVEMBER)).thenReturn(List.of(blankFull));
        assertThat(emails.sendLink(7L, NOVEMBER, new ActivityReportLinkDto("tok", expires, report)).getEmailedTo())
            .isEqualTo("Named Validator");
    }
}
