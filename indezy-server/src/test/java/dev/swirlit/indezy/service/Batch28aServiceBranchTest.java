package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ApiTokenDtos;
import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.ContractCheckDto;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.ProjectMapper;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.ApiToken;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.BookingWindow;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.DocumentFontFile;
import dev.swirlit.indezy.model.DocumentTemplate;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.ProfileEducation;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ContractPoint;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.pdf.DossierLook;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ApiTokenRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.DocumentFontFileRepository;
import dev.swirlit.indezy.repository.DocumentTemplateRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProfileEducationRepository;
import dev.swirlit.indezy.repository.ProfileExperienceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Batch28aServiceBranchTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void coversApiTokenBilledDaysBookingSlotsAndCareerBranches() {
        // ApiTokenService: recently used token skips touch()
        ApiTokenRepository tokenRepo = mock(ApiTokenRepository.class);
        ApiToken token = new ApiToken();
        token.setId(5L);
        token.setUserId(9L);
        token.setScopes(Set.of());
        token.setLastUsedAt(LocalDateTime.now(FIXED_CLOCK).minusSeconds(30));
        when(tokenRepo.findUsable(any(), any())).thenReturn(Optional.of(token));
        ApiTokenService apiTokens = new ApiTokenService(tokenRepo, mock(AccountEventService.class), FIXED_CLOCK);
        Optional<ApiTokenDtos.Authenticated> auth = apiTokens.authenticate(ApiTokenService.PREFIX + "secretvalue");
        assertThat(auth).isPresent();
        verify(tokenRepo, never()).touch(any(), any());

        // BilledDaysService: February with 0 validated days in January yields null projection
        ActivityReportRepository reportRepo = mock(ActivityReportRepository.class);
        FreelanceRepository freelanceRepo = mock(FreelanceRepository.class);
        when(reportRepo.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of());
        when(freelanceRepo.findBilledDaysTarget(1L)).thenReturn(Optional.empty());
        BilledDaysService billed = new BilledDaysService(reportRepo, freelanceRepo);
        assertThat(billed.ofYear(1L, LocalDate.of(2026, 2, 10)).projected()).isNull();

        // BookingSlots: window wrapping past midnight stops cleanly
        BookingPage page = new BookingPage();
        page.setDurationMinutes(60);
        page.setBufferMinutes(0);
        page.setMinNoticeHours(0);
        page.setMaxDaysAhead(0);
        BookingWindow wrap = new BookingWindow(DayOfWeek.MONDAY, LocalTime.of(23, 0), LocalTime.of(23, 59));
        page.setWindows(List.of(wrap));
        assertThat(BookingSlots.free(page, Instant.parse("2026-06-15T10:00:00Z"), List.of())).isEmpty();

        // CareerService: education with null startYear or null endYear skips order check
        ProfileEducationRepository eduRepo = mock(ProfileEducationRepository.class);
        when(eduRepo.countByFreelanceId(1L)).thenReturn(0L);
        when(eduRepo.save(any())).thenAnswer(inv -> {
            ProfileEducation e = inv.getArgument(0);
            e.setId(1L);
            return e;
        });
        CareerService career = new CareerService(mock(ProfileExperienceRepository.class), eduRepo);
        assertThat(career.createEducation(1L, new CareerDtos.EducationDetails("MIT", "MSc", null, 2020, null, null)).endYear())
            .isEqualTo(2020);
        assertThat(career.createEducation(1L, new CareerDtos.EducationDetails("MIT", "MSc", 2018, null, null, null)).startYear())
            .isEqualTo(2018);
    }

    @Test
    void coversContactPrivacyContractCheckCvAuditCvProfileDashboardTrendsAndDossierBranches() {
        // ContactPrivacyService: keeper with blank firstName skips blank part
        ContactRepository contactRepo = mock(ContactRepository.class);
        Contact contact = new Contact();
        contact.setId(3L);
        contact.setFirstName("Bob");
        Freelance f = new Freelance();
        f.setId(1L);
        f.setFirstName("   ");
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

        // ContractCheckService: missing project + blank note coerced to null
        ProjectRepository projRepo = mock(ProjectRepository.class);
        ProjectMapper projMapper = mock(ProjectMapper.class);
        ContractCheckService checks = new ContractCheckService(projRepo, projMapper);
        when(projRepo.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> checks.replace(99L, List.of())).isInstanceOf(ResourceNotFoundException.class);
        Project p = new Project();
        when(projRepo.findById(1L)).thenReturn(Optional.of(p));
        when(projRepo.save(p)).thenReturn(p);
        checks.replace(1L, List.of(new ContractCheckDto(ContractPoint.PAYMENT_TERMS, true, "   ")));
        assertThat(p.getContractChecks().get(0).getNote()).isNull();

        // CvAuditService: available == null with blank availability triggers MISSING_AVAILABILITY
        DossierDto dossier = new DossierDto(
            "Ada", "Lead", "Paris", List.of(), "Summary", List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), "   ", null);
        CvAuditService.Audit audit = CvAuditService.audit(dossier, DocumentLanguage.FR, List.of(), null, LocalDate.of(2026, 6, 15));
        assertThat(audit.findings()).anyMatch(item -> item.check() == CvAuditService.Check.MISSING_AVAILABILITY);

        // CvProfileService: defaultLook returns CLASSIC when default profile is archived
        CvProfileRepository profileRepo = mock(CvProfileRepository.class);
        CvProfile archived = new CvProfile();
        archived.setArchived(true);
        when(profileRepo.findFirstByFreelanceIdAndDefaultProfileTrue(1L)).thenReturn(Optional.of(archived));
        CvProfileService profileSvc = new CvProfileService(
            profileRepo, null, null, null, null, null, null, null, null, null);
        assertThat(profileSvc.defaultLook(9L, 1L, DossierLayout.NAMED)).isEqualTo(DossierLook.CLASSIC);

        // DashboardTrends: canceled step with date is excluded from held count
        InterviewStep canceled = new InterviewStep();
        canceled.setDate(LocalDateTime.of(2026, 6, 10, 14, 0));
        canceled.setStatus(StepStatus.CANCELED);
        var trends = DashboardTrends.build(List.of(), List.of(canceled), java.util.Map.of(), LocalDate.of(2026, 6, 15));
        assertThat(trends).anyMatch(t -> "INTERVIEWS".equals(t.getMetric()) && Double.valueOf(0.0).equals(t.getCurrent()));

        // DossierService.initials: blank firstName ignored
        UserDto userDto = new UserDto();
        userDto.setFirstName("   ");
        userDto.setLastName("Lovelace");
        assertThat(DossierService.initials(userDto)).isEqualTo("L.");
    }

    @Test
    void coversDocumentFontDocumentTemplateAndEsnScorecardBranches() throws Exception {
        // DocumentFontService.keep: workspace not found + family > 100 chars truncated
        FreelanceRepository freelanceRepo = mock(FreelanceRepository.class);
        DocumentFontFileRepository fontRepo = mock(DocumentFontFileRepository.class);
        DocumentFontService fontSvc = new DocumentFontService(
            freelanceRepo, fontRepo, mock(MalwareScanner.class), mock(Transactions.class));
        when(freelanceRepo.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(
            fontSvc, "keep", 99L, "Font", new byte[] {1}, null, null))
            .isInstanceOf(ResourceNotFoundException.class);

        Freelance workspace = new Freelance();
        workspace.setId(1L);
        when(freelanceRepo.findById(1L)).thenReturn(Optional.of(workspace));
        when(fontRepo.save(any())).thenAnswer(inv -> {
            DocumentFontFile f = inv.getArgument(0);
            f.setId(42L);
            return f;
        });
        String longFamily = "F".repeat(120);
        ReflectionTestUtils.invokeMethod(fontSvc, "keep", 1L, longFamily, new byte[] {1, 2}, null, null);
        assertThat(workspace.getBilling().getFontFamily()).hasSize(100);

        // DocumentTemplateService: quota check replaces existing template content length
        DocumentTemplateRepository tplRepo = mock(DocumentTemplateRepository.class);
        MalwareScanner scanner = mock(MalwareScanner.class);
        when(scanner.scan(any())).thenReturn(Optional.empty());
        Transactions tx = mock(Transactions.class);
        when(tx.write(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        DocumentTemplate existing = new DocumentTemplate();
        existing.setContent(new byte[] {9, 8, 7});
        when(tplRepo.findByFreelanceIdAndKind(1L, DocumentTemplateKind.INVOICE)).thenReturn(Optional.of(existing));
        when(tplRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        UserStorageQuotaService quota = mock(UserStorageQuotaService.class);
        DocumentTemplateService tplSvc = new DocumentTemplateService(tplRepo, scanner, tx);
        tplSvc.setStorageQuota(quota);
        byte[] pdfBytes;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            PDAcroForm form = new PDAcroForm(doc);
            doc.getDocumentCatalog().setAcroForm(form);
            PDTextField field = new PDTextField(form);
            field.setPartialName("number");
            form.getFields().add(field);
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        tplSvc.upload(1L, DocumentTemplateKind.INVOICE, "invoice.pdf", pdfBytes);
        verify(quota).checkWorkspaceQuota(eq(1L), eq((long) pdfBytes.length), eq(3L));

        // EsnScorecardService: workspace with non-empty ESN whose email is missing from byEmail
        UserRepository userRepo = mock(UserRepository.class);
        FreelanceRepository esnFreelanceRepo = mock(FreelanceRepository.class);
        ClientRepository clientRepo = mock(ClientRepository.class);
        User sharingUser = new User();
        sharingUser.setId(10L);
        sharingUser.setEmail("known@example.com");
        when(userRepo.sharingEsnRecords()).thenReturn(List.of(10L));
        when(userRepo.findByShareEsnRecordsIsNullOrShareEsnRecordsTrue()).thenReturn(List.of(sharingUser));
        Freelance orphanWs = new Freelance();
        orphanWs.setId(20L);
        orphanWs.setEmail("different@example.com");
        when(esnFreelanceRepo.findByEmailIn(any())).thenReturn(List.of(orphanWs));
        Client esn = new Client();
        esn.setId(30L);
        esn.setCompanyName("Capgemini");
        esn.setIsFinal(false);
        esn.setFreelance(orphanWs);
        when(clientRepo.findByFreelanceIdIn(List.of(20L))).thenReturn(List.of(esn));
        EsnScorecardService esnSvc = new EsnScorecardService(
            mock(NetworkService.class), userRepo, esnFreelanceRepo, clientRepo,
            mock(CompanyScorecardService.class), mock(InvoicePaymentDelays.class), FIXED_CLOCK);
        assertThat(esnSvc.points()).isEmpty();
    }
}
