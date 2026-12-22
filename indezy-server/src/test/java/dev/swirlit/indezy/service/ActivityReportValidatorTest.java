package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.ActivityReportLinkDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.pdf.ActivityReportDocument;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** Who validates a mission's reports: chosen on sending, changed or forgotten, and what the emails of the validation say. */
class ActivityReportValidatorTest extends ActivityReportServiceTestSupport {

    private Contact contact(long id, Freelance owner, String email) {
        Contact contact = new Contact();
        contact.setId(id);
        contact.setFirstName("Jean");
        contact.setLastName("Dupont");
        contact.setEmail(email);
        contact.setFreelance(owner);
        when(contactRepository.findById(id)).thenReturn(Optional.of(contact));
        return contact;
    }

    @Test
    void submit_WithAContact_ShouldMakeThemTheMissionsValidator() {
        report(ActivityReportStatus.DRAFT);
        Contact jean = contact(12L, project.getFreelance(), "jean@capgemini.example");

        ActivityReportLinkDto link = service.submit(PROJECT_ID, NOVEMBER, 12L);

        assertThat(project.getActivityValidator()).isSameAs(jean);
        assertThat(link.getReport().getValidatorContactId()).isEqualTo(12L);
        assertThat(link.getReport().getValidatorContactName()).isEqualTo("Jean Dupont");
        assertThat(link.getEmailedTo()).isNull();
    }

    @Test
    void submit_WithAnotherWorkspacesContactOrOneWithoutEmail_ShouldBeRefusedAndKeepTheReport() {
        ActivityReport draft = report(ActivityReportStatus.DRAFT);
        Freelance someoneElse = new Freelance();
        someoneElse.setId(99L);
        contact(12L, someoneElse, "jean@capgemini.example");
        contact(13L, project.getFreelance(), " ");

        assertThatThrownBy(() -> service.submit(PROJECT_ID, NOVEMBER, 12L)).isInstanceOf(FieldRejectedException.class)
            .hasMessage("Choose one of your contacts to validate the reports");
        assertThatThrownBy(() -> service.submit(PROJECT_ID, NOVEMBER, 14L)).isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.submit(PROJECT_ID, NOVEMBER, 13L)).isInstanceOf(FieldRejectedException.class)
            .hasMessage("The contact has no email address to send the report to");
        assertThat(draft.getStatus()).isEqualTo(ActivityReportStatus.DRAFT);
        assertThat(project.getActivityValidator()).isNull();
    }

    @Test
    void setValidator_ShouldChooseThenForgetTheValidator_OnAMonthWithoutReportToo() {
        when(reportRepository.findByProjectIdAndReportYearAndReportMonth(PROJECT_ID, 2026, 11)).thenReturn(Optional.empty());
        contact(12L, project.getFreelance(), "jean@capgemini.example");
        Contact claire = contact(15L, project.getFreelance(), "claire@client.example");
        claire.setFirstName("Claire");
        claire.setLastName("Bernard");

        ActivityReportDto chosen = service.setValidator(PROJECT_ID, NOVEMBER, 12L, 15L);
        assertThat(chosen.getValidatorContactName()).isEqualTo("Jean Dupont");
        assertThat(chosen.getSecondaryValidatorContactId()).isEqualTo(15L);
        assertThat(chosen.getSecondaryValidatorContactName()).isEqualTo("Claire Bernard");
        assertThat(chosen.getId()).isNull();

        ActivityReportDto deduplicated = service.setValidator(PROJECT_ID, NOVEMBER, 12L, 12L);
        assertThat(deduplicated.getSecondaryValidatorContactId()).isNull();
        assertThat(project.getSecondaryActivityValidator()).isNull();

        ActivityReportDto forgotten = service.setValidator(PROJECT_ID, NOVEMBER, null);
        assertThat(forgotten.getValidatorContactId()).isNull();
        assertThat(forgotten.getSecondaryValidatorContactId()).isNull();
        assertThat(project.getActivityValidator()).isNull();
        assertThat(project.getSecondaryActivityValidator()).isNull();
    }

    @Test
    void linkNotices_ShouldReturnBothDistinctValidatorsWithSingleRenderedPdf() {
        project.setMiddleman(esn);
        project.getFreelance().setEmail("zoe@martin.example");
        ActivityReport submitted = report(ActivityReportStatus.SUBMITTED);
        submitted.setDays(List.of(new ActivityDay(LocalDate.of(2026, 11, 2), ActivityDayType.WORKED, false)));
        when(pdfRenderer.render(any(ActivityReportDocument.class))).thenReturn(new byte[] {1, 2});
        Contact jean = contact(12L, project.getFreelance(), "jean@capgemini.example");
        Contact claire = contact(15L, project.getFreelance(), "claire@client.example");
        claire.setFirstName("Claire");
        claire.setLastName("Bernard");
        project.setActivityValidator(jean);
        project.setSecondaryActivityValidator(claire);

        List<ActivityReportService.LinkNotice> notices = service.linkNotices(PROJECT_ID, NOVEMBER);
        assertThat(notices).hasSize(2);
        assertThat(notices.get(0).contactEmail()).isEqualTo("jean@capgemini.example");
        assertThat(notices.get(1).contactEmail()).isEqualTo("claire@client.example");
        assertThat(notices.get(1).contactFirstName()).isEqualTo("Claire");
    }

    @Test
    void linkNotice_ShouldNameTheValidatorTheEsnAndTheMonthWithThePdf() {
        project.setMiddleman(esn);
        project.getFreelance().setEmail("zoe@martin.example");
        ActivityReport submitted = report(ActivityReportStatus.SUBMITTED);
        submitted.setDays(List.of(new ActivityDay(LocalDate.of(2026, 11, 2), ActivityDayType.WORKED, false)));
        when(pdfRenderer.render(any(ActivityReportDocument.class))).thenReturn(new byte[] {1, 2});
        assertThat(service.linkNotice(PROJECT_ID, NOVEMBER)).isEmpty();
        project.setActivityValidator(contact(12L, project.getFreelance(), " jean@capgemini.example "));

        ActivityReportService.LinkNotice notice = service.linkNotice(PROJECT_ID, NOVEMBER).orElseThrow();

        assertThat(notice.contactFirstName()).isEqualTo("Jean");
        assertThat(notice.contactEmail()).isEqualTo("jean@capgemini.example");
        assertThat(notice.consultantName()).isEqualTo("Zoé Martin");
        assertThat(notice.consultantEmail()).isEqualTo("zoe@martin.example");
        assertThat(notice.companyName()).isEqualTo("Capgemini");
        assertThat(notice.workedDays()).isEqualTo(1);
        assertThat(notice.pdf().content()).containsExactly(1, 2);
    }

    @Test
    void decisionNotice_ShouldTellTheAnswerOnceGiven() {
        project.getFreelance().setEmail("zoe@martin.example");
        ActivityReport submitted = submittedWithToken("valid-token", NOW.plusSeconds(60));
        assertThat(service.decisionNotice("valid-token")).isEmpty();

        service.decide("valid-token", decision(false, "Jean Dupont", "Le 11 est férié"));
        ActivityReportService.DecisionNotice notice = service.decisionNotice("valid-token").orElseThrow();

        assertThat(submitted.getStatus()).isEqualTo(ActivityReportStatus.REJECTED);
        assertThat(notice.approved()).isFalse();
        assertThat(notice.freelancerEmail()).isEqualTo("zoe@martin.example");
        assertThat(notice.companyName()).isEqualTo("Société Générale");
        assertThat(notice.validatorName()).isEqualTo("Jean Dupont");
        assertThat(notice.comment()).isEqualTo("Le 11 est férié");
        assertThat(notice.month()).isEqualTo(NOVEMBER);
    }
}
