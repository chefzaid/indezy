package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ActivityDayDto;
import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.ActivityReportLinkDto;
import dev.swirlit.indezy.dto.PublicHolidayDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.ActivityDayPeriod;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.PublicHoliday;
import dev.swirlit.indezy.pdf.ActivityReportDocument;
import dev.swirlit.indezy.util.Tokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Recording, saving, submitting, renewing and reopening a mission's monthly activity reports. */
class ActivityReportServiceTest extends ActivityReportServiceTestSupport {

    @Test
    void company_ShouldBeTheInvoicesSellerWithTheFreelancersEmailAndPhone() {
        Freelance freelance = new Freelance();
        freelance.setFirstName("Zoé");
        freelance.setLastName("Lefèvre");
        freelance.setEmail(" zoe@lefevre.example ");
        freelance.setPhone("06 12 34 56 78");
        BillingIdentity billing = new BillingIdentity();
        billing.setLegalName("Lefèvre Conseil");
        billing.setSiret("12345678900012");
        billing.setLogoId(7L);
        freelance.setBilling(billing);

        ActivityReportDocument.Company company = ActivityReportService.company(freelance, DocumentLanguage.FR);

        assertThat(company.name()).isEqualTo("Lefèvre Conseil");
        assertThat(company.legalLines()).containsExactly("SIRET : 12345678900012");
        assertThat(company.logoId()).isEqualTo(7L);
        assertThat(company.contact()).isEqualTo("zoe@lefevre.example · 06 12 34 56 78");

        freelance.setBilling(null);
        freelance.setEmail(null);
        freelance.setPhone(" ");
        ActivityReportDocument.Company unset = ActivityReportService.company(freelance, DocumentLanguage.EN);
        assertThat(unset.name()).isEqualTo("Zoé Lefèvre");
        assertThat(unset.legalLines()).isEmpty();
        assertThat(unset.contact()).isNull();
    }

    @Test
    void getReport_WithoutSavedReport_ShouldAnswerTheMonthsCalendarAsAnEmptyDraft() {
        when(reportRepository.findByProjectIdAndReportYearAndReportMonth(PROJECT_ID, 2026, 11)).thenReturn(Optional.empty());

        ActivityReportDto report = service.getReport(PROJECT_ID, NOVEMBER);

        assertThat(report.getId()).isNull();
        assertThat(report.getProjectId()).isEqualTo(PROJECT_ID);
        assertThat(report.getStatus()).isEqualTo(ActivityReportStatus.DRAFT);
        assertThat(report.getDays()).isEmpty();
        assertThat(report.getPublicHolidays()).containsExactly(
            new PublicHolidayDto(LocalDate.of(2026, 11, 1), PublicHoliday.ALL_SAINTS),
            new PublicHolidayDto(LocalDate.of(2026, 11, 11), PublicHoliday.ARMISTICE));
        assertThat(report.getBusinessDays()).isEqualTo(20);
        assertThat(report.getMissionStart()).isEqualTo(LocalDate.of(2026, 9, 1));
        assertThat(report.getMissionEnd()).isEqualTo(LocalDate.of(2027, 2, 28));
        assertThat(report.getDailyRate()).isEqualTo(600);
        assertThat(report.getAmount()).isZero();
    }

    @Test
    void getReport_WithoutDurationOrRate_ShouldLeaveMissionEndAndAmountUnknown() {
        project.setDurationInMonths(null);
        project.setDailyRate(null);
        when(reportRepository.findByProjectIdAndReportYearAndReportMonth(PROJECT_ID, 2026, 11)).thenReturn(Optional.empty());

        ActivityReportDto report = service.getReport(PROJECT_ID, NOVEMBER);

        assertThat(report.getMissionEnd()).isNull();
        assertThat(report.getAmount()).isNull();
    }

    @Test
    void getReport_ForAnUnknownProject_ShouldBeNotFound() {
        when(projectRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getReport(99L, NOVEMBER)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void saveReport_TwoHalvesOfADay_ShouldKeepAMorningAndAnAfternoonOfTheirOwnKinds() {
        when(reportRepository.findByProjectIdAndReportYearAndReportMonth(PROJECT_ID, 2026, 11)).thenReturn(Optional.empty());
        ActivityDayDto afternoon = day(2, ActivityDayType.ABSENCE, true);
        afternoon.setPeriod(ActivityDayPeriod.AFTERNOON);

        // The afternoon sent first, the other half without its half: it takes the morning.
        ActivityReportDto saved = service.saveReport(PROJECT_ID, NOVEMBER, request(null,
            afternoon, day(2, ActivityDayType.ONSITE, true), day(3, ActivityDayType.REMOTE, true), day(3, ActivityDayType.ONSITE, true)));

        assertThat(saved.getDays()).extracting(ActivityDayDto::getDate, ActivityDayDto::getType, ActivityDayDto::getPeriod).containsExactly(
            tuple(NOVEMBER.atDay(2), ActivityDayType.ONSITE, ActivityDayPeriod.MORNING),
            tuple(NOVEMBER.atDay(2), ActivityDayType.ABSENCE, ActivityDayPeriod.AFTERNOON),
            tuple(NOVEMBER.atDay(3), ActivityDayType.REMOTE, ActivityDayPeriod.MORNING),
            tuple(NOVEMBER.atDay(3), ActivityDayType.ONSITE, ActivityDayPeriod.AFTERNOON));
        assertThat(saved.getWorkedDays()).isEqualTo(1.5);
        assertThat(saved.getOnsiteDays()).isEqualTo(1);
        assertThat(saved.getRemoteDays()).isEqualTo(0.5);
        assertThat(saved.getAbsenceDays()).isEqualTo(0.5);
    }

    @Test
    void saveReport_ADayHoldingMoreThanItsTwoHalves_ShouldBeRefused() {
        ActivityDayDto morning = day(2, ActivityDayType.ONSITE, true);
        morning.setPeriod(ActivityDayPeriod.MORNING);
        ActivityDayDto otherMorning = day(2, ActivityDayType.REMOTE, true);
        otherMorning.setPeriod(ActivityDayPeriod.MORNING);

        for (ActivityDayDto[] days : List.of(
            new ActivityDayDto[] {day(2, ActivityDayType.ONSITE, false), day(2, ActivityDayType.ABSENCE, true)},
            new ActivityDayDto[] {day(2, ActivityDayType.ONSITE, false), day(2, ActivityDayType.REMOTE, false)},
            new ActivityDayDto[] {morning, otherMorning},
            new ActivityDayDto[] {day(2, ActivityDayType.ONSITE, true), day(2, ActivityDayType.REMOTE, true), day(2, ActivityDayType.ABSENCE, true)})) {
            assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, request(null, days)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(ErrorMessages.ACTIVITY_REPORT_DUPLICATE_DAY);
        }
        verify(reportRepository, never()).save(any());
    }

    @Test
    void saveReport_DaysWorkedWithoutSayingWhere_ShouldCountAsWorkedInNeitherPlace() {
        when(reportRepository.findByProjectIdAndReportYearAndReportMonth(PROJECT_ID, 2026, 11)).thenReturn(Optional.empty());

        ActivityReportDto saved = service.saveReport(PROJECT_ID, NOVEMBER, request(null,
            day(2, ActivityDayType.WORKED, false), day(3, ActivityDayType.WORKED, true), day(4, ActivityDayType.REMOTE, false)));

        assertThat(saved.getDays()).extracting(ActivityDayDto::getType)
            .containsExactly(ActivityDayType.WORKED, ActivityDayType.WORKED, ActivityDayType.REMOTE);
        assertThat(saved.getWorkedDays()).isEqualTo(2.5);
        assertThat(saved.getOnsiteDays()).isZero();
        assertThat(saved.getRemoteDays()).isEqualTo(1);
        assertThat(saved.getAmount()).isEqualTo(1500);
    }

    @Test
    void saveReport_ShouldCreateTheReportWithSortedDaysTotalsAndAmount() {
        when(reportRepository.findByProjectIdAndReportYearAndReportMonth(PROJECT_ID, 2026, 11)).thenReturn(Optional.empty());

        ActivityReportDto saved = service.saveReport(PROJECT_ID, NOVEMBER, request("  Formation le 4  ",
            day(4, ActivityDayType.REMOTE, true), day(2, ActivityDayType.ONSITE, false),
            day(3, ActivityDayType.ONSITE, false), day(5, ActivityDayType.ABSENCE, false)));

        assertThat(saved.getId()).isEqualTo(40L);
        assertThat(saved.getDays()).extracting(ActivityDayDto::getDate).containsExactly(
            LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 3), LocalDate.of(2026, 11, 4), LocalDate.of(2026, 11, 5));
        assertThat(saved.getWorkedDays()).isEqualTo(2.5);
        assertThat(saved.getOnsiteDays()).isEqualTo(2);
        assertThat(saved.getRemoteDays()).isEqualTo(0.5);
        assertThat(saved.getAbsenceDays()).isEqualTo(1);
        assertThat(saved.getAmount()).isEqualTo(1500);
        assertThat(saved.getComment()).isEqualTo("Formation le 4");
        ArgumentCaptor<ActivityReport> captor = ArgumentCaptor.forClass(ActivityReport.class);
        verify(reportRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getProject()).isSameAs(project);
        assertThat(captor.getValue().getPeriod()).isEqualTo(NOVEMBER);
    }

    @Test
    void saveReport_WithoutHalfDayFlag_ShouldCountAFullDay() {
        report(ActivityReportStatus.DRAFT);

        ActivityReportDto saved = service.saveReport(PROJECT_ID, NOVEMBER,
            request(null, new ActivityDayDto(NOVEMBER.atDay(2), ActivityDayType.ONSITE, null)));

        assertThat(saved.getWorkedDays()).isEqualTo(1);
        assertThat(saved.getDays()).extracting(ActivityDayDto::getHalfDay).containsExactly(false);
    }

    @Test
    void saveReport_WithABlankComment_ShouldClearIt() {
        ActivityReport existing = report(ActivityReportStatus.DRAFT);
        existing.setComment("Old");

        ActivityReportDto saved = service.saveReport(PROJECT_ID, NOVEMBER, request("   "));

        assertThat(saved.getComment()).isNull();
        assertThat(saved.getDays()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = ProjectStatus.class, names = "WON", mode = EnumSource.Mode.EXCLUDE)
    void saveReport_ForAnOpportunityNotYetAccepted_ShouldBeRefused(ProjectStatus status) {
        project.setStatus(status);
        when(reportRepository.findByProjectIdAndReportYearAndReportMonth(PROJECT_ID, 2026, 11)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, request(null)))
            .isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("accepted mission");
        verify(reportRepository, never()).save(any());
    }

    @Test
    void saveReport_OnAnExistingReport_ShouldStillWorkWhenTheMissionLeftTheAcceptedStage() {
        report(ActivityReportStatus.DRAFT);
        project.setStatus(ProjectStatus.LOST);

        assertThat(service.saveReport(PROJECT_ID, NOVEMBER, request(null, day(2, ActivityDayType.ONSITE, false))).getWorkedDays())
            .isEqualTo(1);
    }

    @Test
    void saveReport_WithADayOfAnotherMonth_ShouldBeRejected() {
        report(ActivityReportStatus.DRAFT);
        ActivityDayDto october = new ActivityDayDto(LocalDate.of(2026, 10, 31), ActivityDayType.ONSITE, false);

        assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, request(null, october)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("month");
    }

    @ParameterizedTest
    @EnumSource(value = ActivityReportStatus.class, names = {"SUBMITTED", "VALIDATED"})
    void saveReport_WhenSubmittedOrValidated_ShouldBeLocked(ActivityReportStatus status) {
        report(status);

        assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, request(null)))
            .isInstanceOf(InvalidStateException.class);
        verify(reportRepository, never()).save(any());
    }

    @Test
    void saveReport_AfterARejection_ShouldKeepTheReasonUntilTheNextSubmission() {
        ActivityReport rejected = report(ActivityReportStatus.REJECTED);
        rejected.setValidatorName("Jean Dupont");
        rejected.setDecisionComment("Le 11 est férié");

        ActivityReportDto saved = service.saveReport(PROJECT_ID, NOVEMBER, request(null, day(12, ActivityDayType.ONSITE, false)));

        assertThat(saved.getStatus()).isEqualTo(ActivityReportStatus.REJECTED);
        assertThat(saved.getDecisionComment()).isEqualTo("Le 11 est férié");
    }

    @Test
    void submit_ShouldLockTheReportAndIssueALinkWhoseTokenIsStoredOnlyAsAHash() {
        ActivityReport rejected = report(ActivityReportStatus.REJECTED);
        rejected.setValidatorName("Jean Dupont");
        rejected.setDecidedAt(NOW.minusSeconds(3600));
        rejected.setDecisionComment("Le 11 est férié");

        ActivityReportLinkDto link = service.submit(PROJECT_ID, NOVEMBER);

        assertThat(link.getToken()).hasSize(43).matches("[A-Za-z0-9_-]+");
        assertThat(link.getExpiresAt()).isEqualTo(NOW.plus(ActivityReportService.LINK_VALIDITY));
        assertThat(rejected.getValidationTokenHash()).isEqualTo(Tokens.sha256Hex(link.getToken()))
            .isNotEqualTo(link.getToken()).hasSize(64);
        assertThat(rejected.getStatus()).isEqualTo(ActivityReportStatus.SUBMITTED);
        assertThat(rejected.getSubmittedAt()).isEqualTo(NOW);
        assertThat(rejected.getValidatorName()).isNull();
        assertThat(rejected.getDecisionComment()).isNull();
        assertThat(link.getReport().getStatus()).isEqualTo(ActivityReportStatus.SUBMITTED);
        assertThat(link.getReport().getLinkExpiresAt()).isEqualTo(link.getExpiresAt());
    }

    @Test
    void submit_WithoutSavedReport_ShouldBeNotFound() {
        when(reportRepository.findByProjectIdAndReportYearAndReportMonth(PROJECT_ID, 2026, 11)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.submit(PROJECT_ID, NOVEMBER))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessage("No activity report for project 7 in 2026-11");
    }

    @Test
    void submit_WhenAlreadySubmitted_ShouldBeRefused() {
        report(ActivityReportStatus.SUBMITTED);

        assertThatThrownBy(() -> service.submit(PROJECT_ID, NOVEMBER)).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void renewLink_ShouldReplaceTheTokenOfASubmittedReport() {
        ActivityReport submitted = report(ActivityReportStatus.SUBMITTED);
        submitted.setValidationTokenHash(Tokens.sha256Hex("old-token"));

        ActivityReportLinkDto link = service.renewLink(PROJECT_ID, NOVEMBER);

        assertThat(submitted.getValidationTokenHash()).isEqualTo(Tokens.sha256Hex(link.getToken()))
            .isNotEqualTo(Tokens.sha256Hex("old-token"));
        assertThat(submitted.getStatus()).isEqualTo(ActivityReportStatus.SUBMITTED);
    }

    @ParameterizedTest
    @EnumSource(value = ActivityReportStatus.class, names = "SUBMITTED", mode = EnumSource.Mode.EXCLUDE)
    void renewLink_WhenNotWaitingForValidation_ShouldBeRefused(ActivityReportStatus status) {
        report(status);

        assertThatThrownBy(() -> service.renewLink(PROJECT_ID, NOVEMBER)).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void reopen_ShouldRevokeTheLinkAndForgetTheDecision() {
        ActivityReport validated = report(ActivityReportStatus.VALIDATED);
        validated.setSubmittedAt(NOW);
        validated.setValidationTokenHash(Tokens.sha256Hex("token"));
        validated.setValidationExpiresAt(NOW.plusSeconds(60));
        validated.setValidatorName("Jean Dupont");
        validated.setDecidedAt(NOW);

        ActivityReportDto reopened = service.reopen(PROJECT_ID, NOVEMBER);

        assertThat(reopened.getStatus()).isEqualTo(ActivityReportStatus.DRAFT);
        assertThat(reopened.getLinkExpiresAt()).isNull();
        assertThat(reopened.getValidatorName()).isNull();
        assertThat(reopened.getSubmittedAt()).isNull();
        assertThat(validated.getValidationTokenHash()).isNull();
        assertThat(validated.getDecidedAt()).isNull();
    }

    @Test
    void getReports_AndExport_ShouldMapEverySavedReport() {
        ActivityReport report = new ActivityReport();
        report.setId(3L);
        report.setProject(project);
        report.setReportYear(2026);
        report.setReportMonth(10);
        when(reportRepository.findByProjectIdOrderByReportYearDescReportMonthDesc(PROJECT_ID)).thenReturn(List.of(report));
        when(reportRepository.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(report));

        assertThat(service.getReports(PROJECT_ID)).extracting(ActivityReportDto::getId).containsExactly(3L);
        assertThat(service.findByFreelanceId(1L)).extracting(ActivityReportDto::getMonth).containsExactly(10);
    }

    @Test
    void coversInvoicedGuardsPushNotificationsOwnerActiveMissionLogAndSecondaryValidatorNotices() {
        // 1. Invoiced report blocks saveReport and reopen, and exposes invoiceId/invoiceNumber in DTOs
        ActivityReport draft = report(ActivityReportStatus.DRAFT);
        dev.swirlit.indezy.repository.InvoiceRepository invRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        service.setInvoiceRepository(invRepo);
        when(invRepo.existsByActivityReportIdAndStatusNot(draft.getId(), dev.swirlit.indezy.model.enums.InvoiceStatus.CREDITED))
            .thenReturn(true);
        assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, request(null)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("invoiced");
        assertThatThrownBy(() -> service.reopen(PROJECT_ID, NOVEMBER))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("invoiced");

        dev.swirlit.indezy.model.Invoice linked = new dev.swirlit.indezy.model.Invoice();
        linked.setId(55L);
        linked.setActivityReportId(draft.getId());
        linked.setNumber("F2026-0055");
        when(invRepo.findByActivityReportIdInAndStatusNot(List.of(draft.getId()), dev.swirlit.indezy.model.enums.InvoiceStatus.CREDITED))
            .thenReturn(List.of(linked));
        when(reportRepository.findByProjectIdOrderByReportYearDescReportMonthDesc(PROJECT_ID)).thenReturn(List.of(draft));
        assertThat(service.getReports(PROJECT_ID).getFirst().getInvoiceNumber()).isEqualTo("F2026-0055");

        // 2. renderPdf with missionLogService bullets + PdfFile value semantics
        MissionLogService logService = org.mockito.Mockito.mock(MissionLogService.class);
        service.setMissionLogService(logService);
        when(logService.monthlyCraBullets(PROJECT_ID, NOVEMBER)).thenReturn(List.of("Delivered v2 API"));
        when(pdfRenderer.render(any(), any())).thenReturn(new byte[] {1, 2, 3});
        ActivityReportService.PdfFile withLog = service.renderPdf(PROJECT_ID, NOVEMBER, true);
        assertThat(withLog).isEqualTo(new ActivityReportService.PdfFile(withLog.fileName(), new byte[] {1, 2, 3}));
        assertThat(withLog.hashCode()).isEqualTo(new ActivityReportService.PdfFile(withLog.fileName(), new byte[] {1, 2, 3}).hashCode());
        assertThat(withLog.toString()).contains("bytes=3");

        // 3. ownerActive filter, push notifications on decide, and otherValidatorEmails with 2 validators
        dev.swirlit.indezy.repository.UserRepository userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        dev.swirlit.indezy.push.PushService push = org.mockito.Mockito.mock(dev.swirlit.indezy.push.PushService.class);
        service.setUsers(userRepo);
        service.setPushService(push);
        project.getFreelance().setEmail("zoe@martin.example");
        dev.swirlit.indezy.model.User owner = new dev.swirlit.indezy.model.User();
        owner.setId(9L);
        owner.setDisabledAt(java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        when(userRepo.findByEmail("zoe@martin.example")).thenReturn(Optional.of(owner));
        submittedWithToken("tok-1", NOW.plusSeconds(60));
        assertThatThrownBy(() -> service.getPublicReport("tok-1")).isInstanceOf(ResourceNotFoundException.class);

        owner.setDisabledAt(null);
        dev.swirlit.indezy.model.Contact c1 = new dev.swirlit.indezy.model.Contact();
        c1.setId(21L);
        c1.setFirstName("Jean");
        c1.setLastName("Dupont");
        c1.setEmail("jean@client.example");
        dev.swirlit.indezy.model.Contact c2 = new dev.swirlit.indezy.model.Contact();
        c2.setId(22L);
        c2.setFirstName("Claire");
        c2.setLastName("Bernard");
        c2.setEmail("claire@client.example");
        project.setActivityValidator(c1);
        project.setSecondaryActivityValidator(c2);

        service.decide("tok-1", decision(true, "Jean Dupont", null));
        verify(push).notify(any(), org.mockito.Mockito.eq(List.of(9L)), any(), any());
        assertThat(service.decisionNotice("tok-1").orElseThrow().otherValidatorEmails())
            .containsExactly("claire@client.example");

        // 4. Regression: ESN-only mission (client == null) does not NPE on public view, PDF render, linkNotices, or decisionNotice
        dev.swirlit.indezy.model.Client esn = new dev.swirlit.indezy.model.Client();
        esn.setCompanyName("ESN Partner");
        project.setClient(null);
        project.setMiddleman(esn);
        when(pdfRenderer.render(any())).thenReturn(new byte[] {7, 8});
        assertThat(service.getPublicReport("tok-1").getClientName()).isNull();
        assertThat(service.getPublicReport("tok-1").getMiddlemanName()).isEqualTo("ESN Partner");
        assertThat(service.renderPublicPdf("tok-1").content()).containsExactly(7, 8);
        assertThat(service.linkNotices(PROJECT_ID, NOVEMBER)).hasSize(2)
            .allSatisfy(n -> assertThat(n.companyName()).isEqualTo("ESN Partner"));
        assertThat(service.decisionNotice("tok-1").orElseThrow().companyName()).isEqualTo("ESN Partner");

        // 5. setValidator(null) clears both validators; linkNotices deduplicates duplicate emails; decisionNotice empty on SUBMITTED
        c2.setEmail("JEAN@client.example");
        assertThat(service.linkNotices(PROJECT_ID, NOVEMBER)).hasSize(1);
        service.setValidator(PROJECT_ID, NOVEMBER, null);
        assertThat(project.getActivityValidator()).isNull();
        assertThat(project.getSecondaryActivityValidator()).isNull();
        assertThat(service.linkNotices(PROJECT_ID, NOVEMBER)).isEmpty();
        submittedWithToken("tok-sub", NOW.plusSeconds(60));
        assertThat(service.decisionNotice("tok-sub")).isEmpty();
    }

    @Test
    void rejectionPushSecondaryValidatorAndLongRoleFileName() {
        dev.swirlit.indezy.repository.UserRepository userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        dev.swirlit.indezy.push.PushService push = org.mockito.Mockito.mock(dev.swirlit.indezy.push.PushService.class);
        service.setUsers(userRepo);
        service.setPushService(push);
        project.getFreelance().setEmail("zoe@martin.example");
        dev.swirlit.indezy.model.User owner = new dev.swirlit.indezy.model.User();
        owner.setId(9L);
        when(userRepo.findByEmail("zoe@martin.example")).thenReturn(Optional.of(owner));

        dev.swirlit.indezy.model.Contact c1 = new dev.swirlit.indezy.model.Contact();
        c1.setId(21L);
        c1.setFreelance(project.getFreelance());
        c1.setFirstName("Jean");
        c1.setEmail("jean@client.example");
        dev.swirlit.indezy.model.Contact c2 = new dev.swirlit.indezy.model.Contact();
        c2.setId(22L);
        c2.setFreelance(project.getFreelance());
        c2.setFirstName("Claire");
        c2.setEmail("claire@client.example");
        project.setRole("Architecte Cloud Senior Plateforme Kubernetes Multi-Region");
        project.setActivityValidator(c1);
        when(contactRepository.findById(21L)).thenReturn(Optional.of(c1));
        when(contactRepository.findById(22L)).thenReturn(Optional.of(c2));
        when(pdfRenderer.render(any())).thenReturn(new byte[] {7, 8});

        ActivityReport rejectedDraft = report(ActivityReportStatus.DRAFT);
        service.submit(PROJECT_ID, NOVEMBER, null, 22L);
        assertThat(project.getSecondaryActivityValidator()).isSameAs(c2);
        assertThat(service.renderPdf(PROJECT_ID, NOVEMBER).fileName()).hasSizeLessThanOrEqualTo(56).endsWith(".pdf");

        submittedWithToken("tok-rej", NOW.plusSeconds(60));
        service.decide("tok-rej", decision(false, "Claire", "Missing day 12"));
        verify(push).notify(any(), org.mockito.Mockito.eq(List.of(9L)), any(), any());
        assertThat(rejectedDraft.getId()).isNotNull();
    }

    @Test
    void guardsInvoicedMutationNullDaysInactiveOwnerMissionLogBulletsAndPdfFileValue() {
        dev.swirlit.indezy.repository.InvoiceRepository invRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        service.setInvoiceRepository(invRepo);
        MissionLogService logSvc = org.mockito.Mockito.mock(MissionLogService.class);
        service.setMissionLogService(logSvc);

        // Saving with null days list succeeds cleanly as empty days
        ActivityReport draft = report(ActivityReportStatus.DRAFT);
        dev.swirlit.indezy.dto.ActivityReportUpdateRequest nullDaysReq = new dev.swirlit.indezy.dto.ActivityReportUpdateRequest();
        nullDaysReq.setDays(null);
        nullDaysReq.setComment("  ");
        when(reportRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(invRepo.existsByActivityReportIdAndStatusNot(draft.getId(), dev.swirlit.indezy.model.enums.InvoiceStatus.CREDITED))
            .thenReturn(false, true, true);
        assertThat(service.saveReport(PROJECT_ID, NOVEMBER, nullDaysReq).getDays()).isEmpty();

        // Invoiced report refuses both saveReport and reopen
        assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, nullDaysReq))
            .isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.reopen(PROJECT_ID, NOVEMBER))
            .isInstanceOf(InvalidStateException.class);

        // renderPdf with includeMissionLog=true uses 2-arg pdfRenderer when bullets present
        when(logSvc.monthlyCraBullets(PROJECT_ID, NOVEMBER)).thenReturn(List.of("Delivered API v2"));
        when(pdfRenderer.render(any(), org.mockito.Mockito.eq(List.of("Delivered API v2")))).thenReturn(new byte[] {9, 8});
        ActivityReportService.PdfFile withLog = service.renderPdf(PROJECT_ID, NOVEMBER, true);
        assertThat(withLog.content()).containsExactly(9, 8);
        assertThat(withLog).isEqualTo(new ActivityReportService.PdfFile(withLog.fileName(), new byte[] {9, 8}));
        assertThat(withLog.hashCode()).isEqualTo(new ActivityReportService.PdfFile(withLog.fileName(), new byte[] {9, 8}).hashCode());
        assertThat(withLog.toString()).contains("bytes=2");

        // findByFreelanceId attaches linked invoice metadata
        dev.swirlit.indezy.model.Invoice linked = new dev.swirlit.indezy.model.Invoice();
        linked.setId(500L);
        linked.setNumber("F2026-0500");
        linked.setActivityReportId(draft.getId());
        when(reportRepository.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(draft));
        when(invRepo.findByActivityReportIdInAndStatusNot(List.of(draft.getId()), dev.swirlit.indezy.model.enums.InvoiceStatus.CREDITED))
            .thenReturn(List.of(linked));
        assertThat(service.findByFreelanceId(1L)).singleElement().satisfies(dto -> {
            assertThat(dto.getInvoiceId()).isEqualTo(500L);
            assertThat(dto.getInvoiceNumber()).isEqualTo("F2026-0500");
        });

        // Inactive account blocks public link access
        dev.swirlit.indezy.repository.UserRepository userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        service.setUsers(userRepo);
        project.getFreelance().setEmail("zoe@martin.example");
        dev.swirlit.indezy.model.User disabled = new dev.swirlit.indezy.model.User();
        disabled.setDisabledAt(java.time.LocalDateTime.of(2026, 11, 1, 10, 0));
        when(userRepo.findByEmail("zoe@martin.example")).thenReturn(Optional.of(disabled));
        submittedWithToken("tok-disabled", NOW.plusSeconds(60));
        assertThatThrownBy(() -> service.getPublicReport("tok-disabled"))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversDayValidationValidatorErrorsTokenGuardsFileNameAndHelperBranches() {
        // 1. saveReport rejects non-WON mission, duplicate full day, >2 entries, duplicate half-day, and day outside month
        project.setStatus(dev.swirlit.indezy.model.enums.ProjectStatus.INTERVIEW);
        when(reportRepository.findByProjectIdAndReportYearAndReportMonth(PROJECT_ID, 2026, 11)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, request(null)))
            .isInstanceOf(InvalidStateException.class);
        project.setStatus(dev.swirlit.indezy.model.enums.ProjectStatus.WON);

        var d10 = LocalDate.of(2026, 11, 10);
        var outside = new dev.swirlit.indezy.dto.ActivityDayDto(LocalDate.of(2026, 12, 1),
            dev.swirlit.indezy.model.enums.ActivityDayType.ONSITE, false, null);
        assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, request(null, outside)))
            .isInstanceOf(IllegalArgumentException.class);

        var full = new dev.swirlit.indezy.dto.ActivityDayDto(d10, dev.swirlit.indezy.model.enums.ActivityDayType.ONSITE, false, null);
        var halfAm = new dev.swirlit.indezy.dto.ActivityDayDto(d10, dev.swirlit.indezy.model.enums.ActivityDayType.REMOTE, true,
            dev.swirlit.indezy.model.enums.ActivityDayPeriod.MORNING);
        var halfNull = new dev.swirlit.indezy.dto.ActivityDayDto(d10, dev.swirlit.indezy.model.enums.ActivityDayType.ABSENCE, true, null);
        assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, request(null, full, halfAm)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, request(null, halfAm, halfAm)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.saveReport(PROJECT_ID, NOVEMBER, request(null, halfAm, halfNull, halfNull)))
            .isInstanceOf(IllegalArgumentException.class);

        // Two halves with null period auto-assign MORNING & AFTERNOON
        when(reportRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        var saved = service.saveReport(PROJECT_ID, NOVEMBER, request(null, halfNull, halfNull));
        assertThat(saved.getDays()).hasSize(2);

        // 2. validatorContact rejects missing email and foreign freelance; duplicate secondary ignored
        dev.swirlit.indezy.model.Contact noEmail = new dev.swirlit.indezy.model.Contact();
        noEmail.setId(30L);
        noEmail.setFreelance(project.getFreelance());
        noEmail.setEmail("  ");
        when(contactRepository.findById(30L)).thenReturn(Optional.of(noEmail));
        assertThatThrownBy(() -> service.setValidator(PROJECT_ID, NOVEMBER, 30L))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);

        dev.swirlit.indezy.model.Freelance otherFl = new dev.swirlit.indezy.model.Freelance();
        otherFl.setId(999L);
        dev.swirlit.indezy.model.Contact foreign = new dev.swirlit.indezy.model.Contact();
        foreign.setId(31L);
        foreign.setFreelance(otherFl);
        foreign.setEmail("x@y.fr");
        when(contactRepository.findById(31L)).thenReturn(Optional.of(foreign));
        assertThatThrownBy(() -> service.setValidator(PROJECT_ID, NOVEMBER, 31L))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);

        noEmail.setEmail("ok@client.fr");
        service.setValidator(PROJECT_ID, NOVEMBER, 30L, 30L);
        assertThat(project.getSecondaryActivityValidator()).isNull();

        // 3. renewLink rejects DRAFT; token validation rejects null, blank, over-max-length
        report(ActivityReportStatus.DRAFT);
        assertThatThrownBy(() -> service.renewLink(PROJECT_ID, NOVEMBER)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.getPublicReport(null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getPublicReport("   ")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getPublicReport("a".repeat(129))).isInstanceOf(ResourceNotFoundException.class);

        // 4. decide rejects rejection without comment, and tolerates null validatorName & null freelance email
        submittedWithToken("tok-val", NOW.plusSeconds(60));
        assertThatThrownBy(() -> service.decide("tok-val", decision(false, "Bob", "   ")))
            .isInstanceOf(IllegalArgumentException.class);
        dev.swirlit.indezy.push.PushService push = org.mockito.Mockito.mock(dev.swirlit.indezy.push.PushService.class);
        dev.swirlit.indezy.repository.UserRepository userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        service.setPushService(push);
        service.setUsers(null);
        project.getFreelance().setEmail(null);
        service.decide("tok-val", decision(true, null, null));

        // 5. fileName handles null role, symbol-only role, and >40-char hyphenless role; company() handles blank email/phone
        when(pdfRenderer.render(any())).thenReturn(new byte[] {1});
        project.setRole(null);
        assertThat(service.renderPdf(PROJECT_ID, NOVEMBER).fileName()).isEqualTo("CRA-2026-11.pdf");
        project.setRole("a".repeat(55));
        assertThat(service.renderPdf(PROJECT_ID, NOVEMBER).fileName()).isEqualTo("CRA-2026-11-" + "a".repeat(40) + ".pdf");
        dev.swirlit.indezy.model.Freelance blankContact = new dev.swirlit.indezy.model.Freelance();
        blankContact.setEmail("  ");
        blankContact.setPhone(null);
        assertThat(ActivityReportService.company(blankContact, dev.swirlit.indezy.model.enums.DocumentLanguage.FR).contact()).isNull();

        // 6. ownerActive returns false when freelance is null
        service.setUsers(userRepo);
        ActivityReport orphan = submittedWithToken("tok-orphan", NOW.plusSeconds(60));
        dev.swirlit.indezy.model.Project noFl = new dev.swirlit.indezy.model.Project();
        orphan.setProject(noFl);
        assertThatThrownBy(() -> service.getPublicReport("tok-orphan")).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversRemainingNoticeValidatorTokenPushAndPdfFileEdgeBranches() {
        // 1. DecisionNotice constructors & PdfFile inequality branches
        ActivityReportService.DecisionNotice shortNotice = new ActivityReportService.DecisionNotice(
            "dev@ex.com", "Lead", "Acme", NOVEMBER, true, "Val", "Ok");
        assertThat(shortNotice.otherValidatorEmails()).isEmpty();
        ActivityReportService.DecisionNotice nullListNotice = new ActivityReportService.DecisionNotice(
            1L, "dev@ex.com", "Dev", "Lead", "Acme", NOVEMBER, false, "Val", "No", DocumentLanguage.FR, null);
        assertThat(nullListNotice.otherValidatorEmails()).isEmpty();

        ActivityReportService.PdfFile pdf1 = new ActivityReportService.PdfFile("a.pdf", new byte[] {1});
        assertThat(pdf1).isNotEqualTo("not-a-pdf");
        assertThat(pdf1).isNotEqualTo(new ActivityReportService.PdfFile("b.pdf", new byte[] {1}));
        assertThat(pdf1).isNotEqualTo(new ActivityReportService.PdfFile("a.pdf", new byte[] {2}));

        // 2. submit with primary & secondary validators vs secondary only when no primary set; validator with null freelance rejected
        dev.swirlit.indezy.model.Contact noFlContact = new dev.swirlit.indezy.model.Contact();
        noFlContact.setId(40L);
        noFlContact.setEmail("x@y.fr");
        when(contactRepository.findById(40L)).thenReturn(Optional.of(noFlContact));
        assertThatThrownBy(() -> service.setValidator(PROJECT_ID, NOVEMBER, 40L))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);

        dev.swirlit.indezy.model.Contact c1 = new dev.swirlit.indezy.model.Contact();
        c1.setId(41L);
        c1.setFreelance(project.getFreelance());
        c1.setFirstName("Jean");
        c1.setLastName("Dupont");
        c1.setEmail("jean@client.fr");
        dev.swirlit.indezy.model.Contact c2 = new dev.swirlit.indezy.model.Contact();
        c2.setId(42L);
        c2.setFreelance(project.getFreelance());
        c2.setFirstName("Claire");
        c2.setLastName(null);
        c2.setEmail("claire@client.fr");
        when(contactRepository.findById(41L)).thenReturn(Optional.of(c1));
        when(contactRepository.findById(42L)).thenReturn(Optional.of(c2));

        project.setActivityValidator(null);
        report(ActivityReportStatus.DRAFT);
        service.submit(PROJECT_ID, NOVEMBER, null, 42L);
        assertThat(project.getSecondaryActivityValidator()).isNull();

        report(ActivityReportStatus.DRAFT);
        service.submit(PROJECT_ID, NOVEMBER, 41L, 42L);
        assertThat(project.getActivityValidator()).isSameAs(c1);
        assertThat(project.getSecondaryActivityValidator()).isSameAs(c2);

        // 3. linkNotice & decisionNotice with REJECTED, single validator, approver == null, firstName match, and freelancer email exclusion
        when(pdfRenderer.render(any())).thenReturn(new byte[] {5});
        project.setClient(null);
        project.setMiddleman(null);
        assertThat(service.linkNotice(PROJECT_ID, NOVEMBER)).isPresent();

        ActivityReport rej = submittedWithToken("tok-d1", NOW.plusSeconds(60));
        rej.setStatus(ActivityReportStatus.REJECTED);
        rej.setValidatorName("Claire");
        project.getFreelance().setEmail("jean@client.fr");
        assertThat(service.decisionNotice("tok-d1").orElseThrow().otherValidatorEmails()).isEmpty();
        project.getFreelance().setEmail("dev@ex.com");
        rej.setValidatorName(null);
        assertThat(service.decisionNotice("tok-d1").orElseThrow().otherValidatorEmails())
            .containsExactly("jean@client.fr", "claire@client.fr");
        project.setSecondaryActivityValidator(null);
        assertThat(service.decisionNotice("tok-d1").orElseThrow().otherValidatorEmails()).isEmpty();

        // 4. decide rejects already-validated report; expired & null-expiry tokens rejected; unknown user fails ownerActive
        assertThatThrownBy(() -> service.decide("tok-d1", decision(true, "Jean", null)))
            .isInstanceOf(InvalidStateException.class);
        submittedWithToken("tok-exp", NOW.minusSeconds(1));
        assertThatThrownBy(() -> service.getPublicReport("tok-exp")).isInstanceOf(ResourceNotFoundException.class);
        submittedWithToken("tok-nullexp", null);
        assertThatThrownBy(() -> service.getPublicReport("tok-nullexp")).isInstanceOf(ResourceNotFoundException.class);

        dev.swirlit.indezy.repository.UserRepository userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        dev.swirlit.indezy.push.PushService push = org.mockito.Mockito.mock(dev.swirlit.indezy.push.PushService.class);
        service.setUsers(userRepo);
        service.setPushService(push);
        when(userRepo.findByEmail("dev@ex.com")).thenReturn(Optional.empty());
        submittedWithToken("tok-nouser", NOW.plusSeconds(60));
        assertThatThrownBy(() -> service.getPublicReport("tok-nouser")).isInstanceOf(ResourceNotFoundException.class);

        // 5. invoicesByReport with empty list & null-id report; renderPdf with empty mission log & symbol-only role
        dev.swirlit.indezy.repository.InvoiceRepository invRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        service.setInvoiceRepository(invRepo);
        MissionLogService logSvc = org.mockito.Mockito.mock(MissionLogService.class);
        service.setMissionLogService(logSvc);
        when(reportRepository.findByProjectIdOrderByReportYearDescReportMonthDesc(PROJECT_ID)).thenReturn(List.of());
        assertThat(service.getReports(PROJECT_ID)).isEmpty();
        ActivityReport unsaved = new ActivityReport();
        unsaved.setProject(project);
        unsaved.setReportYear(2026);
        unsaved.setReportMonth(11);
        when(reportRepository.findByProjectIdOrderByReportYearDescReportMonthDesc(PROJECT_ID)).thenReturn(List.of(unsaved));
        assertThat(service.getReports(PROJECT_ID)).hasSize(1);
        project.setRole("!!!");
        when(logSvc.monthlyCraBullets(PROJECT_ID, NOVEMBER)).thenReturn(List.of());
        assertThat(service.renderPdf(PROJECT_ID, NOVEMBER, true).fileName()).isEqualTo("CRA-2026-11.pdf");
    }

    @Test
    void coversOtherValidatorDeduplicationPushRejectedInvoicesByReportAndPublicDtoEdgeBranches() {
        // 1. otherValidatorEmails: duplicate email across primary & secondary, actor matches fullName, blank fullName/firstName
        dev.swirlit.indezy.model.Contact v1 = new dev.swirlit.indezy.model.Contact();
        v1.setId(50L);
        v1.setFreelance(project.getFreelance());
        v1.setFirstName("Alice");
        v1.setLastName("Martin");
        v1.setEmail("alice@client.fr");
        dev.swirlit.indezy.model.Contact v2 = new dev.swirlit.indezy.model.Contact();
        v2.setId(51L);
        v2.setFreelance(project.getFreelance());
        v2.setFirstName("Bob");
        v2.setLastName("Dupont");
        v2.setEmail("ALICE@client.fr");
        project.setActivityValidator(v1);
        project.setSecondaryActivityValidator(v2);

        ActivityReport rep = submittedWithToken("tok-dup", NOW.plusSeconds(60));
        rep.setStatus(ActivityReportStatus.VALIDATED);
        rep.setValidatorName("Alice Martin");
        assertThat(service.decisionNotice("tok-dup").orElseThrow().otherValidatorEmails()).containsExactly("ALICE@client.fr");

        // Same email on both when neither is actor -> deduplicated to 1 recipient
        rep.setValidatorName("Someone Else");
        assertThat(service.decisionNotice("tok-dup").orElseThrow().otherValidatorEmails()).containsExactly("alice@client.fr");

        // 2. pushReportDecision: rejected notification + null freelance email guard + null project guard
        dev.swirlit.indezy.repository.UserRepository userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        dev.swirlit.indezy.push.PushService push = org.mockito.Mockito.mock(dev.swirlit.indezy.push.PushService.class);
        service.setUsers(userRepo);
        service.setPushService(push);
        dev.swirlit.indezy.model.User owner = new dev.swirlit.indezy.model.User();
        owner.setId(7L);
        project.getFreelance().setEmail("dev@ex.com");
        when(userRepo.findByEmail("dev@ex.com")).thenReturn(Optional.of(owner));

        submittedWithToken("tok-rej", NOW.plusSeconds(60));
        service.decide("tok-rej", decision(false, "Bob", "Wrong days"));
        org.mockito.Mockito.verify(push).notify(
            org.mockito.ArgumentMatchers.eq(dev.swirlit.indezy.push.PushEvent.ACTIVITY_REPORTS),
            org.mockito.ArgumentMatchers.eq(List.of(7L)), any(),
            org.mockito.ArgumentMatchers.eq("/projects/" + PROJECT_ID));

        // 3. reopen() blocked when invoiceRepository reports an uncredited invoice
        dev.swirlit.indezy.repository.InvoiceRepository invRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        service.setInvoiceRepository(invRepo);
        ActivityReport invoiced = report(ActivityReportStatus.VALIDATED);
        when(invRepo.existsByActivityReportIdAndStatusNot(invoiced.getId(), dev.swirlit.indezy.model.enums.InvoiceStatus.CREDITED))
            .thenReturn(true);
        assertThatThrownBy(() -> service.reopen(PROJECT_ID, NOVEMBER)).isInstanceOf(InvalidStateException.class);

        // 4. findByFreelanceId with linked invoice + invoice with null activityReportId
        dev.swirlit.indezy.model.Invoice linked = new dev.swirlit.indezy.model.Invoice();
        linked.setId(88L);
        linked.setNumber("FAC-2026-001");
        linked.setActivityReportId(invoiced.getId());
        dev.swirlit.indezy.model.Invoice orphanInv = new dev.swirlit.indezy.model.Invoice();
        orphanInv.setId(89L);
        orphanInv.setActivityReportId(null);
        when(reportRepository.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(invoiced));
        when(invRepo.findByActivityReportIdInAndStatusNot(List.of(invoiced.getId()), dev.swirlit.indezy.model.enums.InvoiceStatus.CREDITED))
            .thenReturn(List.of(linked, orphanInv));
        project.setDailyRate(null);
        List<ActivityReportDto> exported = service.findByFreelanceId(1L);
        assertThat(exported).singleElement().satisfies(dto -> {
            assertThat(dto.getInvoiceNumber()).isEqualTo("FAC-2026-001");
            assertThat(dto.getAmount()).isNull();
        });

        // 5. renderPdf with non-empty mission log bullets calls 2-arg renderer; toPublicDto with middleman & null client
        MissionLogService logSvc = org.mockito.Mockito.mock(MissionLogService.class);
        service.setMissionLogService(logSvc);
        when(logSvc.monthlyCraBullets(PROJECT_ID, NOVEMBER)).thenReturn(List.of("Delivered API"));
        when(pdfRenderer.render(any(), org.mockito.ArgumentMatchers.eq(List.of("Delivered API")))).thenReturn(new byte[] {9});
        project.setClient(null);
        dev.swirlit.indezy.model.Client esn = new dev.swirlit.indezy.model.Client();
        esn.setCompanyName("ESN Corp");
        project.setMiddleman(esn);
        assertThat(service.renderPdf(PROJECT_ID, NOVEMBER, true).content()).containsExactly((byte) 9);
        submittedWithToken("tok-pub", NOW.plusSeconds(60));
        dev.swirlit.indezy.dto.PublicActivityReportDto pub = service.getPublicReport("tok-pub");
        assertThat(pub.getMiddlemanName()).isEqualTo("ESN Corp");
        assertThat(pub.getClientName()).isNull();
    }

    @Test
    void coversValidatorNullBlankEmailFirstNameMatchNullOwnerEmailAndMissionLogNullBranches() {
        // 1. linkNotices & otherValidatorEmails filter null & blank emails; actor matches firstName (different from fullName);
        //    validator with null firstName/lastName hits null fullName/firstName & toPublicDto null/blank name filter
        dev.swirlit.indezy.model.Contact nullEmail = new dev.swirlit.indezy.model.Contact();
        nullEmail.setFirstName("   ");
        nullEmail.setLastName(null);
        nullEmail.setEmail(null);
        dev.swirlit.indezy.model.Contact blankEmail = new dev.swirlit.indezy.model.Contact();
        blankEmail.setFirstName(null);
        blankEmail.setLastName(null);
        blankEmail.setEmail("   ");
        project.setActivityValidator(nullEmail);
        project.setSecondaryActivityValidator(blankEmail);
        assertThat(service.linkNotices(PROJECT_ID, NOVEMBER)).isEmpty();

        ActivityReport pubRep = submittedWithToken("tok-blanknames", NOW.plusSeconds(60));
        assertThat(service.getPublicReport("tok-blanknames").getValidatorNames()).isEmpty();
        pubRep.setStatus(ActivityReportStatus.VALIDATED);
        assertThat(service.decisionNotice("tok-blanknames").orElseThrow().otherValidatorEmails()).isEmpty();

        // Two validators with valid emails: one has firstName="Jean", lastName="Dupont", actor="Jean" matches firstName only!
        dev.swirlit.indezy.model.Contact jean = new dev.swirlit.indezy.model.Contact();
        jean.setFirstName("Jean");
        jean.setLastName("Dupont");
        jean.setEmail("jean@client.fr");
        dev.swirlit.indezy.model.Contact nameless = new dev.swirlit.indezy.model.Contact();
        nameless.setFirstName(null);
        nameless.setLastName(null);
        nameless.setEmail("anon@client.fr");
        project.setActivityValidator(jean);
        project.setSecondaryActivityValidator(nameless);
        pubRep.setValidatorName("Jean");
        assertThat(service.decisionNotice("tok-blanknames").orElseThrow().otherValidatorEmails())
            .containsExactly("anon@client.fr");

        // 2. pushReportDecision with push!=null, users!=null, and freelance email == null returns cleanly (L440-441)
        dev.swirlit.indezy.repository.UserRepository userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        dev.swirlit.indezy.push.PushService push = org.mockito.Mockito.mock(dev.swirlit.indezy.push.PushService.class);
        service.setUsers(userRepo);
        service.setPushService(push);
        dev.swirlit.indezy.model.User owner = new dev.swirlit.indezy.model.User();
        owner.setId(7L);
        project.getFreelance().setEmail(null);
        when(userRepo.findByEmail(null)).thenReturn(Optional.of(owner));
        submittedWithToken("tok-nullemail", NOW.plusSeconds(60));
        service.decide("tok-nullemail", decision(true, "Jean", null));

        // 3. ownerActive returns false when report.getProject() == null
        ActivityReport noProj = submittedWithToken("tok-noproj", NOW.plusSeconds(60));
        noProj.setProject(null);
        assertThatThrownBy(() -> service.getPublicReport("tok-noproj")).isInstanceOf(ResourceNotFoundException.class);

        // 4. findByFreelanceId with unsaved (null id) report; renderPdf(includeMissionLog=true) with missionLogService==null;
        //    fullName with null/blank parts; workspaceOf with null freelance on submit
        ActivityReport unsaved = new ActivityReport();
        unsaved.setId(null);
        unsaved.setProject(project);
        unsaved.setReportYear(2026);
        unsaved.setReportMonth(11);
        when(reportRepository.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(unsaved));
        assertThat(service.findByFreelanceId(1L)).hasSize(1);

        service.setMissionLogService(null);
        project.getFreelance().setFirstName(null);
        project.getFreelance().setLastName("   ");
        when(pdfRenderer.render(any())).thenReturn(new byte[] {7});
        report(ActivityReportStatus.DRAFT);
        assertThat(service.renderPdf(PROJECT_ID, NOVEMBER, true).content()).containsExactly((byte) 7);

        project.setFreelance(null);
        service.submit(PROJECT_ID, NOVEMBER, null, null);
    }
}
