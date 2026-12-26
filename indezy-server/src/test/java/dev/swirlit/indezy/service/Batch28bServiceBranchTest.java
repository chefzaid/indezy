package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.CvRewriteAiService;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.ApiToken;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.MissionPortalLink;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ApiTokenRepository;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FeatureFlagStateRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Batch28bServiceBranchTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void closesRemainingSidesOfBatch28aServices() {
        // ApiTokenService: stale lastUsedAt (> 5 min ago) triggers touch()
        ApiTokenRepository tokenRepo = mock(ApiTokenRepository.class);
        ApiToken token = new ApiToken();
        token.setId(5L);
        token.setUserId(9L);
        token.setScopes(Set.of());
        token.setLastUsedAt(LocalDateTime.now(FIXED_CLOCK).minusMinutes(10));
        when(tokenRepo.findUsable(any(), any())).thenReturn(Optional.of(token));
        ApiTokenService apiTokens = new ApiTokenService(tokenRepo, mock(AccountEventService.class), FIXED_CLOCK);
        assertThat(apiTokens.authenticate(ApiTokenService.PREFIX + "staleSecret")).isPresent();
        verify(tokenRepo).touch(5L, LocalDateTime.now(FIXED_CLOCK));

        // BilledDaysService: February with a validated January CRA (completedMonths == 1 && completed > 0)
        ActivityReportRepository reportRepo = mock(ActivityReportRepository.class);
        FreelanceRepository freelanceRepo = mock(FreelanceRepository.class);
        ActivityReport jan = new ActivityReport();
        jan.setReportYear(2026);
        jan.setReportMonth(1);
        jan.setStatus(ActivityReportStatus.VALIDATED);
        jan.setDays(List.of(new ActivityDay(
            LocalDate.of(2026, 1, 5), dev.swirlit.indezy.model.enums.ActivityDayType.WORKED, false, null)));
        when(reportRepo.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(jan));
        when(freelanceRepo.findBilledDaysTarget(1L)).thenReturn(Optional.of(200));
        BilledDaysService billed = new BilledDaysService(reportRepo, freelanceRepo);
        assertThat(billed.ofYear(1L, LocalDate.of(2026, 2, 10)).projected()).isEqualTo(12);

        // ContactPrivacyService: keeper with null firstName skips null part
        ContactRepository contactRepo = mock(ContactRepository.class);
        Contact contact = new Contact();
        contact.setId(3L);
        contact.setFirstName("Bob");
        Freelance f = new Freelance();
        f.setId(1L);
        f.setFirstName(null);
        f.setLastName("Ada");
        contact.setFreelance(f);
        when(contactRepo.findById(3L)).thenReturn(Optional.of(contact));
        ContactInteractionRepository intRepo = mock(ContactInteractionRepository.class);
        when(intRepo.findByContactIdOrderByOccurredOnDescIdDesc(3L)).thenReturn(List.of());
        ContactRelationRepository relRepo = mock(ContactRelationRepository.class);
        when(relRepo.findInvolving(List.of(3L))).thenReturn(List.of());
        ContactPrivacyService privacy = new ContactPrivacyService(
            contactRepo, intRepo, relRepo, mock(ContactService.class), mock(AccountEventService.class), FIXED_CLOCK);
        assertThat(privacy.personalData(3L, 9L).keptBy()).isEqualTo("Ada");

        // DashboardTrends: step with null date is skipped
        InterviewStep undated = new InterviewStep();
        undated.setDate(null);
        var trends = DashboardTrends.build(List.of(), List.of(undated), Map.of(), LocalDate.of(2026, 6, 15));
        assertThat(trends).anyMatch(t -> "INTERVIEWS".equals(t.getMetric()) && Double.valueOf(0.0).equals(t.getCurrent()));
    }

    @Test
    void coversFeatureFlagRecurringExpenseNonSolicitationComplianceAndCashflowBranches() {
        // FeatureFlagService: read(false) returns early when fresh (< REFRESH)
        FeatureFlagStateRepository flagRepo = mock(FeatureFlagStateRepository.class);
        when(flagRepo.findAll()).thenReturn(List.of());
        FeatureFlagService flags = new FeatureFlagService(flagRepo, FIXED_CLOCK);
        flags.all();
        ReflectionTestUtils.invokeMethod(flags, "read", false);
        assertThat(flags.all()).isNotEmpty();

        // RecurringExpenseService.inferCategory: assurance, rc pro, hiscox
        assertThat((ExpenseCategory) ReflectionTestUtils.invokeMethod(RecurringExpenseService.class, "inferCategory", "Assurance pro"))
            .isEqualTo(ExpenseCategory.INSURANCE);
        assertThat((ExpenseCategory) ReflectionTestUtils.invokeMethod(RecurringExpenseService.class, "inferCategory", "RC Pro annuelle"))
            .isEqualTo(ExpenseCategory.INSURANCE);
        assertThat((ExpenseCategory) ReflectionTestUtils.invokeMethod(RecurringExpenseService.class, "inferCategory", "Hiscox mensuel"))
            .isEqualTo(ExpenseCategory.INSURANCE);

        // NonSolicitationService.sameClient: null left or null right
        Client c = new Client();
        c.setId(1L);
        assertThat((Boolean) ReflectionTestUtils.invokeMethod(NonSolicitationService.class, "sameClient", null, c)).isFalse();
        assertThat((Boolean) ReflectionTestUtils.invokeMethod(NonSolicitationService.class, "sameClient", c, null)).isFalse();

        // CompliancePackService.uniqueEntryName: ".", "..", and blank after stripping
        Set<String> used = new HashSet<>();
        assertThat((String) ReflectionTestUtils.invokeMethod(CompliancePackService.class, "uniqueEntryName", ".", used))
            .isEqualTo("document");
        assertThat((String) ReflectionTestUtils.invokeMethod(CompliancePackService.class, "uniqueEntryName", "..", used))
            .isEqualTo("document-2");
        assertThat((String) ReflectionTestUtils.invokeMethod(CompliancePackService.class, "uniqueEntryName", "   ", used))
            .isEqualTo("document-3");

        // CashflowForecastService.expectedPaymentDate: null issueDate & null clientId
        LocalDate today = LocalDate.of(2026, 6, 15);
        Invoice noIssue = new Invoice();
        noIssue.setClientId(1L);
        noIssue.setDueDate(today.plusDays(10));
        assertThat((LocalDate) ReflectionTestUtils.invokeMethod(
            CashflowForecastService.class, "expectedPaymentDate", noIssue, Map.of(1L, 30L), today))
            .isEqualTo(today.plusDays(10));

        Invoice noClient = new Invoice();
        noClient.setIssueDate(today);
        noClient.setDueDate(today.plusDays(5));
        assertThat((LocalDate) ReflectionTestUtils.invokeMethod(
            CashflowForecastService.class, "expectedPaymentDate", noClient, Map.of(1L, 30L), today))
            .isEqualTo(today.plusDays(5));
    }

    @Test
    void coversProjectServiceMissionPortalBookingSlugsAndCvVersionBranches() {
        // ProjectService.renameSkillList: null and empty lists
        ProjectService projSvc = new ProjectService(
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        assertThat((Object) ReflectionTestUtils.invokeMethod(projSvc, "renameSkillList", null, "Java", "Kotlin")).isNull();
        assertThat((Object) ReflectionTestUtils.invokeMethod(projSvc, "renameSkillList", List.of(), "Java", "Kotlin")).isNull();

        // MissionPortalService.sendPortalEmail: non-null unconfigured mailer returns cleanly
        MissionPortalService portalSvc = new MissionPortalService(
            null, null, null, null, null, null, null, null, null, FIXED_CLOCK);
        ResendMailer mailer = mock(ResendMailer.class);
        when(mailer.configured()).thenReturn(false);
        ReflectionTestUtils.setField(portalSvc, "mailer", mailer);
        ReflectionTestUtils.invokeMethod(portalSvc, "sendPortalEmail", new Project(), new MissionPortalLink(), "tok");
        verify(mailer).configured();

        // PublicProfileService.bookingSlug & ContactEmailService.bookingLink: enabled BookingPage with blank or null slug
        BookingPageRepository pages = mock(BookingPageRepository.class);
        BookingPage blankPage = new BookingPage();
        blankPage.setEnabled(true);
        blankPage.setSlug("   ");
        when(pages.findByFreelanceId(1L)).thenReturn(Optional.of(blankPage));
        BookingPage nullSlugPage = new BookingPage();
        nullSlugPage.setEnabled(true);
        nullSlugPage.setSlug(null);
        when(pages.findByFreelanceId(2L)).thenReturn(Optional.of(nullSlugPage));

        PublicProfileService pubSvc = new PublicProfileService(null, null, FIXED_CLOCK);
        ReflectionTestUtils.setField(pubSvc, "bookingPages", pages);
        Freelance f1 = new Freelance();
        f1.setId(1L);
        Freelance f2 = new Freelance();
        f2.setId(2L);
        assertThat((Object) ReflectionTestUtils.invokeMethod(pubSvc, "bookingSlug", Optional.of(f1))).isNull();
        assertThat((Object) ReflectionTestUtils.invokeMethod(pubSvc, "bookingSlug", Optional.of(f2))).isNull();

        ContactEmailService emailSvc = new ContactEmailService(null, null, null, null, null, null, null, FIXED_CLOCK, null);
        ReflectionTestUtils.setField(emailSvc, "bookingPages", pages);
        MailProperties mailProps = mock(MailProperties.class);
        when(mailProps.appUrl()).thenReturn("https://indezy.swirlit.dev");
        ReflectionTestUtils.setField(emailSvc, "mailProperties", mailProps);
        assertThat((Object) ReflectionTestUtils.invokeMethod(emailSvc, "bookingLinkFor", 1L)).isNull();
        assertThat((Object) ReflectionTestUtils.invokeMethod(emailSvc, "bookingLinkFor", 2L)).isNull();

        // CvVersionService.renumbered: null element, number < 1, and number > kept.size()
        List<CvRewriteAiService.Text> inputs = new ArrayList<>();
        inputs.add(null);
        inputs.add(new CvRewriteAiService.Text(0, "zero"));
        inputs.add(new CvRewriteAiService.Text(5, "out-of-range"));
        inputs.add(new CvRewriteAiService.Text(1, "valid"));
        @SuppressWarnings("unchecked")
        List<CvRewriteAiService.Text> reindexed = (List<CvRewriteAiService.Text>) ReflectionTestUtils.invokeMethod(
            CvVersionService.class, "renumbered", inputs, List.of(10L), List.of(10L));
        assertThat(reindexed).hasSize(1);
    }
}
